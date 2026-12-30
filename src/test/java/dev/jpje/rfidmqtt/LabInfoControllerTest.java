package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LabInfoControllerTest {

  private static final LabProperties.Mqtt MQTT =
      new LabProperties.Mqtt("tcp://localhost:1883", "rfid-demo", null, null, null);

  @Test
  void exposesDefaultsWhenUiPropertiesAreMissing() {
    final var controller = new LabInfoController(
        new LabProperties(MQTT, List.of(), Map.of()), new LabUiProperties(null, null, null));
    final Map<String, Object> config = controller.config();

    assertThat(config).containsEntry("topicRoot", "rfid-demo")
        .containsEntry("wsUrl", "")
        .containsEntry("learningUrl", "/learn/index.html");
    assertThat((String) config.get("repositoryUrl")).contains("poncio-rfid-mqtt-lab");
  }

  @Test
  void exposesCloudOverridesAndFallsBackForBlankRoot() {
    final var props = new LabProperties(
        new LabProperties.Mqtt("tcp://broker:1883", "  ", null, null, null),
        List.of(), Map.of());
    final var ui = new LabUiProperties("wss://broker/mqtt", "/estudio", "https://example.test/repo");
    final Map<String, Object> config = new LabInfoController(props, ui).config();

    assertThat(config).containsEntry("topicRoot", "rfid")
        .containsEntry("wsUrl", "wss://broker/mqtt")
        .containsEntry("learningUrl", "/estudio")
        .containsEntry("repositoryUrl", "https://example.test/repo");
  }
}
