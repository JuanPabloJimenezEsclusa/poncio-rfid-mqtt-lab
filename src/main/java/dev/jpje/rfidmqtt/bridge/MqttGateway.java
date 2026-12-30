package dev.jpje.rfidmqtt.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.MqttGlobalPublishFilter;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.datatypes.MqttTopic;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserProperties;
import com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserProperty;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PayloadFormatIndicator;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PublishResult;
import dev.jpje.rfidmqtt.LabProperties;
import dev.jpje.rfidmqtt.epc.Sgtin96;
import dev.jpje.rfidmqtt.llrp.TagRead;
import dev.jpje.rfidmqtt.reader.VirtualLlrpReader;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Bridge between LLRP and MQTT.
 * Publishes:  {root}/{reader}/reads (QoS 0), {root}/{reader}/status (QoS 1, retained, LWT = OFFLINE),
 *             {root}/{reader}/cmd/reply (QoS 1), {root}/{reader}/field (QoS 1, retained).
 * Consumes:   {root}/{reader}/cmd  {"action":"start|stop|enable|disable","requestId":"..."}
 *             -> LLRP START/STOP/ENABLE/DISABLE_ROSPEC
 *             {root}/{reader}/sim  {"action":"addTags|removeTags|clear|script","epcs":[...],"count":n}
 */
public final class MqttGateway implements LlrpClient.Listener, AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(MqttGateway.class);
  // QoS 1 command survive a bridge restart only if the session does; 0 = expire with the connection
  private static final long SESSION_EXPIRY_SECONDS = 300;
  private static final String FIELD_READER_ID = "readerId";
  private static final String FIELD_TIMESTAMP = "timestamp";
  private static final String FIELD_DETAIL = "detail";
  private static final String STATUS_SUFFIX = "/status";
  private static final int MAX_SIMULATION_TAGS = 500;
  private static final int DEFAULT_SIMULATION_POWER_DBM = 27;

  private final ObjectMapper json = new ObjectMapper();
  private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();
  private final String root;
  private final String base;
  private final String readerId;
  private final Mqtt5AsyncClient mqtt;
  private final Mqtt5UserProperties props;
  private final AtomicReference<LlrpClient> llrp = new AtomicReference<>();
  private final AtomicReference<VirtualLlrpReader> reader = new AtomicReference<>();
  private final AtomicReference<String> lastStatus = new AtomicReference<>();

  public MqttGateway(final LabProperties.Mqtt cfg, final String readerId) {
    this.root = cfg.topicRoot();
    this.readerId = readerId;
    this.base = cfg.topicRoot() + "/" + readerId;
    this.props = Mqtt5UserProperties.of(
        Mqtt5UserProperty.of(FIELD_READER_ID, readerId),
        Mqtt5UserProperty.of("schema", "2"));
    final URI broker = URI.create(cfg.url());
    // Stable per root+reader: the persistent session depends on it, and the root avoids
    // clashing with another demo instance sharing a public broker.
    final String clientScope = root.replaceAll("[^A-Za-z0-9_-]", "-");
    final var builder = MqttClient.builder()
        .useMqttVersion5()
        .identifier("bridge-" + clientScope + "-" + readerId)
        .serverHost(broker.getHost())
        .serverPort(broker.getPort())
        .automaticReconnectWithDefaultConfig()
        .willPublish()
          .topic(base + STATUS_SUFFIX)
          .payload(statusJson("OFFLINE", "bridge lost").getBytes(StandardCharsets.UTF_8))
          .qos(MqttQos.AT_LEAST_ONCE)
          .retain(true)
          .contentType("application/json")
        .applyWillPublish()
        .addConnectedListener(_ -> onConnected())
        .addDisconnectedListener(context -> LOG.warn("MQTT connection lost: {}",
            context.getCause().getMessage()));
    if (cfg.username() != null && !cfg.username().isBlank()) {
      builder.simpleAuth()
          .username(cfg.username())
          .password(cfg.password() == null ? new byte[0] : cfg.password().getBytes(StandardCharsets.UTF_8))
          .applySimpleAuth();
    }
    if (cfg.caCert() != null && !cfg.caCert().isBlank()) {
      builder.sslConfig().trustManagerFactory(trustManager(cfg.caCert())).applySslConfig();
    } else if ("ssl".equalsIgnoreCase(broker.getScheme())) {
      builder.sslWithDefaultConfig();
    }
    this.mqtt = builder.buildAsync();
    // a slow consumer must never stall the network thread
    mqtt.publishes(MqttGlobalPublishFilter.ALL, this::onPublish, worker);
    lastStatus.set(statusJson("DISCONNECTED", "starting"));
  }

  public void attach(final LlrpClient client, final VirtualLlrpReader virtualReader) {
    llrp.set(client);
    reader.set(virtualReader);
    if (virtualReader != null) {
      virtualReader.onChange(this::publishField);
    }
  }

  public void connect() {
    worker.execute(() -> {
      while (!mqtt.getState().isConnected()) {
        try {
          mqtt.connectWith()
              .cleanStart(false)
              .sessionExpiryInterval(SESSION_EXPIRY_SECONDS)
              .send()
              .get();
        } catch (final InterruptedException _) {
          Thread.currentThread().interrupt();
          return;
        } catch (final Exception exception) {
          LOG.warn("MQTT broker not reachable ({}), retry in 3 s", exception.getMessage());
          LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(3));
          if (Thread.currentThread().isInterrupted()) {
            return;
          }
        }
      }
    });
  }

  public boolean isConnected() {
    return mqtt.getState().isConnected();
  }

  // ---- LLRP -> MQTT ----

  @Override
  public void onReads(final List<TagRead> reads) {
    final var msg = new LinkedHashMap<String, Object>();
    msg.put(FIELD_READER_ID, readerId);
    msg.put(FIELD_TIMESTAMP, Instant.now().toString());
    msg.put("count", reads.size());
    msg.put("reads", reads.stream().map(MqttGateway::toJson).toList());
    publish(base + "/reads", write(msg), 0, false);
  }

  @Override
  public void onState(final String state, final String detail) {
    if ("CONNECTED".equals(state)) {
      final VirtualLlrpReader virtualReader = reader.get();
      if (virtualReader != null) {
        publishConfig(virtualReader);
      }
    }
    lastStatus.set(statusJson(state, detail));
    publish(base + STATUS_SUFFIX, lastStatus.get(), 1, true);
  }

  @Override
  public void close() {
    // flush the OFFLINE status before disconnecting; the broker may be gone, so never hang here
    publish(base + STATUS_SUFFIX, statusJson("OFFLINE", "bridge stopped"), 1, true)
        .orTimeout(2, TimeUnit.SECONDS)
        .exceptionally(_ -> null)
        .join();
    if (mqtt.getState().isConnected()) {
      mqtt.disconnect().exceptionally(_ -> null).join();
    }
    worker.shutdownNow();
  }

  public CompletableFuture<Mqtt5PublishResult> publish(final String topic, final String payload,
                                                       final int qos, final boolean retained) {
    return publish(topic, payload, qos, retained, null);
  }

  private CompletableFuture<Mqtt5PublishResult> publish(final String topic, final String payload,
                                                        final int qos, final boolean retained,
                                                        final byte[] correlationData) {
    final MqttQos mqttQos = MqttQos.fromCode(qos);
    if (mqttQos == null) {
      throw new IllegalArgumentException("Unsupported MQTT QoS " + qos);
    }
    if (!mqtt.getState().isConnected()) {
      return CompletableFuture.completedFuture(null);
    }
    final var builder = mqtt.publishWith()
        .topic(topic)
        .payload(payload.getBytes(StandardCharsets.UTF_8))
        .qos(mqttQos)
        .retain(retained)
        .contentType("application/json")
        .payloadFormatIndicator(Mqtt5PayloadFormatIndicator.UTF_8)
        .userProperties(props);
    final var sent = correlationData == null ? builder.send() : builder.correlationData(correlationData).send();
    return sent
        .whenComplete((_, error) -> {
          if (error != null) {
            LOG.warn("Publish to {} failed: {}", topic, error.getMessage());
          }
        });
  }

  private static Map<String, Object> toJson(final TagRead read) {
    final var fields = new LinkedHashMap<String, Object>();
    fields.put("epc", read.epcHex());
    try {
      fields.put("uri", Sgtin96.fromHex(read.epcHex()).tagUri());
    } catch (final IllegalArgumentException _) {
      fields.put("uri", null); // not an SGTIN-96 (for example an Inditex proprietary EPC)
    }
    fields.put("antenna", read.antennaId());
    fields.put("rssi", read.peakRssi());
    fields.put("seenCount", read.seenCount());
    fields.put("firstSeenMicros", read.firstSeenUtcMicros());
    return fields;
  }

  // ---- MQTT -> LLRP / simulator ----

  private void handleCommand(final String payload, final String responseTopic, final byte[] correlation) {
    String requestId = null;
    try {
      final JsonNode cmd = json.readTree(payload);
      requestId = cmd.path("requestId").asString(null);
      final String action = cmd.path("action").asString("");
      final LlrpClient client = llrp.get();
      if (client == null) {
        throw new IllegalStateException("LLRP client not ready");
      }
      applyCommand(client, action);
      reply(requestId, true, action + " done", responseTopic, correlation);
    } catch (final Exception exception) {
      reply(requestId, false, exception.getMessage(), responseTopic, correlation);
    }
  }

  private static void applyCommand(final LlrpClient client, final String action) throws IOException {
    switch (action) {
      case "start" -> client.startInventory();
      case "stop" -> client.stopInventory();
      case "enable" -> client.enableRoSpec();
      case "disable" -> client.disableRoSpec();
      default -> throw new IllegalArgumentException("Unknown action '" + action + "'");
    }
  }

  private void handleSimulation(final String payload, final String responseTopic, final byte[] correlation) {
    final VirtualLlrpReader virtualReader = reader.get();
    if (virtualReader == null) {
      LOG.warn("Simulation command ignored: the virtual reader is disabled");
      return;
    }
    try {
      final JsonNode cmd = json.readTree(payload);
      final String action = cmd.path("action").asString("");
      applySimulationAction(virtualReader, action, cmd);
      if (!changesSimulationField(action)) {
        publishConfig(virtualReader);
      }
      if (responseTopic != null) {
        publish(responseTopic, write(Map.of("ok", true, "tagsInField", virtualReader.fieldSize())), 1, false, correlation);
      }
    } catch (final IOException | RuntimeException exception) {
      LOG.warn("Invalid simulation message: {}", exception.getMessage());
      if (responseTopic != null) {
        publish(responseTopic, write(Map.of("ok", false, FIELD_DETAIL, String.valueOf(exception.getMessage()))), 1, false,
            correlation);
      }
    }
  }

  private void applySimulationAction(final VirtualLlrpReader virtualReader, final String action, final JsonNode cmd)
      throws IOException {
    final int count = Math.clamp(cmd.path("count").asInt(1), 0, MAX_SIMULATION_TAGS); // bound untrusted input
    final List<String> epcs = simulationEpcs(cmd);
    switch (action) {
      case "addTags" -> {
        if (epcs.isEmpty()) {
          virtualReader.addRandomTags(count);
        } else {
          virtualReader.addTags(epcs);
        }
      }
      case "removeTags" -> {
        if (epcs.isEmpty()) {
          virtualReader.removeRandomTags(count);
        } else {
          virtualReader.removeTags(epcs);
        }
      }
      case "clear" -> virtualReader.clearField();
      case "script" -> virtualReader.applyScenario(cmd.path("name").asString(""));
      case "power" -> applyPower(virtualReader, cmd.path("antenna").asInt(0),
          cmd.path("dbm").asInt(DEFAULT_SIMULATION_POWER_DBM));
      case "filter" -> applyFilter(virtualReader, cmd.path("epcPrefix").asString(""));
      default -> throw new IllegalArgumentException("Unknown simulation action '" + action + "'");
    }
  }

  private static List<String> simulationEpcs(final JsonNode cmd) {
    final List<String> epcs = new ArrayList<>();
    cmd.path("epcs").forEach(epcNode -> epcs.add(epcNode.asString()));
    return epcs;
  }

  private static boolean changesSimulationField(final String action) {
    return "addTags".equals(action) || "removeTags".equals(action) || "clear".equals(action);
  }

  private void applyPower(final VirtualLlrpReader virtualReader, final int antenna, final int dbm) throws IOException {
    final LlrpClient client = llrp.get();
    if (client != null) {
      client.setPower(antenna, dbm);
    } else {
      virtualReader.setPower(antenna, dbm);
    }
  }

  private void applyFilter(final VirtualLlrpReader virtualReader, final String prefix) throws IOException {
    final LlrpClient client = llrp.get();
    if (client != null) {
      client.setFilter(prefix);
    } else {
      virtualReader.filter(prefix);
    }
  }

  private void reply(final String requestId, final boolean ok, final String detail, final String responseTopic, final byte[] correlation) {
    final var message = new LinkedHashMap<String, Object>();
    message.put("requestId", requestId);
    message.put("ok", ok);
    message.put(FIELD_DETAIL, detail);
    final String payload = write(message);
    if (responseTopic != null) {
      publish(responseTopic, payload, 1, false, correlation); // MQTT 5 request/response
    } else {
      publish(base + "/cmd/reply", payload, 1, false); // 3.1.1 clients: one fixed reply topic
    }
  }

  private void publishField(final int tagsInField) {
    publish(base + "/field", write(Map.of("tagsInField", tagsInField,
        FIELD_TIMESTAMP, Instant.now().toString())), 1, true);
  }

  /** Retained reader configuration, so the panel can show the knobs it is moving. */
  private void publishConfig(final VirtualLlrpReader virtualReader) {
    final var config = new LinkedHashMap<>(virtualReader.config());
    config.put(FIELD_READER_ID, readerId);
    config.put(FIELD_TIMESTAMP, Instant.now().toString());
    publish(base + "/config", write(config), 1, true);
  }

  private String statusJson(final String state, final String detail) {
    return write(Map.of(FIELD_READER_ID, readerId, "state", state, FIELD_DETAIL, String.valueOf(detail),
        FIELD_TIMESTAMP, Instant.now().toString()));
  }

  private String write(final Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (final Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  private void onConnected() {
    LOG.info("MQTT connected to {}", mqtt.getConfig().getServerAddress());
    mqtt.subscribeWith()
        .topicFilter(root + "/#")
        .qos(MqttQos.AT_LEAST_ONCE)
        .noLocal(true) // our own reads/status must not come back to us
        .send()
        .whenComplete((_, error) -> {
          if (error != null) {
            LOG.error("Subscribe failed", error);
          }
        });
    publish(base + STATUS_SUFFIX, lastStatus.get(), 1, true); // replaces the retained LWT value
    final VirtualLlrpReader virtualReader = reader.get(); // the retained field must not lie after a restart
    if (virtualReader != null) {
      publishField(virtualReader.fieldSize());
      publishConfig(virtualReader);
    }
  }

  private void onPublish(final Mqtt5Publish message) {
    final String topic = message.getTopic().toString();
    final String payload = new String(message.getPayloadAsBytes(), StandardCharsets.UTF_8);
    final String responseTopic = message.getResponseTopic().map(MqttTopic::toString).orElse(null);
    final byte[] correlation = message.getCorrelationData()
        .map(bb -> {
          final ByteBuffer dup = bb.duplicate();
          final byte[] bytes = new byte[dup.remaining()];
          dup.get(bytes);
          return bytes;
        })
        .orElse(null);
    if (topic.equals(base + "/cmd")) {
      handleCommand(payload, responseTopic, correlation);
    } else if (topic.equals(base + "/sim")) {
      handleSimulation(payload, responseTopic, correlation);
    }
  }

  /** Trust store with just our lab CA, so the TLS profile works without touching the JDK. */
  private static TrustManagerFactory trustManager(final String caCert) {
    try (InputStream in = Files.newInputStream(Path.of(caCert))) {
      final var factory = CertificateFactory.getInstance("X.509");
      final var store = KeyStore.getInstance(KeyStore.getDefaultType());
      store.load(null, null);
      int index = 0;
      for (final var cert : factory.generateCertificates(in)) {
        store.setCertificateEntry("lab-ca-" + index++, cert);
      }
      final var tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      tmf.init(store);
      return tmf;
    } catch (final Exception exception) {
      throw new IllegalStateException("Cannot read CA certificate " + caCert, exception);
    }
  }
}
