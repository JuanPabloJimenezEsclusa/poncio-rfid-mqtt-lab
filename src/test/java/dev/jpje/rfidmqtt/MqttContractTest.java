package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import dev.jpje.rfidmqtt.bridge.LlrpClient;
import dev.jpje.rfidmqtt.bridge.MqttGateway;
import dev.jpje.rfidmqtt.llrp.TagRead;
import dev.jpje.rfidmqtt.reader.VirtualLlrpReader;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** The MQTT contract of the bridge, against a real broker. Skipped when Docker is not available. */
@Testcontainers(disabledWithoutDocker = true)
class MqttContractTest {

  @Container
  static final GenericContainer<?> BROKER = new GenericContainer<>(DockerImageName.parse("eclipse-mosquitto:2"))
      .withExposedPorts(1883)
      .withCopyFileToContainer(MountableFile.forHostPath("deploy/mosquitto/mosquitto.conf"), "/mosquitto/config/mosquitto.conf")
      .waitingFor(Wait.forListeningPorts(1883));

  private static final long PUBLISH_TIMEOUT_SECONDS = 5;
  private static final long REPLY_TIMEOUT_SECONDS = 10;
  private static final String TOPIC_ROOT = "rfid";
  private static final String SIM_READER_ID = "reader-05";
  private static final String LIFECYCLE_READER_ID = "reader-06";
  private static final int APPLIED_POWER_DBM = 12;
  private static final int FILTERED_TAGS_IN_FIELD = 4;
  private static final String EPC_IN_FIELD = "3036AABBCCDDEEFF00112233";

  @Test
  void statusIsRetainedAndCarriesUserProperties() throws Exception {
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), "reader-01", null);
    final var probe = probe();
    try {
      final Mqtt5Publish publish = nextMessage(probe, "rfid/reader-01/status").get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS);

      assertThat(text(publish)).as("status payload")
          .contains("\"readerId\":\"reader-01\"").contains("\"state\"");
      assertThat(publish.getContentType()).as("status content type")
          .hasValueSatisfying(contentType -> assertThat(contentType).hasToString("application/json"));
      assertThat(publish.getUserProperties().asList()).as("status user properties")
          .extracting(property -> property.getName() + "=" + property.getValue())
          .contains("readerId=reader-01", "schema=2");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void commandIsAnsweredOnItsResponseTopic() throws Exception {
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), "reader-01", null);
    final var probe = probe();
    try {
      final var reply = nextMessage(probe, "rfid/test/reply");

      probe.publishWith()
          .topic("rfid/reader-01/cmd")
          .payload("{\"action\":\"start\",\"requestId\":\"it-1\"}".getBytes(StandardCharsets.UTF_8))
          .qos(MqttQos.AT_LEAST_ONCE)
          .responseTopic("rfid/test/reply")
          .correlationData("it-1".getBytes(StandardCharsets.UTF_8))
          .send()
          .get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

      final Mqtt5Publish answer = reply.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      assertThat(text(answer)).as("command reply").contains("\"requestId\":\"it-1\"").contains("\"ok\":false");
      assertThat(bytes(answer.getCorrelationData().orElseThrow())).as("correlation id").isEqualTo("it-1");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationChangesTheFieldAndPublishesIt() throws Exception {
    final var reader = new VirtualLlrpReader(0, 2, 500, 0);
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), "reader-03", reader);
    final var probe = probe();
    try {
      final var field = nextMessage(probe, "rfid/reader-03/field", message -> text(message).contains("\"tagsInField\":3"));

      probe.publishWith()
          .topic("rfid/reader-03/sim")
          .payload("{\"action\":\"addTags\",\"count\":3}".getBytes(StandardCharsets.UTF_8))
          .qos(MqttQos.AT_LEAST_ONCE)
          .send()
          .get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);

      assertThat(text(field.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS))).as("retained field payload")
          .contains("\"tagsInField\":3");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void readsAndStatePublishJsonWithUriFallback() throws Exception {
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), "reader-04", null);
    final var probe = probe();
    try {
      final var reads = nextMessage(probe, "rfid/reader-04/reads");
      final var status = nextMessage(probe, "rfid/reader-04/status",
          message -> text(message).contains("\"state\":\"CONNECTED\""));

      gateway.onReads(List.of(
          new TagRead("3074257BF7194E4000001A85", 1, -50, 1_700_000_000_000_000L, 2),
          new TagRead("E2801160600002054CC7A1B1", 2, -60, 1_700_000_000_000_000L, 1)));
      gateway.onState("CONNECTED", "ready");

      final String payload = text(reads.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS));
      assertThat(payload).as("reads payload")
          .contains("\"readerId\":\"reader-04\"")
          .contains("\"count\":2")
          .contains("\"uri\":\"urn:epc:tag:sgtin-96:3.0614141.812345.6789\"")
          .contains("\"uri\":null");
      assertThat(text(status.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS))).as("status payload")
          .contains("\"readerId\":\"reader-04\"");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationTagActionsUpdateField() throws Exception {
    final var reader = new VirtualLlrpReader(0, 2, 500, 0);
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), SIM_READER_ID, reader);
    final var probe = probe();
    try {
      assertThat(sim(probe,
        "{\"action\":\"addTags\",\"epcs\":[\"sgtin:1.8400000.008595.12\","
              + "\"urn:epc:tag:sgtin-96:3.0614141.812345.6789\","
              + "\"epc:E2801160600002054CC7A1B1\",\"" + EPC_IN_FIELD + "\"]}"))
          .as("addTags in all formats")
          .contains("\"ok\":true")
          .contains("\"tagsInField\":" + FILTERED_TAGS_IN_FIELD);
      assertThat(sim(probe,
        "{\"action\":\"removeTags\",\"epcs\":[\"" + EPC_IN_FIELD + "\"]}"))
          .as("removeTags by EPC").contains("\"ok\":true").contains("\"tagsInField\":3");
      assertThat(sim(probe, "{\"action\":\"removeTags\",\"count\":1}"))
          .as("removeTags by count").contains("\"ok\":true").contains("\"tagsInField\":2");
      assertThat(sim(probe, "{\"action\":\"clear\"}"))
          .as("clear simulation field").contains("\"ok\":true").contains("\"tagsInField\":0");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationRejectsInvalidActions() throws Exception {
    final var reader = new VirtualLlrpReader(0, 2, 500, 0);
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), SIM_READER_ID, reader);
    final var probe = probe();
    try {
      assertThat(sim(probe, "{\"action\":\"script\",\"name\":\"missing\"}"))
          .as("unknown scenario").contains("\"ok\":false").contains("Unknown scenario");
      assertThat(sim(probe, "{\"action\":\"nope\"}"))
          .as("unknown action").contains("\"ok\":false").contains("Unknown simulation action");
      assertThat(sim(probe, "{bad json")).as("malformed JSON").contains("\"ok\":false");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationPowerAndFilterAreApplied() throws Exception {
    final var reader = new VirtualLlrpReader(0, 2, 500, 0);
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), SIM_READER_ID, reader);
    final var probe = probe();
    try {
      assertThat(sim(probe, "{\"action\":\"power\",\"antenna\":1,\"dbm\":12}"))
          .as("power action").contains("\"ok\":true");
      assertThat(sim(probe, "{\"action\":\"filter\",\"epcPrefix\":\"e280\"}"))
          .as("filter action").contains("\"ok\":true");
    } finally {
      probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void rosSpecLifecycleCommandsReachTheLlrpReader() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, 200, 2)) {
      reader.start();
      final var gateway = new MqttGateway(
          new LabProperties.Mqtt(brokerUrl(), TOPIC_ROOT, null, null, null), LIFECYCLE_READER_ID);
      final var client = new LlrpClient("localhost", reader.getPort(), new LlrpClient.Listener() {
        @Override public void onReads(final List<TagRead> reads) {
          gateway.onReads(reads);
        }

        @Override public void onState(final String state, final String detail) {
          gateway.onState(state, detail);
        }
      });
      gateway.attach(client, reader);
      gateway.connect();
      await().atMost(Duration.ofSeconds(10)).until(gateway::isConnected);
      final var probe = probe();
      try {
        final var connected = nextMessage(probe, "rfid/" + LIFECYCLE_READER_ID + "/status",
            message -> text(message).contains("\"state\":\"CONNECTED\""));
        client.start();
        assertThat(text(connected.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS))).as("connected status")
            .contains("\"state\":\"CONNECTED\"");

        assertRosSpecConfiguration(probe, reader);

        final var disabledStatus = nextMessage(probe, "rfid/" + LIFECYCLE_READER_ID + "/status",
            message -> text(message).contains("\"state\":\"ROSPEC_DISABLED\""));
        assertThat(command(probe, "disable")).as("disable command").contains("\"ok\":true");
        assertThat(text(disabledStatus.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS))).as("disabled status")
            .contains("disabled");

        assertThat(command(probe, "start")).as("start while disabled")
            .contains("\"ok\":false").contains("Illegal START_ROSPEC");
        assertThat(command(probe, "enable")).as("enable command").contains("\"ok\":true");

        final var running = nextMessage(probe, "rfid/" + LIFECYCLE_READER_ID + "/status",
            message -> text(message).contains("\"state\":\"INVENTORY_RUNNING\""));
        assertThat(command(probe, "start")).as("start command").contains("\"ok\":true");
        assertThat(text(running.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS))).as("running status")
            .contains("active");

        assertThat(command(probe, "stop")).as("stop command").contains("\"ok\":true");
        assertThat(command(probe, "nope")).as("unknown command")
            .contains("\"ok\":false").contains("Unknown action");
      } finally {
        probe.disconnect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        client.stop();
        gateway.close();
      }
    }
  }

  private static String brokerUrl() {
    return "tcp://" + BROKER.getHost() + ":" + BROKER.getMappedPort(1883);
  }

  private static void assertRosSpecConfiguration(final Mqtt5AsyncClient probe, final VirtualLlrpReader reader)
      throws Exception {
    assertThat(sim(probe, LIFECYCLE_READER_ID,
        "{\"action\":\"power\",\"antenna\":1,\"dbm\":" + APPLIED_POWER_DBM + "}"))
        .as("power command").contains("\"ok\":true");
    assertThat(reader.power(1)).as("power applied to reader").isEqualTo(APPLIED_POWER_DBM);
    assertThat(sim(probe, LIFECYCLE_READER_ID, "{\"action\":\"filter\",\"epcPrefix\":\"e280\"}"))
        .as("filter command").contains("\"ok\":true");
    assertThat(reader.config()).as("filter applied to reader").containsEntry("filter", "E280");
    assertThat(sim(probe, LIFECYCLE_READER_ID, "{\"action\":\"filter\",\"epcPrefix\":\"nope\"}"))
        .as("invalid filter command").contains("\"ok\":false");
  }

  private static String command(final Mqtt5AsyncClient probe, final String action) throws Exception {
    final var reply = nextMessage(probe, "rfid/test/cmd-reply");
    probe.publishWith()
        .topic(TOPIC_ROOT + "/" + LIFECYCLE_READER_ID + "/cmd")
        .payload(("{\"action\":\"" + action + "\",\"requestId\":\"cmd-" + action + "\"}")
            .getBytes(StandardCharsets.UTF_8))
        .qos(MqttQos.AT_LEAST_ONCE)
        .responseTopic("rfid/test/cmd-reply")
        .correlationData(("cmd-" + action).getBytes(StandardCharsets.UTF_8))
        .send()
        .get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    return text(reply.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS));
  }

  private static String sim(final Mqtt5AsyncClient probe, final String payload) throws Exception {
    return sim(probe, SIM_READER_ID, payload);
  }

  private static String sim(final Mqtt5AsyncClient probe, final String readerId, final String payload) throws Exception {
    final var reply = nextMessage(probe, "rfid/test/sim-reply");
    probe.publishWith()
        .topic(TOPIC_ROOT + "/" + readerId + "/sim")
        .payload(payload.getBytes(StandardCharsets.UTF_8))
        .qos(MqttQos.AT_LEAST_ONCE)
        .responseTopic("rfid/test/sim-reply")
        .send()
        .get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    return text(reply.get(REPLY_TIMEOUT_SECONDS, TimeUnit.SECONDS));
  }

  private static MqttGateway gateway(final LabProperties.Mqtt cfg, final String readerId, final VirtualLlrpReader reader) {
    final var gateway = new MqttGateway(cfg, readerId);
    gateway.attach(null, reader);
    gateway.connect();
    await().atMost(Duration.ofSeconds(10)).until(gateway::isConnected);
    return gateway;
  }

  private static Mqtt5AsyncClient probe() {
    final var probe = MqttClient.builder()
        .useMqttVersion5()
        .identifier("probe-" + System.nanoTime())
        .serverHost(BROKER.getHost())
        .serverPort(BROKER.getMappedPort(1883))
        .buildAsync();
    assertThatCode(() -> probe.connect().get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS)).doesNotThrowAnyException();
    return probe;
  }

  private static CompletableFuture<Mqtt5Publish> nextMessage(final Mqtt5AsyncClient client, final String filter)
      throws Exception {
    return nextMessage(client, filter, _ -> true);
  }

  private static CompletableFuture<Mqtt5Publish> nextMessage(final Mqtt5AsyncClient client, final String filter,
      final Predicate<Mqtt5Publish> match) throws Exception {
    final var next = new CompletableFuture<Mqtt5Publish>();
    client.subscribeWith()
        .topicFilter(filter)
        .qos(MqttQos.AT_LEAST_ONCE)
        .callback(publish -> {
          if (match.test(publish)) {
            next.complete(publish);
          }
        })
        .send()
        .get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    return next;
  }

  private static String text(final Mqtt5Publish publish) {
    return new String(publish.getPayloadAsBytes(), StandardCharsets.UTF_8);
  }

  private static String bytes(final ByteBuffer data) {
    final ByteBuffer dup = data.duplicate();
    final byte[] out = new byte[dup.remaining()];
    dup.get(out);
    return new String(out, StandardCharsets.UTF_8);
  }
}
