package com.example.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.example.rfidmqtt.bridge.MqttGateway;
import com.example.rfidmqtt.reader.VirtualLlrpReader;
import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
      .withCopyFileToContainer(MountableFile.forHostPath("mosquitto/mosquitto.conf"),
          "/mosquitto/config/mosquitto.conf")
      .waitingFor(Wait.forListeningPorts(1883));

  private static String brokerUrl() {
    return "tcp://" + BROKER.getHost() + ":" + BROKER.getMappedPort(1883);
  }

  @Test
  void statusIsRetainedAndCarriesUserProperties() throws Exception {
    var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-01", null);
    var probe = probe();
    try {
      Mqtt5Publish publish = nextMessage(probe, "rfid/reader-01/status").get(10, TimeUnit.SECONDS);

      assertThat(text(publish)).contains("\"readerId\":\"reader-01\"").contains("\"state\"");
      assertThat(publish.getContentType()).hasValueSatisfying(t -> assertThat(t.toString())
          .isEqualTo("application/json"));
      assertThat(publish.getUserProperties().asList())
          .extracting(p -> p.getName() + "=" + p.getValue())
          .contains("readerId=reader-01", "schema=2");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void commandIsAnsweredOnItsResponseTopic() throws Exception {
    var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-01", null);
    var probe = probe();
    try {
      var reply = nextMessage(probe, "rfid/test/reply");
      Thread.sleep(300); // let the subscription settle

      probe.publishWith()
          .topic("rfid/reader-01/cmd")
          .payload("{\"action\":\"start\",\"requestId\":\"it-1\"}".getBytes(StandardCharsets.UTF_8))
          .qos(MqttQos.AT_LEAST_ONCE)
          .responseTopic("rfid/test/reply")
          .correlationData("it-1".getBytes(StandardCharsets.UTF_8))
          .send()
          .get(5, TimeUnit.SECONDS);

      Mqtt5Publish answer = reply.get(10, TimeUnit.SECONDS);
      assertThat(text(answer)).contains("\"requestId\":\"it-1\"").contains("\"ok\":false");
      assertThat(bytes(answer.getCorrelationData().orElseThrow())).isEqualTo("it-1");
    } finally {
      probe.disconnect().get(5, TimeUnit.SECONDS);
      gateway.close();
    }
  }

  @Test
  void simulationChangesTheFieldAndPublishesIt() throws Exception {
    var reader = new VirtualLlrpReader(0, 2, 500, 0);
    var gateway = gateway(new LabProperties.Mqtt(brokerUrl(), "rfid", null, null, null), "reader-03", reader);
    var probe = probe();
    try {
      var field = nextMessage(probe, "rfid/reader-03/field", p -> text(p).contains("\"tagsInField\":3"));
      Thread.sleep(300);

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

  private static MqttGateway gateway(LabProperties.Mqtt cfg, String readerId, VirtualLlrpReader reader) {
    var gateway = new MqttGateway(cfg, readerId);
    gateway.attach(null, reader);
    gateway.connect();
    long deadline = System.currentTimeMillis() + 10_000;
    while (!gateway.isConnected()) {
      if (System.currentTimeMillis() > deadline) {
        throw new AssertionError("bridge did not connect");
      }
      sleep();
    }
    return gateway;
  }

  private static Mqtt5AsyncClient probe() {
    var probe = MqttClient.builder()
        .useMqttVersion5()
        .identifier("probe-" + System.nanoTime())
        .serverHost(BROKER.getHost())
        .serverPort(BROKER.getMappedPort(1883))
        .buildAsync();
    assertThatCode(() -> probe.connect().get(5, TimeUnit.SECONDS)).doesNotThrowAnyException();
    return probe;
  }

  private static CompletableFuture<Mqtt5Publish> nextMessage(Mqtt5AsyncClient client, String filter) {
    return nextMessage(client, filter, p -> true);
  }

  private static CompletableFuture<Mqtt5Publish> nextMessage(Mqtt5AsyncClient client, String filter,
      java.util.function.Predicate<Mqtt5Publish> match) {
    var next = new CompletableFuture<Mqtt5Publish>();
    client.subscribeWith()
        .topicFilter(filter)
        .qos(MqttQos.AT_LEAST_ONCE)
        .callback(p -> {
          if (match.test(p)) {
            next.complete(p);
          }
        })
        .send();
    return next;
  }

  private static String text(Mqtt5Publish publish) {
    return new String(publish.getPayloadAsBytes(), StandardCharsets.UTF_8);
  }

  private static String bytes(ByteBuffer data) {
    ByteBuffer dup = data.duplicate();
    byte[] out = new byte[dup.remaining()];
    dup.get(out);
    return new String(out, StandardCharsets.UTF_8);
  }

  private static void sleep() {
    try {
      Thread.sleep(50);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}