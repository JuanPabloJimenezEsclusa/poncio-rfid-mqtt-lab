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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
    void onReads(final List<TagRead> reads);
    void onState(final String state, final String detail);
  }

  private static final Logger LOG = LoggerFactory.getLogger(LlrpClient.class);
  private static final long ROSPEC_ID = 1;
  private static final String ROSPEC_PREFIX = "ROSpec ";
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

  public LlrpClient(final String host, final int port, final Listener listener) {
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
        } catch (final IOException | RuntimeException exception) {
          listener.onState("DISCONNECTED", exception.getMessage());
        }
        out.set(null);
        pending.values().forEach(future -> future.completeExceptionally(new IOException("Connection lost")));
        pending.clear();
        if (!awaitReconnect()) {
          return;
        }
      }
    });
  }

  public void startInventory() throws IOException {
    request(START_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("INVENTORY_RUNNING", ROSPEC_PREFIX + ROSPEC_ID + " active");
  }

  public void stopInventory() throws IOException {
    request(STOP_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("INVENTORY_STOPPED", ROSPEC_PREFIX + ROSPEC_ID + " inactive");
  }

  /** INACTIVE -> DISABLED: a disabled ROSpec rejects START until it is enabled again. */
  public void disableRoSpec() throws IOException {
    request(DISABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("ROSPEC_DISABLED", ROSPEC_PREFIX + ROSPEC_ID + " disabled");
  }

  /** DISABLED -> INACTIVE: brings a ROSpec back to a startable state. */
  public void enableRoSpec() throws IOException {
    request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    listener.onState("CONNECTED", ROSPEC_PREFIX + ROSPEC_ID + " enabled");
  }

  public void stop() {
    running.set(false);
    try {
      if (out.get() != null) {
        request(CLOSE_CONNECTION, new byte[0]);
      }
    } catch (final IOException exception) {
      LOG.debug("Close: {}", exception.getMessage());
    }
    closeSocket();
  }

  private void session() throws IOException {
    try (final var clientSocket = new Socket()) {
      this.socket.set(clientSocket);
      clientSocket.connect(new InetSocketAddress(host, port), 3000);
      clientSocket.setTcpNoDelay(true);

      try (final var in = new DataInputStream(new BufferedInputStream(clientSocket.getInputStream()))) {
        final Llrp.Message firstMessage = Llrp.read(in);
        if (firstMessage.type() != READER_EVENT_NOTIFICATION || !LlrpMessages.isConnectionSuccess(firstMessage.body())) {
          throw new IOException("Reader refused the connection");
        }
        out.set(clientSocket.getOutputStream());
        Thread.ofVirtual().name("llrp-client-setup").start(this::setupRoSpec);
        while (running.get()) {
          dispatch(Llrp.read(in));
        }
      }
    }
  }

  private void setupRoSpec() {
    try {
      request(DELETE_ROSPEC, roSpecIdBody(0)); // 0 = all: start from a clean reader
      request(ADD_ROSPEC, LlrpMessages.addRoSpecBody(ROSPEC_ID));
      request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
      listener.onState("CONNECTED", host + ":" + port + ", " + ROSPEC_PREFIX + ROSPEC_ID + " enabled");
    } catch (final IOException exception) {
      LOG.warn("ROSpec setup failed: {}", exception.getMessage());
      closeSocket(); // forces a reconnect
    }
  }

  private void dispatch(final Llrp.Message message) throws IOException {
    switch (message.type()) {
      case RO_ACCESS_REPORT -> listener.onReads(LlrpMessages.parseRoAccessReport(message.body()));
      case KEEPALIVE -> send(new Llrp.Message(KEEPALIVE_ACK, message.id(), new byte[0]));
      case READER_EVENT_NOTIFICATION -> LOG.debug("Reader event");
      default -> {
        final var removedMessage = pending.remove(message.id());
        if (removedMessage != null) {
          removedMessage.complete(message);
        } else {
          LOG.debug("Unexpected message type {}", message.type());
        }
      }
    }
  }

  private void request(final int type, final byte[] body) throws IOException {
    final int id = messageId.incrementAndGet();
    final var messageReceipt = new CompletableFuture<Llrp.Message>();
    pending.put(id, messageReceipt);
    send(new Llrp.Message(type, id, body));
    try {
      final Llrp.Message message = messageReceipt.get(RESPONSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
      final int status = statusCode(message.body());
      if (message.type() == ERROR_MESSAGE || status != M_SUCCESS) {
        final String detail = statusDescription(message.body());
        // the reader's own words are the useful part: "Illegal START_ROSPEC on ROSpec 1 ..."
        throw new IOException("LLRP type " + type + " failed with status " + status
            + (detail.isBlank() ? "" : ": " + detail));
      }
    } catch (final TimeoutException _) {
      throw new IOException("No response to LLRP type " + type);
    } catch (final ExecutionException exception) {
      throw new IOException(exception.getCause().getMessage());
    } catch (final InterruptedException _) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted");
    } finally {
      pending.remove(id);
    }
  }

  private synchronized void send(final Llrp.Message message) throws IOException {
    final OutputStream outputStream = out.get();
    if (outputStream == null) {
      throw new IOException("Not connected to the reader");
    }
    Llrp.write(outputStream, message);
  }

  private void closeSocket() {
    try {
      final Socket openSocket = this.socket.getAndSet(null);
      if (openSocket != null) {
        openSocket.close();
      }
    } catch (final IOException _) {
      // closing anyway
    }
  }

  private static boolean awaitReconnect() {
    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(LlrpClient.RECONNECT_DELAY_MS));
    return !Thread.currentThread().isInterrupted();
  }
}
