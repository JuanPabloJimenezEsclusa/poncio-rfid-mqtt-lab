package dev.jpje.rfidmqtt.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

class JacksonConfigTest {

  private final ObjectMapper mapper = new JacksonConfig().objectMapper();

  @Test
  void rejectsDuplicateKeys() {
    assertThatThrownBy(() -> mapper.readTree("{\"key\":1,\"key\":2}"))
      .isInstanceOf(JacksonException.class);
  }

  @Test
  void roundTripsBasicJson() {
    final String json = mapper.writeValueAsString(Map.of("key", "value"));
    assertThat(json).isEqualTo("{\"key\":\"value\"}");
    assertThat(mapper.readTree(json).path("key").asString()).isEqualTo("value");
  }
}
