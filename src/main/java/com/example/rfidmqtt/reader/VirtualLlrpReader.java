package com.example.rfidmqtt.reader;

import static com.example.rfidmqtt.llrp.Llrp.*;

import com.example.rfidmqtt.epc.Sgtin96;
import com.example.rfidmqtt.llrp.Llrp;
import com.example.rfidmqtt.llrp.LlrpMessages;
import com.example.rfidmqtt.llrp.TagRead;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Emulated fixed RFID reader that speaks LLRP over TCP (server side, like a real reader on port 5084).
 * It keeps a simulated "RF field" (the tags in front of the antennas). While a ROSpec is active,
 * it sends one RO_ACCESS_REPORT every report period with the tags that it "sees".
 * shortcut: one LLRP client at a time and no SET_READER_CONFIG / capabilities, enough for the lab.
 */
public class VirtualLlrpReader implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(VirtualLlrpReader.class);
  private static final long KEEPALIVE_PERIOD_MS = 5000;
  private static final int DEFAULT_POWER_DBM = 27;
  private static final int MIN_POWER_DBM = 5;

  enum RoSpecState { DISABLED, INACTIVE, ACTIVE }

  /**
   * The LLRP 1.0.1 ROSpec state machine as a table: for each command, from which states it is legal.
   * Keying on the command (not only on the destination) is what makes ENABLE from ACTIVE an error
   * even though STOP goes to the same INACTIVE state.
   */
  private static final Map<Integer, Set<RoSpecState>> ALLOWED_FROM = Map.of(
      ENABLE_ROSPEC, Set.of(RoSpecState.DISABLED),
      START_ROSPEC, Set.of(RoSpecState.INACTIVE),
      STOP_ROSPEC, Set.of(RoSpecState.ACTIVE));

  private final int port;
  private final int antennas;
  private final long reportPeriodMs;
  private final Map<String, Scenario> scenarios;
  private final int[] powerDbm;
  private final Map<String, VirtualTag> field = new ConcurrentHashMap<>();
  private final Map<Long, RoSpecState> roSpecs = new ConcurrentHashMap<>();
  private final AtomicLong nextSerial = new AtomicLong(1);
  private final AtomicInteger messageId = new AtomicInteger(1000);
  private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(1);
  private Random random = new Random();
  private Scenario scenario;
  private int tick;
  private int nextEvent;
  // Select filter (what the reader is told to look for) and memory reads (what it reports)
  private volatile String epcPrefix = "";
  private volatile boolean readTid;
  private volatile boolean readUser;
  private ServerSocket server;
  private volatile OutputStream client;
  private volatile IntConsumer onChange = _ -> { };

  public VirtualLlrpReader(int port, int antennas, long reportPeriodMs, int initialTags) {
    this(port, antennas, reportPeriodMs, initialTags, Map.of(), null);
  }

  public VirtualLlrpReader(int port, int antennas, long reportPeriodMs, int initialTags,
      Map<String, Scenario> scenarios, String scenarioName) {
    this.port = port;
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

  public void start() throws IOException {
    server = new ServerSocket(port);
    Thread.ofVirtual().name("llrp-reader-accept").start(this::acceptLoop);
    timer.scheduleAtFixedRate(this::sendReport, reportPeriodMs, reportPeriodMs, TimeUnit.MILLISECONDS);
    timer.scheduleAtFixedRate(() -> send(KEEPALIVE, new byte[0]), KEEPALIVE_PERIOD_MS, KEEPALIVE_PERIOD_MS,
        TimeUnit.MILLISECONDS);
    LOG.info("Virtual LLRP reader listening on port {}", getPort());
  }

  public int getPort() {
    return server.getLocalPort();
  }

  // ---- simulated RF field (the physical world) ----

  /** Loads a named scenario: resets the field, the seed and the tick counter. */
  public synchronized void applyScenario(String name) {
    Scenario s = scenarios.get(name);
    if (s == null) {
      throw new IllegalArgumentException("Unknown scenario '" + name + "'");
    }
    scenario = s;
    tick = 0;
    nextEvent = 0;
    field.clear();
    nextSerial.set(1);
    random = new Random(s.seed() == null ? 0L : s.seed());
    addTags(s.tags());
    changed();
    LOG.info("Scenario '{}' loaded: {} tags, {} events", name, field.size(), s.timeline().size());
  }

  /** Called whenever the field changes, so the retained topic can tell the truth. */
  public void onChange(IntConsumer listener) {
    this.onChange = listener;
  }

  private void changed() {
    onChange.accept(field.size());
  }

  /** Puts n new garments (SGTIN-96, fictitious company prefix 8400000) in front of the antennas. */
  public void addRandomTags(int n) {
    for (int i = 0; i < n; i++) {
      long item = random.nextLong(1, 99_999);
      String epc = new Sgtin96(1, 5, 8_400_000, item, nextSerial.getAndIncrement()).toHex();
      field.put(epc, tagFor(epc));
    }
    changed();
  }

  /** Adds explicit tags: {@code sgtin:filter.prefix.item.serial}, {@code epc:HEX} or bare HEX. */
  public void addTags(List<String> specs) {
    for (String spec : specs) {
      String epc = resolveEpc(spec);
      field.put(epc, tagFor(epc));
    }
    if (!specs.isEmpty()) {
      changed();
    }
  }

  public void removeTags(List<String> specs) {
    for (String spec : specs) {
      field.remove(resolveEpc(spec));
    }
    if (!specs.isEmpty()) {
      changed();
    }
  }

  public synchronized void removeRandomTags(int n) {
    field.keySet().stream().sorted().limit(n).toList().forEach(field::remove);
    changed();
  }

  public void clearField() {
    field.clear();
    changed();
  }

  public int fieldSize() {
    return field.size();
  }

  // ---- reader configuration (a real reader gets this through SET_READER_CONFIG) ----

  /** dBm per antenna; 0 means every antenna. Lower power = fewer reads and worse RSSI. */
  public synchronized void setPower(int antenna, int dbm) {
    int power = Math.clamp(dbm, 0, 33);
    if (antenna <= 0) {
      Arrays.fill(powerDbm, power);
    } else if (antenna <= antennas) {
      powerDbm[antenna] = power;
    } else {
      throw new IllegalArgumentException("antenna 0.." + antennas);
    }
    LOG.info("Antenna power set to {} dBm (antenna {})", power, antenna);
  }

  public synchronized int power(int antenna) {
    return powerDbm[Math.clamp(antennas, 1, antenna)];
  }

  /** Select filter: only EPCs with this prefix are put into reports. */
  public void filter(String prefix) {
    this.epcPrefix = prefix == null ? "" : prefix.toUpperCase();
  }

  /** Turns memory reads on: TID and USER then travel with every read. */
  public void memory(boolean tid, boolean user) {
    this.readTid = tid;
    this.readUser = user;
  }

  public Map<String, Object> config() {
    List<Map<String, Object>> antennasList = new ArrayList<>();
    for (int i = 1; i <= antennas; i++) {
      antennasList.add(Map.of("id", i, "powerDbm", powerDbm[i]));
    }
    return Map.of("antennas", antennasList, "filter", epcPrefix,
        "readTid", readTid, "readUser", readUser);
  }

  /** EPCs currently in the field, for tests and teaching checks. */
  java.util.Set<String> fieldEpcs() {
    return java.util.Set.copyOf(field.keySet());
  }

  private static String resolveEpc(String spec) {
    String s = spec.trim();
    if (s.startsWith("urn:epc:tag:sgtin-96:")) {
      return Sgtin96.parse(s.substring("urn:epc:tag:sgtin-96:".length())).toHex();
    }
    if (s.startsWith("sgtin:")) {
      return Sgtin96.parse(s.substring("sgtin:".length())).toHex();
    }
    if (s.startsWith("epc:")) {
      return s.substring(4).toUpperCase();
    }
    return s.toUpperCase();
  }

  private VirtualTag tagFor(String epc) {
    return new VirtualTag(epc, "%024X".formatted(new BigInteger(96, random)), "%08X".formatted(random.nextInt()));
  }

  // ---- LLRP server ----

  private void acceptLoop() {
    while (!server.isClosed()) {
      try (Socket s = server.accept()) {
        s.setTcpNoDelay(true);
        LOG.info("LLRP client connected from {}", s.getRemoteSocketAddress());
        client = s.getOutputStream();
        send(READER_EVENT_NOTIFICATION, LlrpMessages.readerEventConnectionSuccess());
        serve(new DataInputStream(new BufferedInputStream(s.getInputStream())));
      } catch (EOFException | SocketException e) {
        LOG.info("LLRP client disconnected");
      } catch (IOException e) {
        LOG.warn("LLRP session error: {}", e.getMessage());
      } finally {
        client = null;
        roSpecs.clear(); // a real reader keeps ROSpecs; clearing keeps every lab session clean
      }
    }
  }

  private void serve(DataInputStream in) throws IOException {
    while (true) {
      Llrp.Message m = Llrp.read(in);
      switch (m.type()) {
        case ADD_ROSPEC -> {
          long id = LlrpMessages.roSpecIdFromAdd(m.body());
          boolean added = roSpecs.putIfAbsent(id, RoSpecState.DISABLED) == null;
          reply(m, ADD_ROSPEC_RESPONSE, added ? M_SUCCESS : M_FIELD_ERROR, added ? "" : "ROSpecID exists");
        }
        case ENABLE_ROSPEC -> transition(m, ENABLE_ROSPEC_RESPONSE, RoSpecState.INACTIVE);
        case START_ROSPEC -> transition(m, START_ROSPEC_RESPONSE, RoSpecState.ACTIVE);
        case STOP_ROSPEC -> transition(m, STOP_ROSPEC_RESPONSE, RoSpecState.INACTIVE);
        case DELETE_ROSPEC -> {
          long id = readU32(m.body(), 0);
          boolean ok = id == 0 ? deleteAll() : roSpecs.remove(id) != null;
          reply(m, DELETE_ROSPEC_RESPONSE, ok ? M_SUCCESS : M_FIELD_ERROR, ok ? "" : "Unknown ROSpecID");
        }
        case KEEPALIVE_ACK -> LOG.debug("KEEPALIVE_ACK");
        case CLOSE_CONNECTION -> {
          reply(m, CLOSE_CONNECTION_RESPONSE, M_SUCCESS, "");
          return;
        }
        default -> reply(m, ERROR_MESSAGE, M_UNSUPPORTED_MESSAGE, "Unsupported message type " + m.type());
      }
    }
  }

  private boolean deleteAll() {
    roSpecs.clear();
    return true;
  }

  private void transition(Llrp.Message m, int responseType, RoSpecState target) {
    long id = readU32(m.body(), 0);
    RoSpecState current = roSpecs.get(id);
    boolean valid = current != null && ALLOWED_FROM.getOrDefault(m.type(), Set.of()).contains(current);
    if (valid) {
      roSpecs.put(id, target);
      LOG.info("ROSpec {}: {} -> {}", id, current, target);
    }
    reply(m, responseType, valid ? M_SUCCESS : M_FIELD_ERROR,
        valid ? "" : "Illegal " + typeName(m.type()) + " on ROSpec " + id + " in state " + current);
  }

  private static String typeName(int type) {
    return switch (type) {
      case ENABLE_ROSPEC -> "ENABLE_ROSPEC";
      case START_ROSPEC -> "START_ROSPEC";
      case STOP_ROSPEC -> "STOP_ROSPEC";
      default -> "message " + type;
    };
  }

  private void reply(Llrp.Message request, int type, int status, String text) {
    sendWithId(type, request.id(), Llrp.llrpStatus(status, text));
  }

  /** One inventory round over the whole field. Deterministic for a given seed and tick sequence. */
  synchronized List<TagRead> readRound() {
    tick++;
    applyDueEvents();
    long now = System.currentTimeMillis() * 1000;
    List<TagRead> reads = new ArrayList<>();
    for (VirtualTag t : field.values()) {
      if (!epcPrefix.isEmpty() && !t.epc().startsWith(epcPrefix)) {
        continue; // Select: the reader ignores tags that do not match the filter
      }
      int antenna = random.nextInt(1, antennas + 1);
      int power = powerDbm[antenna];
      // the lab's calibration knob: power sets both how often a tag is seen and how strong it sounds
      double chance = Math.clamp((power - MIN_POWER_DBM) / 25.0 * 0.9 + 0.05, 0.02, 0.98);
      if (random.nextDouble() >= chance) {
        continue;
      }
      int rssi = (int) Math.clamp(random.nextInt(-75, -35) + (power - DEFAULT_POWER_DBM) * 1.5, -90, -30);
      reads.add(new TagRead(t.epc(), antenna, rssi, now, random.nextInt(1, 6),
          readTid ? t.tid() : null, readUser ? t.user() : null));
    }
    reads.sort(Comparator.comparing(TagRead::epcHex));
    return reads;
  }

  /** Scenario events fire on a tick index, not on wall time, so a slow JVM does not change the result. */
  private void applyDueEvents() {
    if (scenario == null) {
      return;
    }
    List<Scenario.Event> timeline = scenario.timeline();
    while (nextEvent < timeline.size()) {
      Scenario.Event e = timeline.get(nextEvent);
      long at = e.atMs() == null ? 0 : e.atMs();
      int due = (int) Math.max(1, (at + reportPeriodMs - 1) / reportPeriodMs);
      if (due > tick) {
        return;
      }
      addTags(e.add());
      removeTags(e.remove());
      if (e.addCount() != null) {
        addRandomTags(e.addCount());
      }
      nextEvent++;
    }
  }

  private void sendReport() {
    List<TagRead> reads = readRound();
    if (reads.isEmpty()) {
      return;
    }
    roSpecs.forEach((id, state) -> {
      if (state == RoSpecState.ACTIVE) {
        send(RO_ACCESS_REPORT, LlrpMessages.roAccessReport(id, reads));
      }
    });
  }

  private void send(int type, byte[] body) {
    sendWithId(type, messageId.incrementAndGet(), body);
  }

  private synchronized void sendWithId(int type, int id, byte[] body) {
    OutputStream out = client;
    if (out == null) {
      return;
    }
    try {
      Llrp.write(out, new Llrp.Message(type, id, body));
    } catch (IOException e) {
      LOG.debug("Send failed: {}", e.getMessage());
    }
  }

  @Override
  public void close() throws IOException {
    timer.shutdownNow();
    if (server != null) {
      server.close();
    }
  }
}
