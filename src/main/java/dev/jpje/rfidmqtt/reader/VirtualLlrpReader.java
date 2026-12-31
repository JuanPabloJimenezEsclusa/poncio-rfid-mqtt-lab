package dev.jpje.rfidmqtt.reader;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

import dev.jpje.rfidmqtt.epc.Sgtin96;
import dev.jpje.rfidmqtt.llrp.Llrp;
import dev.jpje.rfidmqtt.llrp.LlrpMessages;
import dev.jpje.rfidmqtt.llrp.RoSpecState;
import dev.jpje.rfidmqtt.llrp.RoSpecStateMachine;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Emulated fixed RFID reader that speaks LLRP over TCP (server side, like a real reader on port 5084).
 * It keeps a simulated "RF field" (the tags in front of the antennas). While a ROSpec is active,
 * it sends one RO_ACCESS_REPORT every report period with the tags that it "sees".
 * shortcut: one LLRP client at a time and no GET_READER_CAPABILITIES / GET_READER_CONFIG, enough for the lab.
 */
public final class VirtualLlrpReader implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(VirtualLlrpReader.class);
  private static final long KEEPALIVE_PERIOD_MS = 5000;
  private static final int DEFAULT_POWER_DBM = 27;
  private static final int MIN_POWER_DBM = 5;

  private final int port;
  private final String bindAddress;
  private final int antennas;
  private final long reportPeriodMs;
  private final Map<String, Scenario> scenarios;
  private final int[] powerDbm;
  private final Map<String, VirtualTag> field = new ConcurrentHashMap<>();
  private final Map<Long, RoSpecState> roSpecs = new ConcurrentHashMap<>();
  private final AtomicLong nextSerial = new AtomicLong(1);
  private final AtomicInteger messageId = new AtomicInteger(1000);
  private final AtomicInteger sessionVersion = new AtomicInteger(INITIAL_VERSION);
  private final AtomicBoolean versionNegotiated = new AtomicBoolean();
  private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(1);
  // Select filter (what the reader is told to look for) and memory reads (what it reports)
  private final AtomicReference<String> epcPrefix = new AtomicReference<>("");
  private final AtomicBoolean readTid = new AtomicBoolean();
  private final AtomicBoolean readUser = new AtomicBoolean();
  private final AtomicReference<OutputStream> client = new AtomicReference<>();
  private final AtomicReference<IntConsumer> onChange = new AtomicReference<>(_ -> {
  });
  private Random random = new Random();
  private Scenario scenario;
  private int tick;
  private int nextEvent;
  private ServerSocket server;

  public VirtualLlrpReader(final int port, final int antennas, final long reportPeriodMs, final int initialTags) {
    this(port, antennas, reportPeriodMs, initialTags, Map.of(), null, "127.0.0.1");
  }

  public VirtualLlrpReader(final int port, final int antennas, final long reportPeriodMs, final int initialTags,
                           final Map<String, Scenario> scenarios, final String scenarioName) {
    this(port, antennas, reportPeriodMs, initialTags, scenarios, scenarioName, "127.0.0.1");
  }

  public VirtualLlrpReader(final int port, final int antennas, final long reportPeriodMs, final int initialTags,
                           final Map<String, Scenario> scenarios, final String scenarioName, final String bindAddress) {
    this.port = port;
    this.bindAddress = bindAddress;
    this.antennas = antennas;
    this.reportPeriodMs = reportPeriodMs;
    this.scenarios = scenarios == null ? Map.of() : scenarios;
    this.powerDbm = new int[antennas + 1];
    Arrays.fill(this.powerDbm, DEFAULT_POWER_DBM);
    if (scenarioName != null && !scenarioName.isBlank()) {
      applyScenario(scenarioName);
    } else {
      addRandomTags(initialTags);
    }
  }

  private static String resolveEpc(final String spec) {
    final String rawSpec = spec.trim();
    if (rawSpec.startsWith("urn:epc:tag:sgtin-96:")) {
      return Sgtin96.parse(rawSpec.substring("urn:epc:tag:sgtin-96:".length())).toHex();
    }
    if (rawSpec.startsWith("sgtin:")) {
      return Sgtin96.parse(rawSpec.substring("sgtin:".length())).toHex();
    }
    if (rawSpec.startsWith("epc:")) {
      return rawSpec.substring(4).toUpperCase();
    }
    return rawSpec.toUpperCase();
  }

  public void start() throws IOException {
    final InetAddress addr = InetAddress.getByName(bindAddress);
    server = new ServerSocket(port, 50, addr);
    Thread.ofVirtual().name("llrp-reader-accept").start(this::acceptLoop);
    timer.scheduleAtFixedRate(this::sendReport, reportPeriodMs, reportPeriodMs, TimeUnit.MILLISECONDS);
    timer.scheduleAtFixedRate(() -> send(KEEPALIVE, new byte[0]), KEEPALIVE_PERIOD_MS, KEEPALIVE_PERIOD_MS,
      TimeUnit.MILLISECONDS);
    LOG.info("Virtual LLRP reader listening on port {}", getPort());
  }

  // ---- simulated RF field (the physical world) ----

  public int getPort() {
    return server.getLocalPort();
  }

  /**
   * Loads a named scenario: resets the field, the seed and the tick counter.
   */
  public synchronized void applyScenario(final String name) {
    final Scenario scenarioDefinition = scenarios.get(name);
    if (scenarioDefinition == null) {
      throw new IllegalArgumentException("Unknown scenario '" + name + "'");
    }
    scenario = scenarioDefinition;
    tick = 0;
    nextEvent = 0;
    field.clear();
    nextSerial.set(1);
    random = new Random(scenarioDefinition.seed() == null ? 0L : scenarioDefinition.seed());
    addTags(scenarioDefinition.tags());
    changed();
    LOG.info("Scenario '{}' loaded: {} tags, {} events", name, field.size(),
      scenarioDefinition.timeline().size());
  }

  /**
   * Called whenever the field changes, so the retained topic can tell the truth.
   */
  public void onChange(final IntConsumer listener) {
    onChange.set(listener);
  }

  /**
   * Puts n new garments (SGTIN-96, fictitious company prefix 8400000) in front of the antennas.
   */
  public synchronized void addRandomTags(final int count) {
    for (int index = 0; index < count; index++) {
      final long item = random.nextLong(1, 99_999);
      final String epc = new Sgtin96(1, 5, 8_400_000, item, nextSerial.getAndIncrement()).toHex();
      field.put(epc, tagFor(epc));
    }
    changed();
  }

  /**
   * Adds explicit tags: {@code sgtin:filter.prefix.item.serial}, {@code epc:HEX} or bare HEX.
   */
  public void addTags(final List<String> specs) {
    for (final String spec : specs) {
      final String epc = resolveEpc(spec);
      field.put(epc, tagFor(epc));
    }
    if (!specs.isEmpty()) {
      changed();
    }
  }

  public void removeTags(final List<String> specs) {
    for (final String spec : specs) {
      field.remove(resolveEpc(spec));
    }
    if (!specs.isEmpty()) {
      changed();
    }
  }

  public synchronized void removeRandomTags(final int count) {
    field.keySet().stream().sorted().limit(count).toList().forEach(field::remove);
    changed();
  }

  public void clearField() {
    field.clear();
    changed();
  }

  // ---- reader configuration (a real reader gets this through SET_READER_CONFIG) ----

  public int fieldSize() {
    return field.size();
  }

  /**
   * dBm per antenna; 0 means every antenna. Lower power = fewer reads and worse RSSI.
   */
  public synchronized void setPower(final int antenna, final int dbm) {
    final int power = Math.clamp(dbm, 0, 33);
    if (antenna <= 0) {
      Arrays.fill(powerDbm, power);
    } else if (antenna <= antennas) {
      powerDbm[antenna] = power;
    } else {
      throw new IllegalArgumentException("antenna 0.." + antennas);
    }
    LOG.info("Antenna power set to {} dBm (antenna {})", power, antenna);
  }

  public synchronized int power(final int antenna) {
    return powerDbm[Math.clamp(antennas, 1, antenna)];
  }

  /**
   * Select filter: only EPCs with this prefix are put into reports.
   */
  public void filter(final String prefix) {
    this.epcPrefix.set(prefix == null ? "" : prefix.toUpperCase());
  }

  /**
   * Turns memory reads on: TID and USER then travel with every read.
   */
  public void memory(final boolean tid, final boolean user) {
    this.readTid.set(tid);
    this.readUser.set(user);
  }

  public Map<String, Object> config() {
    final List<Map<String, Object>> antennasList = new ArrayList<>();
    for (int antenna = 1; antenna <= antennas; antenna++) {
      antennasList.add(Map.of("id", antenna, "powerDbm", powerDbm[antenna]));
    }
    return Map.of("antennas", antennasList, "filter", epcPrefix.get(),
      "readTid", readTid.get(), "readUser", readUser.get());
  }

  @Override
  public void close() throws IOException {
    timer.shutdownNow();
    if (server != null) {
      server.close();
    }
  }

  /**
   * EPCs currently in the field, for tests and teaching checks.
   */
  java.util.Set<String> fieldEpcs() {
    return java.util.Set.copyOf(field.keySet());
  }

  /**
   * One inventory round over the whole field. Deterministic for a given seed and tick sequence.
   */
  synchronized List<TagRead> readRound() {
    tick++;
    applyDueEvents();
    final long now = System.currentTimeMillis() * 1000;
    // avoid per-iteration startsWith check when no filter is active
    final String prefix = epcPrefix.get();
    final boolean filtered = !prefix.isEmpty();
    // Pre-size avoids internal array resizing during hot inventory loop
    final List<TagRead> reads = new ArrayList<>(filtered ? 0 : field.size());
    for (final VirtualTag tag : field.values()) {
      if (filtered && !tag.epc().startsWith(prefix)) {
        continue; // Select: the reader ignores tags that do not match the filter
      }
      final TagRead read = sample(tag, now);
      if (read != null) {
        reads.add(read);
      }
    }
    reads.sort(Comparator.comparing(TagRead::epcHex));
    return reads;
  }

  private void changed() {
    onChange.get().accept(field.size());
  }

  private synchronized VirtualTag tagFor(final String epc) {
    return new VirtualTag(epc, "%024X".formatted(new BigInteger(96, random)), "%08X".formatted(random.nextInt()));
  }

  // ---- LLRP server ----

  private void acceptLoop() {
    while (!server.isClosed()) {
      try (Socket socket = server.accept()) {
        socket.setTcpNoDelay(true);
        sessionVersion.set(INITIAL_VERSION);
        versionNegotiated.set(false);
        LOG.info("LLRP client connected from {}", socket.getRemoteSocketAddress());
        client.set(socket.getOutputStream());
        send(READER_EVENT_NOTIFICATION, LlrpMessages.readerEventConnectionSuccess());

        try (final DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()))) {
          serveUntilClose(in);
        }
      } catch (EOFException | SocketException _) {
        LOG.info("LLRP client disconnected");
      } catch (final IOException exception) {
        LOG.warn("LLRP session error: {}", exception.getMessage());
      } finally {
        client.set(null);
        roSpecs.clear(); // a real reader keeps ROSpecs; clearing keeps every lab session clean
      }
    }
  }

  private void serveUntilClose(final DataInputStream in) throws IOException {
    Llrp.Message message = Llrp.read(in);
    while (handle(message)) {
      message = Llrp.read(in);
    }
  }

  /**
   * Returns false when the client asks to close the connection.
   */
  private boolean handle(final Llrp.Message message) {
    if (handleVersionMessage(message)) {
      return true;
    }
    if (message.version() != sessionVersion.get()) {
      replyVersion(message, ERROR_MESSAGE, M_UNSUPPORTED_VERSION,
        String.format("Unsupported LLRP version %d", message.version()), message.version());
      return true;
    }
    switch (message.type()) {
      case ADD_ROSPEC -> handleAddRoSpec(message);
      case ENABLE_ROSPEC -> transition(message, ENABLE_ROSPEC_RESPONSE);
      case START_ROSPEC -> transition(message, START_ROSPEC_RESPONSE);
      case STOP_ROSPEC -> transition(message, STOP_ROSPEC_RESPONSE);
      case DISABLE_ROSPEC -> transition(message, DISABLE_ROSPEC_RESPONSE);
      case DELETE_ROSPEC -> handleDeleteRoSpec(message);
      case SET_READER_CONFIG -> handleSetReaderConfig(message);
      case KEEPALIVE_ACK -> LOG.debug("KEEPALIVE_ACK");
      case CLOSE_CONNECTION -> {
        reply(message, CLOSE_CONNECTION_RESPONSE, M_SUCCESS, "");
        return false;
      }
      default -> reply(message, ERROR_MESSAGE, M_UNSUPPORTED_MESSAGE,
        String.format("Unsupported message type %d", message.type()));
    }
    return true;
  }

  private void handleAddRoSpec(final Llrp.Message message) {
    try {
      final var info = LlrpMessages.inspectAddRoSpec(message.body());
      final boolean added = roSpecs.putIfAbsent(info.roSpecId(), RoSpecStateMachine.initial()) == null;
      if (added) {
        filter(info.epcPrefix());
      }
      reply(message, ADD_ROSPEC_RESPONSE, added ? M_SUCCESS : M_FIELD_ERROR,
        added ? "" : "ROSpecID exists");
    } catch (final IllegalArgumentException exception) {
      reply(message, ADD_ROSPEC_RESPONSE, M_FIELD_ERROR, exception.getMessage());
    }
  }

  private void handleDeleteRoSpec(final Llrp.Message message) {
    final long id = readU32(message.body(), 0);
    final boolean ok;
    if (id == 0) {
      deleteAll();
      ok = true;
    } else {
      ok = roSpecs.remove(id) != null;
    }
    if (ok && roSpecs.isEmpty()) {
      filter("");
    }
    reply(message, DELETE_ROSPEC_RESPONSE, ok ? M_SUCCESS : M_FIELD_ERROR, ok ? "" : "Unknown ROSpecID");
  }

  private void handleSetReaderConfig(final Llrp.Message message) {
    try {
      final var config = LlrpMessages.parseSetReaderConfig(message.body());
      for (final var antenna : config.antennas()) {
        if (antenna.antennaId() < 0 || antenna.antennaId() > antennas) {
          throw new IllegalArgumentException("antenna 0.." + antennas);
        }
      }
      if (config.resetToFactoryDefaults()) {
        setPower(0, DEFAULT_POWER_DBM);
      }
      for (final var antenna : config.antennas()) {
        if (antenna.powerDbm() != null) {
          setPower(antenna.antennaId(), antenna.powerDbm());
        }
      }
      reply(message, SET_READER_CONFIG_RESPONSE, M_SUCCESS, "");
    } catch (final IllegalArgumentException exception) {
      reply(message, SET_READER_CONFIG_RESPONSE, M_FIELD_ERROR, exception.getMessage());
    }
  }

  private boolean handleVersionMessage(final Llrp.Message message) {
    if (message.type() == GET_SUPPORTED_VERSION) {
      handleGetSupportedVersion(message);
      return true;
    }
    if (message.type() == SET_PROTOCOL_VERSION) {
      handleSetProtocolVersion(message);
      return true;
    }
    return false;
  }

  private void handleGetSupportedVersion(final Llrp.Message message) {
    final int replyVersion = versionNegotiated.get() ? sessionVersion.get() : NEGOTIATION_VERSION;
    if (message.version() != replyVersion) {
      replyVersion(message, ERROR_MESSAGE, M_UNSUPPORTED_VERSION,
        String.format("Unsupported LLRP version %d", message.version()), message.version());
      return;
    }
    sendWithVersion(GET_SUPPORTED_VERSION_RESPONSE, message.id(),
      LlrpMessages.getSupportedVersionResponse(sessionVersion.get(), VERSION), replyVersion);
  }

  private void handleSetProtocolVersion(final Llrp.Message message) {
    if (message.version() != NEGOTIATION_VERSION) {
      replyVersion(message, ERROR_MESSAGE, M_UNSUPPORTED_VERSION,
        "SET_PROTOCOL_VERSION must use version " + NEGOTIATION_VERSION, message.version());
      return;
    }
    if (versionNegotiated.get()) {
      replyVersion(message, SET_PROTOCOL_VERSION_RESPONSE, M_UNEXPECTED_MESSAGE, "", NEGOTIATION_VERSION);
      return;
    }
    final int requested;
    try {
      requested = LlrpMessages.protocolVersion(message.body());
    } catch (final IllegalArgumentException exception) {
      replyVersion(message, SET_PROTOCOL_VERSION_RESPONSE, M_FIELD_ERROR, exception.getMessage(),
        NEGOTIATION_VERSION);
      return;
    }
    if (requested != VERSION) {
      replyVersion(message, SET_PROTOCOL_VERSION_RESPONSE, M_UNSUPPORTED_VERSION, "",
        NEGOTIATION_VERSION);
      return;
    }
    sessionVersion.set(requested);
    versionNegotiated.set(true);
    LOG.info("LLRP protocol version negotiated: {}", requested);
    replyVersion(message, SET_PROTOCOL_VERSION_RESPONSE, M_SUCCESS, "", NEGOTIATION_VERSION);
  }

  private boolean deleteAll() {
    roSpecs.clear();
    return true;
  }

  private void transition(final Llrp.Message message, final int responseType) {
    final long id = readU32(message.body(), 0);
    final RoSpecState current = roSpecs.get(id);
    final var next = RoSpecStateMachine.next(current, message.type());
    if (next.isPresent()) {
      roSpecs.put(id, next.get());
      LOG.info("ROSpec {}: {} -> {}", id, current, next.get());
    }
    reply(message, responseType, next.isPresent() ? M_SUCCESS : M_FIELD_ERROR,
      next.isPresent() ? ""
        : String.format("Illegal %s on ROSpec %d in state %s",
        RoSpecStateMachine.commandName(message.type()), id, current));
  }

  private void reply(final Llrp.Message request, final int type, final int status, final String text) {
    replyVersion(request, type, status, text, sessionVersion.get());
  }

  private void replyVersion(final Llrp.Message request, final int type, final int status,
                            final String text, final int version) {
    sendWithVersion(type, request.id(), Llrp.llrpStatus(status, text), version);
  }

  private synchronized TagRead sample(final VirtualTag tag, final long now) {
    final int antenna = random.nextInt(1, antennas + 1);
    final int power = powerDbm[antenna];
    // the lab's calibration knob: power sets both how often a tag is seen and how strong it sounds
    final double chance = Math.clamp((power - MIN_POWER_DBM) / 25.0 * 0.9 + 0.05, 0.02, 0.98);
    if (random.nextDouble() >= chance) {
      return null;
    }
    final int rssi = (int) Math.clamp(random.nextInt(-75, -35) + (power - DEFAULT_POWER_DBM) * 1.5, -90, -30);
    return new TagRead(tag.epc(), antenna, rssi, now, random.nextInt(1, 6),
      readTid.get() ? tag.tid() : null, readUser.get() ? tag.user() : null);
  }

  /**
   * Scenario events fire on a tick index, not on wall time, so a slow JVM does not change the result.
   */
  private void applyDueEvents() {
    if (scenario == null) {
      return;
    }
    final List<Scenario.Event> timeline = scenario.timeline();
    while (nextEvent < timeline.size()) {
      final Scenario.Event event = timeline.get(nextEvent);
      final long atMs = event.atMs() == null ? 0 : event.atMs();
      final int due = (int) Math.max(1, (atMs + reportPeriodMs - 1) / reportPeriodMs);
      if (due > tick) {
        return;
      }
      addTags(event.add());
      removeTags(event.remove());
      if (event.addCount() != null) {
        addRandomTags(event.addCount());
      }
      nextEvent++;
    }
  }

  private void sendReport() {
    final List<TagRead> reads = readRound();
    if (reads.isEmpty()) {
      return;
    }
    roSpecs.forEach((id, state) -> {
      if (state == RoSpecState.ACTIVE) {
        send(RO_ACCESS_REPORT, LlrpMessages.roAccessReport(id, reads));
      }
    });
  }

  private void send(final int type, final byte[] body) {
    sendWithVersion(type, messageId.incrementAndGet(), body, sessionVersion.get());
  }

  private synchronized void sendWithVersion(final int type, final int id, final byte[] body,
                                            final int version) {
    final OutputStream out = client.get();
    if (out == null) {
      return;
    }
    try {
      Llrp.write(out, new Llrp.Message(version, type, id, body));
    } catch (final IOException exception) {
      LOG.debug("Send failed: {}", exception.getMessage());
    }
  }
}
