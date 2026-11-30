package com.example.rfidmqtt.bridge;

import com.example.rfidmqtt.LabProperties;
import com.example.rfidmqtt.epc.Sgtin96;
import com.example.rfidmqtt.llrp.TagRead;
import com.example.rfidmqtt.reader.VirtualLlrpReader;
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
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Bridge between LLRP and MQTT.
 * Publishes:  {root}/{reader}/reads (QoS 0), {root}/{reader}/status (QoS 1, retained, LWT = OFFLINE),
 *             {root}/{reader}/cmd/reply (QoS 1), {root}/{reader}/field (QoS 1, retained).
 * Consumes:   {root}/{reader}/cmd  {"action":"start|stop","requestId":"..."} -> LLRP START/STOP_ROSPEC
 *             {root}/{reader}/sim  {"action":"addTags|removeTags|clear|script","epcs":[..],"count":n}
 */
public class MqttGateway implements LlrpClient.Listener, AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(MqttGateway.class);
  // QoS 1 command survive a bridge restart only if the session does; 0 = expire with the connection
  private static final long SESSION_EXPIRY_SECONDS = 300;

  private final ObjectMapper json = new ObjectMapper();
  private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();
  private final String root;
  private final String base;
  private final String readerId;
  private final Mqtt5AsyncClient mqtt;
  private final Mqtt5UserProperties props;
  private volatile LlrpClient llrp;
  private volatile VirtualLlrpReader reader;
  private volatile String lastStatus;

  public MqttGateway(LabProperties.Mqtt cfg, String readerId) {
    this.root = cfg.topicRoot();
    this.readerId = readerId;
    this.base = cfg.topicRoot() + "/" + readerId;
    this.props = Mqtt5UserProperties.of(
        Mqtt5UserProperty.of("readerId", readerId),
        Mqtt5UserProperty.of("schema", "2"));
    URI broker = URI.create(cfg.url());
    var builder = MqttClient.builder()
        .useMqttVersion5()
        .identifier("bridge-" + readerId) // stable on purpose: the persistent session depends on it
        .serverHost(broker.getHost())
        .serverPort(broker.getPort())
        .automaticReconnectWithDefaultConfig()
        .willPublish()
          .topic(base + "/status")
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
    lastStatus = statusJson("DISCONNECTED", "starting");
  }

  public void attach(LlrpClient client, VirtualLlrpReader virtualReader) {
    this.llrp = client;
    this.reader = virtualReader;
    if (virtualReader != null) {
      virtualReader.onChange(this::publishField);
    }
  }

  public void connect() {
    worker.submit(() -> {
      while (!mqtt.getState().isConnected()) {
        try {
          mqtt.connectWith()
              .cleanStart(false)
              .sessionExpiryInterval(SESSION_EXPIRY_SECONDS)
              .send()
              .get();
        } catch (Exception e) {
          LOG.warn("MQTT broker not reachable ({}), retry in 3 s", e.getMessage());
          Thread.sleep(3000);
        }
      }
      return null;
    });
  }

  public boolean isConnected() {
    return mqtt.getState().isConnected();
  }

  public CompletableFuture<Mqtt5PublishResult> publish(String topic, String payload, int qos, boolean retained) {
    return publish(topic, payload, qos, retained, null);
  }

  private CompletableFuture<Mqtt5PublishResult> publish(String topic, String payload, int qos, boolean retained,
      byte[] correlationData) {
    if (!mqtt.getState().isConnected()) {
      return CompletableFuture.completedFuture(null);
    }
    var builder = mqtt.publishWith()
        .topic(topic)
        .payload(payload.getBytes(StandardCharsets.UTF_8))
        .qos(MqttQos.fromCode(qos))
        .retain(retained)
        .contentType("application/json")
        .payloadFormatIndicator(Mqtt5PayloadFormatIndicator.UTF_8)
        .userProperties(props);
    var sent = correlationData == null ? builder.send() : builder.correlationData(correlationData).send();
    return sent
        .whenComplete((_, error) -> {
          if (error != null) {
            LOG.warn("Publish to {} failed: {}", topic, error.getMessage());
          }
        });
  }

  // ---- LLRP -> MQTT ----

  @Override
  public void onReads(List<TagRead> reads) {
    var msg = new LinkedHashMap<String, Object>();
    msg.put("readerId", readerId);
    msg.put("timestamp", Instant.now().toString());
    msg.put("count", reads.size());
    msg.put("reads", reads.stream().map(MqttGateway::toJson).toList());
    publish(base + "/reads", write(msg), 0, false);
  }

  @Override
  public void onState(String state, String detail) {
    lastStatus = statusJson(state, detail);
    publish(base + "/status", lastStatus, 1, true);
  }

  private static Map<String, Object> toJson(TagRead r) {
    var m = new LinkedHashMap<String, Object>();
    m.put("epc", r.epcHex());
    try {
      m.put("uri", Sgtin96.fromHex(r.epcHex()).tagUri());
    } catch (IllegalArgumentException e) {
      m.put("uri", null); // not an SGTIN-96 (for example an Inditex proprietary EPC)
    }
    m.put("antenna", r.antennaId());
    m.put("rssi", r.peakRssi());
    m.put("seenCount", r.seenCount());
    m.put("firstSeenMicros", r.firstSeenUtcMicros());
    return m;
  }

  // ---- MQTT -> LLRP / simulator ----

  private void handleCommand(String payload, String responseTopic, byte[] correlation) {
    String requestId = null;
    try {
      JsonNode cmd = json.readTree(payload);
      requestId = cmd.path("requestId").asString(null);
      String action = cmd.path("action").asString("");
      LlrpClient c = llrp;
      if (c == null) {
        throw new IllegalStateException("LLRP client not ready");
      }
      switch (action) {
        case "start" -> c.startInventory();
        case "stop" -> c.stopInventory();
        default -> throw new IllegalArgumentException("Unknown action '" + action + "'");
      }
      reply(requestId, true, action + " done", responseTopic, correlation);
    } catch (Exception e) {
      reply(requestId, false, e.getMessage(), responseTopic, correlation);
    }
  }

  private void handleSimulation(String payload, String responseTopic, byte[] correlation) {
    VirtualLlrpReader r = reader;
    if (r == null) {
      LOG.warn("Simulation command ignored: the virtual reader is disabled");
      return;
    }
    try {
      JsonNode cmd = json.readTree(payload);
      String action = cmd.path("action").asString("");
      int count = Math.clamp(cmd.path("count").asInt(1), 0, 500); // bound untrusted input
      List<String> epcs = new ArrayList<>();
      cmd.path("epcs").forEach(n -> epcs.add(n.asString()));
      switch (action) {
        case "addTags" -> {
          if (epcs.isEmpty()) {
            r.addRandomTags(count);
          } else {
            r.addTags(epcs);
          }
        }
        case "removeTags" -> {
          if (epcs.isEmpty()) {
            r.removeRandomTags(count);
          } else {
            r.removeTags(epcs);
          }
        }
        case "clear" -> r.clearField();
        case "script" -> r.applyScenario(cmd.path("name").asString(""));
        case "power" -> r.setPower(cmd.path("antenna").asInt(0), cmd.path("dbm").asInt(27));
        case "filter" -> r.filter(cmd.path("epcPrefix").asString(""));
        default -> throw new IllegalArgumentException("Unknown simulation action '" + action + "'");
      }
      if (!action.equals("addTags") && !action.equals("removeTags") && !action.equals("clear")) {
        publishConfig(r);
      }
      if (responseTopic != null) {
        publish(responseTopic, write(Map.of("ok", true, "tagsInField", r.fieldSize())), 1, false, correlation);
      }
    } catch (Exception e) {
      LOG.warn("Invalid simulation message: {}", e.getMessage());
      if (responseTopic != null) {
        publish(responseTopic, write(Map.of("ok", false, "detail", String.valueOf(e.getMessage()))), 1, false,
            correlation);
      }
    }
  }

  private void reply(String requestId, boolean ok, String detail, String responseTopic, byte[] correlation) {
    var m = new LinkedHashMap<String, Object>();
    m.put("requestId", requestId);
    m.put("ok", ok);
    m.put("detail", detail);
    String payload = write(m);
    if (responseTopic != null) {
      publish(responseTopic, payload, 1, false, correlation); // MQTT 5 request/response
    } else {
      publish(base + "/cmd/reply", payload, 1, false); // 3.1.1 clients: one fixed reply topic
    }
  }

  private void publishField(int tagsInField) {
    publish(base + "/field", write(Map.of("tagsInField", tagsInField,
        "timestamp", Instant.now().toString())), 1, true);
  }

  /** Retained reader configuration, so the panel can show the knobs it is moving. */
  private void publishConfig(VirtualLlrpReader r) {
    var config = new LinkedHashMap<>(r.config());
    config.put("readerId", readerId);
    config.put("timestamp", Instant.now().toString());
    publish(base + "/config", write(config), 1, true);
  }

  private String statusJson(String state, String detail) {
    return write(Map.of("readerId", readerId, "state", state, "detail", String.valueOf(detail),
        "timestamp", Instant.now().toString()));
  }

  private String write(Object o) {
    try {
      return json.writeValueAsString(o);
    } catch (Exception e) {
      throw new IllegalStateException(e);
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
    publish(base + "/status", lastStatus, 1, true); // replaces the retained LWT value
    VirtualLlrpReader r = reader; // the retained field must not lie after a restart
    if (r != null) {
      publishField(r.fieldSize());
      publishConfig(r);
    }
  }

  private void onPublish(Mqtt5Publish message) {
    String topic = message.getTopic().toString();
    String payload = new String(message.getPayloadAsBytes(), StandardCharsets.UTF_8);
    String responseTopic = message.getResponseTopic().map(MqttTopic::toString).orElse(null);
    byte[] correlation = message.getCorrelationData()
        .map(bb -> {
          ByteBuffer dup = bb.duplicate();
          byte[] bytes = new byte[dup.remaining()];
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

  @Override
  public void close() {
    // flush the OFFLINE status before disconnecting; the broker may be gone, so never hang here
    publish(base + "/status", statusJson("OFFLINE", "bridge stopped"), 1, true)
        .orTimeout(2, TimeUnit.SECONDS)
        .exceptionally(_ -> null)
        .join();
    if (mqtt.getState().isConnected()) {
      mqtt.disconnect().exceptionally(_ -> null).join();
    }
    worker.shutdownNow();
  }

  /** Trust store with just our lab CA, so the TLS profile works without touching the JDK. */
  private static TrustManagerFactory trustManager(String caCert) {
    try (InputStream in = Files.newInputStream(Path.of(caCert))) {
      var factory = CertificateFactory.getInstance("X.509");
      var store = KeyStore.getInstance(KeyStore.getDefaultType());
      store.load(null, null);
      int i = 0;
      for (var cert : factory.generateCertificates(in)) {
        store.setCertificateEntry("lab-ca-" + i++, cert);
      }
      var tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      tmf.init(store);
      return tmf;
    } catch (Exception e) {
      throw new IllegalStateException("Cannot read CA certificate " + caCert, e);
    }
  }
}
