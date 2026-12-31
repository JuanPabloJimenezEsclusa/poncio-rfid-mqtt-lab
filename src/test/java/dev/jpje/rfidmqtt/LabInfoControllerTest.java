package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LabInfoControllerTest {

  private static final String BROKER_URL = "tcp://localhost:1883";
  private static final String TOPIC_ROOT = "rfid-demo";
  private static final String DEFAULT_TOPIC_ROOT = "rfid";
  private static final String DEFAULT_LEARNING_URL = "/learn/index.html";
  private static final String REPOSITORY_NAME = "poncio-rfid-mqtt-lab";
  private static final String CLOUD_BROKER_URL = "tcp://broker:1883";
  private static final String CLOUD_WS_URL = "wss://broker/mqtt";
  private static final String CLOUD_LEARNING_URL = "/estudio";
  private static final String CLOUD_REPOSITORY_URL = "https://example.test/repo";
  private static final LabProperties.Mqtt MQTT =
    new LabProperties.Mqtt(BROKER_URL, TOPIC_ROOT, null, null, null, null, null);

  @Test
  void exposesDefaultsWhenUiPropertiesAreMissing() {
    final var controller = new LabInfoController(
      new LabProperties(MQTT, List.of(), Map.of()), new LabUiProperties(null, null, null));
    final Map<String, Object> config = controller.config();

    assertThat(config).as("default UI config")
      .containsEntry("topicRoot", TOPIC_ROOT)
      .containsEntry("wsUrl", "")
      .containsEntry("learningUrl", DEFAULT_LEARNING_URL);
    assertThat((String) config.get("repositoryUrl")).as("default repository URL")
      .contains(REPOSITORY_NAME);
  }

  @Test
  void exposesCloudOverridesAndFallsBackForBlankRoot() {
    final var props = new LabProperties(
      new LabProperties.Mqtt(CLOUD_BROKER_URL, "  ", null, null, null, null, null),
      List.of(), Map.of());
    final var ui = new LabUiProperties(CLOUD_WS_URL, CLOUD_LEARNING_URL, CLOUD_REPOSITORY_URL);
    final Map<String, Object> config = new LabInfoController(props, ui).config();

    assertThat(config).as("cloud UI overrides")
      .containsEntry("topicRoot", DEFAULT_TOPIC_ROOT)
      .containsEntry("wsUrl", CLOUD_WS_URL)
      .containsEntry("learningUrl", CLOUD_LEARNING_URL)
      .containsEntry("repositoryUrl", CLOUD_REPOSITORY_URL);
  }
}
