package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import dev.jpje.rfidmqtt.bridge.MqttGateway;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

class MqttGatewayTest {

  private static final String TOPIC = "rfid/test/topic";
  private static final String VALID_EPC = "3074257BF7194E4000001A85";
  private static final String OTHER_EPC = "E2801160600002054CC7A1B1";
  private static final long FIRST_SEEN_UTC_MICROS = 1_700_000_000_000_000L;
  private static final int DEFAULT_QOS = 0;
  private static final int INVALID_QOS = 3;
  private static final LabProperties.Mqtt MQTT =
    new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, null, null, null);

  @Test
  void disconnectedGatewayDropsPublishes() {
    final var gateway = new MqttGateway(MQTT, "reader-x");
    gateway.attach(null, null);

    try {
      assertThat(gateway.isConnected()).as("gateway connected flag").isFalse();
      assertThat(gateway.publish(TOPIC, "{}", DEFAULT_QOS, false).isDone())
        .as("publish dropped while disconnected").isTrue();
    } finally {
      gateway.close();
    }
  }

  @Test
  void disconnectedGatewayRejectsInvalidQos() {
    final var gateway = new MqttGateway(MQTT, "reader-x");
    gateway.attach(null, null);

    try {
      assertThatThrownBy(() -> gateway.publish(TOPIC, "{}", INVALID_QOS, false))
        .as("publish with invalid QoS")
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("QoS");
    } finally {
      gateway.close();
    }
  }

  @Test
  void disconnectedGatewayHandlesReadsStateAndClose() {
    final var gateway = new MqttGateway(MQTT, "reader-x");
    gateway.attach(null, null);

    assertThatCode(() -> {
      gateway.onReads(List.of(
        new TagRead(VALID_EPC, 1, -50, FIRST_SEEN_UTC_MICROS, 2),
        new TagRead(OTHER_EPC, 2, -60, FIRST_SEEN_UTC_MICROS, 1)));
      gateway.onState("CONNECTED", "detail");
      gateway.close();
    }).as("disconnected callbacks and close").doesNotThrowAnyException();
  }

  @Test
  void acceptsAuthAndTlsConfigurations() {
    assertThatCode(() -> {
      new MqttGateway(new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", "user", null, null, null, null), "r1").close();
      new MqttGateway(new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", "user", "pass", null, null, null), "r2").close();
      new MqttGateway(new LabProperties.Mqtt("ssl://127.0.0.1:8883", "rfid", null, null, null, null, null), "r3").close();
    }).as("auth and TLS configurations").doesNotThrowAnyException();
  }

  @Test
  void rejectsUnreadableCaCertificate() {
    final var invalidCaConfig =
      new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, "/does/not/exist.pem", null, null);

    assertThatThrownBy(() -> new MqttGateway(invalidCaConfig, "r4"))
      .as("missing CA certificate")
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("Cannot read CA certificate");
  }
}
