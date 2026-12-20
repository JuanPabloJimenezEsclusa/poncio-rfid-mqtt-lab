package dev.jpje.rfidmqtt.bridge;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * LLRP client (the "host" side). It works with the virtual reader and, for the supported subset,
 * with a real fixed reader. Lifecycle: connect -> wait ConnectionAttemptEvent -> DELETE_ROSPEC(all)
 * -> ADD_ROSPEC -> ENABLE_ROSPEC. Inventory starts and stops with START_ROSPEC / STOP_ROSPEC.
 */
public class LlrpClient {

  public interface Listener {
    void onReads(List<TagRead> reads);

    void onState(String state, String detail);
  }

  private static final Logger LOG = LoggerFactory.getLogger(LlrpClient.class);
  private static final long ROSPEC_ID = 1;
  private static final long RESPONSE_TIMEOUT_MS = 3000;
  private static final long RECONNECT_DELAY_MS = 2000;

  private final String host;
  private final int port;
  private final Listener listener;
  private final AtomicInteger messageId = new AtomicInteger();
  private final Map<Integer, CompletableFuture<Llrp.Message>> pending = new ConcurrentHashMap<>();
  private final AtomicReference<OutputStream> out = new AtomicReference<>();
  private final AtomicReference<Socket> socket = new AtomicReference<>();
  private final AtomicBoolean running = new AtomicBoolean();

  public LlrpClient(String host, int port, Listener listener) {
    this.host = host;
    this.port = port;
    this.listener = listener;
  }

  /** Connects in the background and reconnects after a failure. */
  public void start() {
    running.set(true);
    Thread.ofVirtual().name("llrp-client").start(() -> {
      while (running.get()) {
        try {
          session();
        } catch (IOException | RuntimeException e) {
          listener.onState("DISCONNECTED", e.getMessage());
        }
        out.set(null);
        pending.values().forEach(f -> f.completeExceptionally(new IOException("Connection lost")));
        pending.clear();
        if (!awaitReconnect()) {
          return;
        }
      }
    });
  }

  public void startInventory() throws IOException {
    request(START_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("INVENTORY_RUNNING", "ROSpec " + ROSPEC_ID + " active");
  }

  public void stopInventory() throws IOException {
    request(STOP_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("INVENTORY_STOPPED", "ROSpec " + ROSPEC_ID + " inactive");
  }

  /** INACTIVE -> DISABLED: a disabled ROSpec rejects START until it is enabled again. */
  public void disableRoSpec() throws IOException {
    request(DISABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("ROSPEC_DISABLED", "ROSpec " + ROSPEC_ID + " disabled");
  }

  /** DISABLED -> INACTIVE: brings a ROSpec back to a startable state. */
  public void enableRoSpec() throws IOException {
    request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("CONNECTED", "ROSpec " + ROSPEC_ID + " enabled");
  }

  public void stop() {
    running.set(false);
    try {
      if (out.get() != null) {
        request(CLOSE_CONNECTION, new byte[0]);
      }
    } catch (IOException e) {
      LOG.debug("Close: {}", e.getMessage());
    }
    closeSocket();
  }

  private void session() throws IOException {
    try (Socket s = new Socket()) {
      socket.set(s);
      s.connect(new InetSocketAddress(host, port), 3000);
      s.setTcpNoDelay(true);
      var in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      Llrp.Message first = Llrp.read(in);
      if (first.type() != READER_EVENT_NOTIFICATION || !LlrpMessages.isConnectionSuccess(first.body())) {
        throw new IOException("Reader refused the connection");
      }
      out.set(s.getOutputStream());
      Thread.ofVirtual().name("llrp-client-setup").start(this::setupRoSpec);
      while (running.get()) {
        dispatch(Llrp.read(in));
      }
    }
  }

  private void setupRoSpec() {
    try {
      request(DELETE_ROSPEC, roSpecIdBody(0)); // 0 = all: start from a clean reader
      request(ADD_ROSPEC, LlrpMessages.addRoSpecBody(ROSPEC_ID));
      request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
      listener.onState("CONNECTED", host + ":" + port + ", ROSpec " + ROSPEC_ID + " enabled");
    } catch (IOException e) {
      LOG.warn("ROSpec setup failed: {}", e.getMessage());
      closeSocket(); // forces a reconnect
    }
  }

  private void dispatch(Llrp.Message m) throws IOException {
    switch (m.type()) {
      case RO_ACCESS_REPORT -> listener.onReads(LlrpMessages.parseRoAccessReport(m.body()));
      case KEEPALIVE -> send(new Llrp.Message(KEEPALIVE_ACK, m.id(), new byte[0]));
      case READER_EVENT_NOTIFICATION -> LOG.debug("Reader event");
      default -> {
        var f = pending.remove(m.id());
        if (f != null) {
          f.complete(m);
        } else {
          LOG.debug("Unexpected message type {}", m.type());
        }
      }
    }
  }

  /**
   * Sends a request and waits for the response with the same message id; fails on a non-success status.
   */
  private void request(int type, byte[] body) throws IOException {
    int id = messageId.incrementAndGet();
    var f = new CompletableFuture<Llrp.Message>();
    pending.put(id, f);
    send(new Llrp.Message(type, id, body));
    try {
      Llrp.Message r = f.get(RESPONSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
      int status = statusCode(r.body());
      if (r.type() == ERROR_MESSAGE || status != M_SUCCESS) {
        String detail = statusDescription(r.body());
        // the reader's own words are the useful part: "Illegal START_ROSPEC on ROSpec 1 ..."
        throw new IOException("LLRP type " + type + " failed with status " + status
            + (detail.isBlank() ? "" : ": " + detail));
      }
    } catch (java.util.concurrent.TimeoutException _) {
      throw new IOException("No response to LLRP type " + type);
    } catch (java.util.concurrent.ExecutionException e) {
      throw new IOException(e.getCause().getMessage());
    } catch (InterruptedException _) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted");
    } finally {
      pending.remove(id);
    }
  }

  private synchronized void send(Llrp.Message m) throws IOException {
    OutputStream o = out.get();
    if (o == null) {
      throw new IOException("Not connected to the reader");
    }
    Llrp.write(o, m);
  }

  private void closeSocket() {
    try {
      Socket s = socket.getAndSet(null);
      if (s != null) {
        s.close();
      }
    } catch (IOException _) {
      // closing anyway
    }
  }

  private static boolean awaitReconnect() {
    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(LlrpClient.RECONNECT_DELAY_MS));
    return !Thread.currentThread().isInterrupted();
  }
}
