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
import java.util.concurrent.locks.ReentrantLock;

import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * LLRP client (the "host" side). It works with the virtual reader and, for the supported subset,
 * with a real fixed reader. Lifecycle: connect -> wait ConnectionAttemptEvent -> version handshake
 * -> DELETE_ROSPEC(all) -> ADD_ROSPEC (optionally with C1G2Filter) -> ENABLE_ROSPEC.
 * Power travels in SET_READER_CONFIG and inventory starts/stops with START_ROSPEC / STOP_ROSPEC.
 */
public class LlrpClient {

  private static final Logger LOG = LoggerFactory.getLogger(LlrpClient.class);
  private static final long ROSPEC_ID = 1;
  private static final String ROSPEC_PREFIX = "ROSpec ";
  private static final String STATE_CONNECTED = "CONNECTED";
  private static final String ENABLED_SUFFIX = " enabled";
  private static final long RESPONSE_TIMEOUT_MS = 3000;
  private static final long RECONNECT_DELAY_MS = 2000;

  private final String host;
  private final int port;
  private final Listener listener;
  private final AtomicInteger messageId = new AtomicInteger();
  private final AtomicInteger negotiatedVersion = new AtomicInteger(INITIAL_VERSION);
  private final Map<Integer, CompletableFuture<Llrp.Message>> pending = new ConcurrentHashMap<>();
  private final AtomicReference<OutputStream> out = new AtomicReference<>();
  private final AtomicReference<Socket> socket = new AtomicReference<>();
  private final AtomicBoolean running = new AtomicBoolean();
  private final AtomicBoolean connected = new AtomicBoolean();
  private final AtomicBoolean inventoryRunning = new AtomicBoolean();
  private final AtomicBoolean roSpecDisabled = new AtomicBoolean();
  private final AtomicReference<String> epcFilter = new AtomicReference<>("");
  private final AtomicReference<PowerSetting> powerSetting = new AtomicReference<>();
  private final ReentrantLock configLock = new ReentrantLock();

  public LlrpClient(final String host, final int port, final Listener listener) {
    this.host = host;
    this.port = port;
    this.listener = listener;
  }

  private static int responseStatus(final Llrp.Message message, final int statusOffset) throws IOException {
    try {
      return statusCode(message.body(), statusOffset);
    } catch (final IllegalArgumentException exception) {
      throw new IOException("Malformed LLRP response type " + message.type(), exception);
    }
  }

  private static boolean awaitReconnect() {
    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(LlrpClient.RECONNECT_DELAY_MS));
    return !Thread.currentThread().isInterrupted();
  }

  private static String normalizeFilter(final String prefix) throws IOException {
    try {
      return LlrpMessages.normalizeEpcPrefix(prefix);
    } catch (final IllegalArgumentException exception) {
      throw new IOException(exception.getMessage());
    }
  }

  /**
   * Connects in the background and reconnects after a failure.
   */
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
    inventoryRunning.set(true);
    listener.onState("INVENTORY_RUNNING", ROSPEC_PREFIX + ROSPEC_ID + " active");
  }

  public void stopInventory() throws IOException {
    request(STOP_ROSPEC, roSpecIdBody(ROSPEC_ID));
    inventoryRunning.set(false);
    listener.onState("INVENTORY_STOPPED", ROSPEC_PREFIX + ROSPEC_ID + " inactive");
  }

  /**
   * INACTIVE -> DISABLED: a disabled ROSpec rejects START until it is enabled again.
   */
  public void disableRoSpec() throws IOException {
    request(DISABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    roSpecDisabled.set(true);
    inventoryRunning.set(false);
    listener.onState("ROSPEC_DISABLED", ROSPEC_PREFIX + ROSPEC_ID + " disabled");
  }

  /**
   * DISABLED -> INACTIVE: brings a ROSpec back to a startable state.
   */
  public void enableRoSpec() throws IOException {
    request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    roSpecDisabled.set(false);
    listener.onState(STATE_CONNECTED, ROSPEC_PREFIX + ROSPEC_ID + ENABLED_SUFFIX);
  }

  /**
   * Sends SET_READER_CONFIG with AntennaConfiguration/RFTransmitter for one antenna (0 = all).
   */
  public void setPower(final int antenna, final int dbm) throws IOException {
    final byte[] body;
    try {
      body = LlrpMessages.setReaderConfigBody(antenna, dbm);
    } catch (final IllegalArgumentException exception) {
      throw new IOException(exception.getMessage());
    }
    configLock.lock();
    try {
      if (!connected.get()) {
        powerSetting.set(new PowerSetting(antenna, dbm));
        return;
      }
      request(SET_READER_CONFIG, body);
      powerSetting.set(new PowerSetting(antenna, dbm));
    } finally {
      configLock.unlock();
    }
  }

  /**
   * Replaces the ROSpec with one carrying a C1G2Filter for the new EPC prefix while preserving
   * whether it was disabled, inactive or running.
   */
  public void setFilter(final String prefix) throws IOException {
    final String normalized = normalizeFilter(prefix);
    configLock.lock();
    try {
      if (!connected.get()) {
        epcFilter.set(normalized);
        return;
      }
      final boolean wasRunning = inventoryRunning.get();
      final boolean wasDisabled = roSpecDisabled.get();
      replaceRoSpec(normalized, wasRunning, wasDisabled);
      epcFilter.set(normalized);
      inventoryRunning.set(wasRunning);
      roSpecDisabled.set(wasDisabled);
      notifyRoSpecState(wasRunning, wasDisabled);
    } finally {
      configLock.unlock();
    }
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
    connected.set(false);
    negotiatedVersion.set(INITIAL_VERSION);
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
      final int version = negotiateVersion();
      configLock.lock();
      try {
        negotiatedVersion.set(version);
        request(DELETE_ROSPEC, roSpecIdBody(0)); // 0 = all: start from a clean reader
        request(ADD_ROSPEC, LlrpMessages.addRoSpecBody(ROSPEC_ID, epcFilter.get()));
        request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
        applyPendingPower();
        inventoryRunning.set(false);
        roSpecDisabled.set(false);
        connected.set(true);
        listener.onState(STATE_CONNECTED, host + ":" + port + ", LLRP v" + version + ", "
          + ROSPEC_PREFIX + ROSPEC_ID + ENABLED_SUFFIX);
      } finally {
        configLock.unlock();
      }
    } catch (final IOException exception) {
      LOG.warn("ROSpec setup failed: {}", exception.getMessage());
      closeSocket(); // forces a reconnect
    }
  }

  /**
   * LLRP 2.0 version negotiation: GET_SUPPORTED_VERSION and SET_PROTOCOL_VERSION travel with
   * Ver=2; once set, the rest of the session uses the negotiated version.
   */
  private int negotiateVersion() throws IOException {
    final Llrp.Message supportedResponse =
      request(GET_SUPPORTED_VERSION, new byte[0], NEGOTIATION_VERSION);
    final LlrpMessages.VersionInfo info;
    try {
      info = LlrpMessages.parseGetSupportedVersionResponse(supportedResponse.body());
    } catch (final IllegalArgumentException exception) {
      throw new IOException(exception.getMessage());
    }
    final int selected = Math.min(VERSION, info.supportedVersion());
    if (selected < VERSION) {
      throw new IOException("Reader does not support LLRP 2.0 (version " + VERSION + "); advertises "
        + info.supportedVersion());
    }
    request(SET_PROTOCOL_VERSION, LlrpMessages.protocolVersionBody(selected), NEGOTIATION_VERSION);
    return selected;
  }

  private void dispatch(final Llrp.Message message) throws IOException {
    switch (message.type()) {
      case RO_ACCESS_REPORT -> listener.onReads(LlrpMessages.parseRoAccessReport(message.body()));
      case KEEPALIVE -> send(new Llrp.Message(message.version(), KEEPALIVE_ACK, message.id(), new byte[0]));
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

  private Llrp.Message request(final int type, final byte[] body) throws IOException {
    return request(type, body, negotiatedVersion.get());
  }

  private Llrp.Message request(final int type, final byte[] body, final int version) throws IOException {
    final int id = messageId.incrementAndGet();
    final var messageReceipt = new CompletableFuture<Llrp.Message>();
    pending.put(id, messageReceipt);
    send(new Llrp.Message(version, type, id, body));
    try {
      final Llrp.Message message = messageReceipt.get(RESPONSE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
      final int statusOffset = message.type() == GET_SUPPORTED_VERSION_RESPONSE ? 2 : 0;
      final int status = responseStatus(message, statusOffset);
      if (message.type() == ERROR_MESSAGE || status != M_SUCCESS) {
        final String detail = statusDescription(message.body(), statusOffset);
        // the reader's own words are the useful part: "Illegal START_ROSPEC on ROSpec 1 ..."
        throw new IOException("LLRP type " + type + " failed with status " + status
          + (detail.isBlank() ? "" : ": " + detail));
      }
      return message;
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
    connected.set(false);
    try {
      final Socket openSocket = this.socket.getAndSet(null);
      if (openSocket != null) {
        openSocket.close();
      }
    } catch (final IOException _) {
      // closing anyway
    }
  }

  private void applyPendingPower() {
    final PowerSetting power = powerSetting.get();
    if (power == null) {
      return;
    }
    try {
      request(SET_READER_CONFIG, LlrpMessages.setReaderConfigBody(power.antenna(), power.dbm()));
    } catch (final IOException exception) {
      // Pending power must not take the session into a reconnect loop.
      LOG.warn("Pending reader power was rejected: {}", exception.getMessage());
      powerSetting.set(null);
    }
  }

  private void replaceRoSpec(final String filter, final boolean wasRunning, final boolean wasDisabled)
      throws IOException {
    if (wasRunning) {
      request(STOP_ROSPEC, roSpecIdBody(ROSPEC_ID));
    }
    if (!wasDisabled) {
      request(DISABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    }
    request(DELETE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    request(ADD_ROSPEC, LlrpMessages.addRoSpecBody(ROSPEC_ID, filter));
    if (!wasDisabled) {
      request(ENABLE_ROSPEC, roSpecIdBody(ROSPEC_ID));
    }
    if (wasRunning) {
      request(START_ROSPEC, roSpecIdBody(ROSPEC_ID));
    }
  }

  private void notifyRoSpecState(final boolean wasRunning, final boolean wasDisabled) {
    if (wasRunning) {
      listener.onState("INVENTORY_RUNNING", ROSPEC_PREFIX + ROSPEC_ID + " active");
    } else if (wasDisabled) {
      listener.onState("ROSPEC_DISABLED", ROSPEC_PREFIX + ROSPEC_ID + " disabled");
    } else {
      listener.onState(STATE_CONNECTED, ROSPEC_PREFIX + ROSPEC_ID + ENABLED_SUFFIX);
    }
  }

  public interface Listener {
    void onReads(final List<TagRead> reads);

    void onState(final String state, final String detail);
  }

  private record PowerSetting(int antenna, int dbm) {
  }
}
