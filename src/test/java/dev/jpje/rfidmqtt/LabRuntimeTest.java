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

  private static final int DEFAULT_ANTENNAS = 4;
  private static final long DEFAULT_REPORT_PERIOD_MS = 500;
  private static final int READER_PORT = 5084;
  private static final int EXPLICIT_ANTENNAS = 2;
  private static final long EXPLICIT_REPORT_PERIOD_MS = 100;
  private static final int EXPLICIT_INITIAL_TAGS = 5;
  private static final LabProperties.Mqtt MQTT =
    new LabProperties.Mqtt("tcp://127.0.0.1:1", "rfid", null, null, null, null, null);

  private static int freePort() throws IOException {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  @Test
  void readerDefaultsAreApplied() {
    final var defaults = new LabProperties.Reader("r1", null, 0, null, null, 0, -3, 0, null, null);

    assertThat(defaults.host()).as("default host").isEqualTo("localhost");
    assertThat(defaults.antennas()).as("default antennas").isEqualTo(DEFAULT_ANTENNAS);
    assertThat(defaults.reportPeriodMs()).as("default report period").isEqualTo(DEFAULT_REPORT_PERIOD_MS);
    assertThat(defaults.initialTags()).as("clamped initial tags").isZero();
    assertThat(defaults.isVirtual()).as("default virtual flag").isTrue();
    assertThat(defaults.isEnabled()).as("default enabled flag").isTrue();
  }

  @Test
  void blankHostFallsBackToLocalhostAndKeepsFlags() {
    final var blankHost = new LabProperties.Reader(
      "r2", "  ", READER_PORT, "0.0.0.0", false, EXPLICIT_ANTENNAS, EXPLICIT_REPORT_PERIOD_MS,
      EXPLICIT_INITIAL_TAGS, "s", false);

    assertThat(blankHost.host()).as("blank host fallback").isEqualTo("localhost");
    assertThat(blankHost.isVirtual()).as("explicit virtual flag").isFalse();
    assertThat(blankHost.isEnabled()).as("explicit enabled flag").isFalse();
  }

  @Test
  void explicitReaderValuesAreKept() {
    final var explicit = new LabProperties.Reader(
      "r3", "reader.local", READER_PORT, "0.0.0.0", true, EXPLICIT_ANTENNAS, EXPLICIT_REPORT_PERIOD_MS,
      EXPLICIT_INITIAL_TAGS, null, true);

    assertThat(explicit.host()).as("explicit host").isEqualTo("reader.local");
    assertThat(explicit.antennas()).as("explicit antennas").isEqualTo(EXPLICIT_ANTENNAS);
    assertThat(explicit.reportPeriodMs()).as("explicit report period").isEqualTo(EXPLICIT_REPORT_PERIOD_MS);
    assertThat(explicit.initialTags()).as("explicit initial tags").isEqualTo(EXPLICIT_INITIAL_TAGS);
  }

  @Test
  void disabledReadersAreSkipped() {
    final var props = new LabProperties(MQTT,
      List.of(new LabProperties.Reader("off", "localhost", 0, "0.0.0.0", false, 1, 100, 0, null, false)),
      Map.of());
    try (var runtime = new LabRuntime(props)) {
      assertDoesNotThrow(runtime::start);
    }
  }

  @Test
  void portInUseIsReportedWithTheReaderAndPort() throws Exception {
    try (var occupied = new ServerSocket(0)) {
      final var props = new LabProperties(MQTT, List.of(new LabProperties.Reader(
        "r1", "localhost", occupied.getLocalPort(), "0.0.0.0", true, 1, 100, 0, null, true)), Map.of());
      try (var runtime = new LabRuntime(props)) {
        assertThatThrownBy(runtime::start)
          .as("runtime start on occupied port")
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("port already in use")
          .hasCauseInstanceOf(BindException.class);
      }
    }
  }

  @Test
  void startsAndClosesEnabledReaderTrio() throws Exception {
    final var props = new LabProperties(MQTT, List.of(new LabProperties.Reader(
      "r1", "localhost", freePort(), "0.0.0.0", true, 1, 100, 1, null, true)), Map.of());
    try (var runtime = new LabRuntime(props)) {
      assertDoesNotThrow(runtime::start);
    }
  }

  @Test
  void configurationCreatesTheRuntimeBean() {
    final var props = new LabProperties(MQTT, List.of(), Map.of());
    assertThat(new LabConfiguration().labRuntime(props)).as("runtime bean").isNotNull();
  }
}
