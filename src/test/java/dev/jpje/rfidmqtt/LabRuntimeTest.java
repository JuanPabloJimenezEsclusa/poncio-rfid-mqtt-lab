package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class LabRuntimeTest {

  private static final LabProperties.Mqtt MQTT =
      new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, null);

  @Test
  void readerPropertiesApplyDefaultsAndKeepExplicitValues() {
    final var defaults = new LabProperties.Reader("r1", null, 0, null, 0, 0, -3, null, null);
    assertThat(defaults.host()).isEqualTo("localhost");
    assertThat(defaults.antennas()).isEqualTo(4);
    assertThat(defaults.reportPeriodMs()).isEqualTo(500);
    assertThat(defaults.initialTags()).isZero();
    assertThat(defaults.isVirtual()).isTrue();
    assertThat(defaults.isEnabled()).isTrue();

    final var blankHost = new LabProperties.Reader("r2", "  ", 5084, false, 2, 100, 5, "s", false);
    assertThat(blankHost.host()).isEqualTo("localhost");
    assertThat(blankHost.isVirtual()).isFalse();
    assertThat(blankHost.isEnabled()).isFalse();

    final var explicit = new LabProperties.Reader("r3", "reader.local", 5084, true, 2, 100, 5, null, true);
    assertThat(explicit.host()).isEqualTo("reader.local");
    assertThat(explicit.antennas()).isEqualTo(2);
    assertThat(explicit.reportPeriodMs()).isEqualTo(100);
    assertThat(explicit.initialTags()).isEqualTo(5);
  }

  @Test
  void disabledReadersAreSkipped() {
    final var props = new LabProperties(MQTT,
        List.of(new LabProperties.Reader("off", "localhost", 0, false, 1, 100, 0, null, false)),
        Map.of());
    try (var runtime = new LabRuntime(props)) {
      assertDoesNotThrow(runtime::start);
    }
  }

  @Test
  void portInUseIsReportedWithTheReaderAndPort() throws Exception {
    try (var occupied = new ServerSocket(0)) {
      final var props = new LabProperties(MQTT, List.of(new LabProperties.Reader(
          "r1", "localhost", occupied.getLocalPort(), true, 1, 100, 0, null, true)), Map.of());
      try (var runtime = new LabRuntime(props)) {

        assertThatThrownBy(runtime::start)
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("port already in use")
          .hasCauseInstanceOf(BindException.class);
      }
    }
  }

  @Test
  void startsAndClosesEnabledReaderTrio() throws Exception {
    final var props = new LabProperties(MQTT, List.of(new LabProperties.Reader(
        "r1", "localhost", freePort(), true, 1, 100, 1, null, true)), Map.of());
    try (var runtime = new LabRuntime(props)) {
      assertDoesNotThrow(runtime::start);
    }
  }

  @Test
  void configurationCreatesTheRuntimeBean() {
    final var props = new LabProperties(MQTT, List.of(), Map.of());
    assertThat(new LabConfiguration().labRuntime(props)).isNotNull();
  }

  private static int freePort() throws IOException {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }
}
