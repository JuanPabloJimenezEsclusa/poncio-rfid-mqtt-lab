package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import dev.jpje.rfidmqtt.bridge.MqttGateway;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

class MqttGatewayTest {

  private static final LabProperties.Mqtt MQTT =
      new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, null);

  @Test
  void disconnectedGatewayDropsPublishesAndStillSerializesMessages() {
    final var gateway = new MqttGateway(MQTT, "reader-x");
    gateway.attach(null, null);

    assertThat(gateway.isConnected()).isFalse();
    assertThat(gateway.publish("rfid/test/topic", "{}", 0, false).isDone()).isTrue();
    assertThatThrownBy(() -> gateway.publish("rfid/test/topic", "{}", 3, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("QoS");
    gateway.onReads(List.of(
        new TagRead("3074257BF7194E4000001A85", 1, -50, 1_700_000_000_000_000L, 2),
        new TagRead("E2801160600002054CC7A1B1", 2, -60, 1_700_000_000_000_000L, 1)));
    gateway.onState("CONNECTED", "detail");
    gateway.close();
  }

  @Test
  void constructorAcceptsAuthAndTlsAndReportsUnreadableCaCert() {
    new MqttGateway(new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", "user", null, null), "r1").close();
    new MqttGateway(new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", "user", "pass", null), "r2").close();
    new MqttGateway(new LabProperties.Mqtt("ssl://127.0.0.1:8883", "rfid", null, null, null), "r3").close();

    final var invalidCaConfig =
        new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, "/does/not/exist.pem");
    assertThatThrownBy(() -> new MqttGateway(invalidCaConfig, "r4"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Cannot read CA certificate");
  }
}
