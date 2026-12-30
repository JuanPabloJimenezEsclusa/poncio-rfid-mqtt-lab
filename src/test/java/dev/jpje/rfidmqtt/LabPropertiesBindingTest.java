package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class LabPropertiesBindingTest {

  private static final String MQTT_URL = "tcp://broker.emqx.io:1883";
  private static final String TOPIC_ROOT = "rfid-demo";
  private static final String WS_URL = "wss://broker.emqx.io:8084/mqtt";
  private static final String LEARNING_URL = "/learn/index.html";
  private static final String REPOSITORY_URL = "https://example.test/repo";

  @Test
  void bindsCloudUiAndMqttEnvironmentStyleProperties() {
    final var env = new MockEnvironment()
        .withProperty("lab.mqtt.url", MQTT_URL)
        .withProperty("lab.mqtt.topic-root", TOPIC_ROOT)
        .withProperty("lab.ui.ws-url", WS_URL)
        .withProperty("lab.ui.learning-url", LEARNING_URL)
        .withProperty("lab.ui.repository-url", REPOSITORY_URL);

    final var binder = Binder.get(env);
    final var props = binder.bind("lab", Bindable.of(LabProperties.class)).get();
    final var ui = binder.bind("lab.ui", Bindable.of(LabUiProperties.class)).get();
    assertThat(props.mqtt().url()).as("bound MQTT URL").isEqualTo(MQTT_URL);
    assertThat(props.mqtt().topicRoot()).as("bound topic root").isEqualTo(TOPIC_ROOT);
    assertThat(ui.wsUrl()).as("bound websocket URL").isEqualTo(WS_URL);
    assertThat(ui.learningUrl()).as("bound learning URL").isEqualTo(LEARNING_URL);
    assertThat(ui.repositoryUrl()).as("bound repository URL").isEqualTo(REPOSITORY_URL);
  }

  @Test
  void bindsReadersAndScenariosLikeApplicationYaml() {
    final var env = new MockEnvironment()
        .withProperty("lab.mqtt.url", "tcp://localhost:1883")
        .withProperty("lab.mqtt.topic-root", "rfid")
        .withProperty("lab.readers[0].id", "reader-01")
        .withProperty("lab.readers[0].port", "5084")
        .withProperty("lab.readers[0].antennas", "2")
        .withProperty("lab.readers[0].virtual", "false")
        .withProperty("lab.readers[0].report-period-ms", "250")
        .withProperty("lab.readers[0].initial-tags", "5")
        .withProperty("lab.readers[0].enabled", "true")
        .withProperty("lab.scenarios.demo.seed", "7")
        .withProperty("lab.scenarios.demo.timeline[0].atMs", "1000")
        .withProperty("lab.scenarios.demo.timeline[0].addCount", "3");

    final var props = Binder.get(env).bind("lab", Bindable.of(LabProperties.class)).get();
    assertThat(props.readers()).as("bound readers").hasSize(1);
    final var reader = props.readers().getFirst();
    assertThat(reader.id()).as("reader id").isEqualTo("reader-01");
    assertThat(reader.host()).as("default reader host").isEqualTo("localhost");
    assertThat(reader.antennas()).as("reader antennas").isEqualTo(2);
    assertThat(reader.reportPeriodMs()).as("report period").isEqualTo(250);
    assertThat(reader.isVirtual()).as("virtual flag").isFalse();
    assertThat(reader.isEnabled()).as("enabled flag").isTrue();
    assertThat(props.scenarios()).as("bound scenarios").containsKey("demo");
    assertThat(props.scenarios().get("demo").seed()).as("scenario seed").isEqualTo(7L);
    assertThat(props.scenarios().get("demo").timeline()).as("scenario timeline").hasSize(1);
  }
}
