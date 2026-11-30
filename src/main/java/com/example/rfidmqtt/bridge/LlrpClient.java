package com.example.rfidmqtt.bridge;

import static com.example.rfidmqtt.llrp.Llrp.*;

import com.example.rfidmqtt.llrp.Llrp;
import com.example.rfidmqtt.llrp.LlrpMessages;
import com.example.rfidmqtt.llrp.TagRead;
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
import java.util.concurrent.atomic.AtomicInteger;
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
  private volatile OutputStream out;
  private volatile Socket socket;
  private volatile boolean running;

  public LlrpClient(String host, int port, Listener listener) {
    this.host = host;
    this.port = port;
    this.listener = listener;
  }

  /** Connects in the background and reconnects after a failure. */
  public void start() {
    running = true;
    Thread.ofVirtual().name("llrp-client").start(() -> {
      while (running) {
        try {
          session();
        } catch (IOException | RuntimeException e) {
          listener.onState("DISCONNECTED", e.getMessage());
        }
        out = null;
        pending.values().forEach(f -> f.completeExceptionally(new IOException("Connection lost")));
        pending.clear();
        sleep();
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

  public void stop() {
    running = false;
    try {
      if (out != null) {
        request(CLOSE_CONNECTION, new byte[0]);
      }
    } catch (IOException e) {
      LOG.debug("Close: {}", e.getMessage());
    }
    closeSocket();
  }

  private void session() throws IOException {
    try (Socket s = new Socket()) {
      socket = s;
      s.connect(new InetSocketAddress(host, port), 3000);
      s.setTcpNoDelay(true);
      var in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      Llrp.Message first = Llrp.read(in);
      if (first.type() != READER_EVENT_NOTIFICATION || !LlrpMessages.isConnectionSuccess(first.body())) {
        throw new IOException("Reader refused the connection");
      }
      out = s.getOutputStream();
      Thread.ofVirtual().name("llrp-client-setup").start(this::setupRoSpec);
      while (true) {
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
    } catch (java.util.concurrent.TimeoutException e) {
      throw new IOException("No response to LLRP type " + type);
    } catch (java.util.concurrent.ExecutionException e) {
      throw new IOException(e.getCause().getMessage());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted");
    } finally {
      pending.remove(id);
    }
  }

  private synchronized void send(Llrp.Message m) throws IOException {
    OutputStream o = out;
    if (o == null) {
      throw new IOException("Not connected to the reader");
    }
    Llrp.write(o, m);
  }

  private void closeSocket() {
    try {
      if (socket != null) {
        socket.close();
      }
    } catch (IOException ignored) {
      // closing anyway
    }
  }

  private static void sleep() {
    try {
      Thread.sleep(LlrpClient.RECONNECT_DELAY_MS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
