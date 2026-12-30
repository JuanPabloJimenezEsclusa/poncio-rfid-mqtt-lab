package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

class LabPropertiesBindingTest {

  @Test
  void bindsCloudUiAndMqttEnvironmentStyleProperties() {
    final var env = new MockEnvironment()
        .withProperty("lab.mqtt.url", "tcp://broker.emqx.io:1883")
        .withProperty("lab.mqtt.topic-root", "rfid-demo")
        .withProperty("lab.ui.ws-url", "wss://broker.emqx.io:8084/mqtt")
        .withProperty("lab.ui.academy-url", "/academy/index.html")
        .withProperty("lab.ui.repository-url", "https://example.test/repo");

    final var binder = Binder.get(env);
    final var props = binder.bind("lab", Bindable.of(LabProperties.class)).get();
    final var ui = binder.bind("lab.ui", Bindable.of(LabUiProperties.class)).get();
    assertThat(props.mqtt().url()).isEqualTo("tcp://broker.emqx.io:1883");
    assertThat(props.mqtt().topicRoot()).isEqualTo("rfid-demo");
    assertThat(ui.wsUrl()).isEqualTo("wss://broker.emqx.io:8084/mqtt");
    assertThat(ui.academyUrl()).isEqualTo("/academy/index.html");
    assertThat(ui.repositoryUrl()).isEqualTo("https://example.test/repo");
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
    assertThat(props.readers()).hasSize(1);
    final var reader = props.readers().getFirst();
    assertThat(reader.id()).isEqualTo("reader-01");
    assertThat(reader.host()).isEqualTo("localhost");
    assertThat(reader.antennas()).isEqualTo(2);
    assertThat(reader.reportPeriodMs()).isEqualTo(250);
    assertThat(reader.isVirtual()).isFalse();
    assertThat(reader.isEnabled()).isTrue();
    assertThat(props.scenarios()).containsKey("demo");
    assertThat(props.scenarios().get("demo").seed()).isEqualTo(7L);
    assertThat(props.scenarios().get("demo").timeline()).hasSize(1);
  }
}
