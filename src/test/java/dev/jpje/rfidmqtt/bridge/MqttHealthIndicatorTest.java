package dev.jpje.rfidmqtt.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import dev.jpje.rfidmqtt.LabProperties;
import dev.jpje.rfidmqtt.LabRuntime;
import org.junit.jupiter.api.Test;

class MqttHealthIndicatorTest {

  @Test
  void reportsUnreachableBroker() {
    final var props = new LabProperties(
      new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, null, null, null), List.of(), Map.of());
    final var indicator = new MqttHealthIndicator(new LabRuntime(props), props);

    final var health = indicator.brokerHealth();

    assertThat(health.reachable()).isFalse();
    assertThat(health.url()).isEqualTo("tcp://127.0.0.1:1");
    assertThat(indicator.status()).isEmpty();
  }

  @Test
  void reportsInvalidBrokerUrl() {
    final var props = new LabProperties(
      new LabProperties.Mqtt("not a url", "rfid", null, null, null, null, null), List.of(), Map.of());
    final var indicator = new MqttHealthIndicator(new LabRuntime(props), props);

    assertThat(indicator.brokerHealth().reachable()).isFalse();
  }

  @Test
  void healthIsDownWhenBrokerIsUnreachable() {
    final var props = new LabProperties(
      new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, null, null, null), List.of(), Map.of());
    final var indicator = new MqttHealthIndicator(new LabRuntime(props), props);

    final var health = indicator.health();

    assertThat(health.getStatus().getCode()).isEqualTo("DOWN");
    assertThat(health.getDetails()).containsKeys("broker", "readers");
  }
}
