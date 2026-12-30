package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import dev.jpje.rfidmqtt.bridge.LlrpClient;
import dev.jpje.rfidmqtt.bridge.MqttGateway;
import dev.jpje.rfidmqtt.llrp.TagRead;
import dev.jpje.rfidmqtt.reader.VirtualLlrpReader;
import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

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

  private static String brokerUrl() {
    return "tcp://" + BROKER.getHost() + ":" + BROKER.getMappedPort(1883);
  }

  @Test
  void statusIsRetainedAndCarriesUserProperties() throws Exception {
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-01", null);
    final var probe = probe();
    try {
      final Mqtt5Publish publish = nextMessage(probe, "rfid/reader-01/status").get(10, TimeUnit.SECONDS);

      assertThat(text(publish)).contains("\"readerId\":\"reader-01\"").contains("\"state\"");
      assertThat(publish.getContentType()).hasValueSatisfying(contentType -> assertThat(contentType).hasToString("application/json"));
      assertThat(publish.getUserProperties().asList())
          .extracting(property -> property.getName() + "=" + property.getValue())
          .contains("readerId=reader-01", "schema=2");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void commandIsAnsweredOnItsResponseTopic() throws Exception {
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-01", null);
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
          .get(5, TimeUnit.SECONDS);

      final Mqtt5Publish answer = reply.get(10, TimeUnit.SECONDS);
      assertThat(text(answer)).contains("\"requestId\":\"it-1\"").contains("\"ok\":false");
      assertThat(bytes(answer.getCorrelationData().orElseThrow())).isEqualTo("it-1");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationChangesTheFieldAndPublishesIt() throws Exception {
    final var reader = new VirtualLlrpReader(0, 2, 500, 0);
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-03", reader);
    final var probe = probe();
    try {
      final var field = nextMessage(probe, "rfid/reader-03/field", message -> text(message).contains("\"tagsInField\":3"));

      probe.publishWith()
          .topic("rfid/reader-03/sim")
          .payload("{\"action\":\"addTags\",\"count\":3}".getBytes(StandardCharsets.UTF_8))
          .qos(MqttQos.AT_LEAST_ONCE)
          .send()
          .get(5, TimeUnit.SECONDS);

      assertThat(text(field.get(10, TimeUnit.SECONDS))).contains("\"tagsInField\":3");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void readsAndStatePublishJsonWithUriFallback() throws Exception {
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-04", null);
    final var probe = probe();
    try {
      final var reads = nextMessage(probe, "rfid/reader-04/reads");
      final var status = nextMessage(probe, "rfid/reader-04/status",
          message -> text(message).contains("\"state\":\"CONNECTED\""));

      gateway.onReads(List.of(
          new TagRead("3074257BF7194E4000001A85", 1, -50, 1_700_000_000_000_000L, 2),
          new TagRead("E2801160600002054CC7A1B1", 2, -60, 1_700_000_000_000_000L, 1)));
      gateway.onState("CONNECTED", "ready");

      final String payload = text(reads.get(10, TimeUnit.SECONDS));
      assertThat(payload).contains("\"readerId\":\"reader-04\"")
          .contains("\"count\":2")
          .contains("\"uri\":\"urn:epc:tag:sgtin-96:3.0614141.812345.6789\"")
          .contains("\"uri\":null");
      assertThat(text(status.get(10, TimeUnit.SECONDS))).contains("\"readerId\":\"reader-04\"");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationActionsAreAnsweredAndConfigIsPublished() throws Exception {
    final var reader = new VirtualLlrpReader(0, 2, 500, 0);
    final var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-05", reader);
    final var probe = probe();
    try {
      assertThat(sim(probe,
        "{\"action\":\"addTags\",\"epcs\":[\"sgtin:1.8400000.008595.12\","
              + "\"urn:epc:tag:sgtin-96:3.0614141.812345.6789\","
              + "\"epc:E2801160600002054CC7A1B1\",\"3036AABBCCDDEEFF00112233\"]}"))
          .contains("\"ok\":true").contains("\"tagsInField\":4");
      assertThat(sim(probe,
        "{\"action\":\"removeTags\",\"epcs\":[\"3036AABBCCDDEEFF00112233\"]}"))
          .contains("\"ok\":true").contains("\"tagsInField\":3");
      assertThat(sim(probe, "{\"action\":\"removeTags\",\"count\":1}"))
          .contains("\"ok\":true").contains("\"tagsInField\":2");
      assertThat(sim(probe, "{\"action\":\"power\",\"antenna\":1,\"dbm\":12}"))
          .contains("\"ok\":true");
      assertThat(sim(probe, "{\"action\":\"filter\",\"epcPrefix\":\"e280\"}"))
          .contains("\"ok\":true");
      assertThat(sim(probe, "{\"action\":\"clear\"}"))
          .contains("\"ok\":true").contains("\"tagsInField\":0");
      assertThat(sim(probe, "{\"action\":\"script\",\"name\":\"missing\"}"))
          .contains("\"ok\":false").contains("Unknown scenario");
      assertThat(sim(probe, "{\"action\":\"nope\"}"))
          .contains("\"ok\":false").contains("Unknown simulation action");
      assertThat(sim(probe, "{bad json"))
          .contains("\"ok\":false");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void rosSpecLifecycleCommandsReachTheLlrpReader() throws Exception {
    try (var reader = new VirtualLlrpReader(0, 1, 200, 2)) {
      reader.start();
      final var gateway = new MqttGateway(
          new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-06");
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
        final var connected = nextMessage(probe, "rfid/reader-06/status",
            message -> text(message).contains("\"state\":\"CONNECTED\""));
        client.start();
        assertThat(text(connected.get(10, TimeUnit.SECONDS))).contains("\"state\":\"CONNECTED\"");

        final var disabledStatus = nextMessage(probe, "rfid/reader-06/status",
            message -> text(message).contains("\"state\":\"ROSPEC_DISABLED\""));
        assertThat(command(probe, "disable")).contains("\"ok\":true");
        assertThat(text(disabledStatus.get(10, TimeUnit.SECONDS))).contains("disabled");

        assertThat(command(probe, "start"))
            .contains("\"ok\":false").contains("Illegal START_ROSPEC");
        assertThat(command(probe, "enable")).contains("\"ok\":true");

        final var running = nextMessage(probe, "rfid/reader-06/status",
            message -> text(message).contains("\"state\":\"INVENTORY_RUNNING\""));
        assertThat(command(probe, "start")).contains("\"ok\":true");
        assertThat(text(running.get(10, TimeUnit.SECONDS))).contains("active");

        assertThat(command(probe, "stop")).contains("\"ok\":true");
        assertThat(command(probe, "nope"))
            .contains("\"ok\":false").contains("Unknown action");
      } finally {
        probe.disconnect().get(5, TimeUnit.SECONDS);
        client.stop();
        gateway.close();
      }
    }
  }

  private static String command(final Mqtt5AsyncClient probe, final String action) throws Exception {
    final var reply = nextMessage(probe, "rfid/test/cmd-reply");
    probe.publishWith()
        .topic("rfid/" + "reader-06" + "/cmd")
        .payload(("{\"action\":\"" + action + "\",\"requestId\":\"cmd-" + action + "\"}")
            .getBytes(StandardCharsets.UTF_8))
        .qos(MqttQos.AT_LEAST_ONCE)
        .responseTopic("rfid/test/cmd-reply")
        .correlationData(("cmd-" + action).getBytes(StandardCharsets.UTF_8))
        .send()
        .get(5, TimeUnit.SECONDS);
    return text(reply.get(10, TimeUnit.SECONDS));
  }

  private static String sim(final Mqtt5AsyncClient probe, final String payload) throws Exception {
    final var reply = nextMessage(probe, "rfid/test/sim-reply");
    probe.publishWith()
        .topic("rfid/" + "reader-05" + "/sim")
        .payload(payload.getBytes(StandardCharsets.UTF_8))
        .qos(MqttQos.AT_LEAST_ONCE)
        .responseTopic("rfid/test/sim-reply")
        .send()
        .get(5, TimeUnit.SECONDS);
    return text(reply.get(10, TimeUnit.SECONDS));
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
    assertThatCode(() -> probe.connect().get(5, TimeUnit.SECONDS)).doesNotThrowAnyException();
    return probe;
  }

  private static CompletableFuture<Mqtt5Publish> nextMessage(final Mqtt5AsyncClient client, final String filter) throws Exception {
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
        .get(5, TimeUnit.SECONDS);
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
