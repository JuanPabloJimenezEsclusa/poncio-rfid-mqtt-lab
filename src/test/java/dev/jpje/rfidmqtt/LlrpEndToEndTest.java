package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import dev.jpje.rfidmqtt.bridge.LlrpClient;
import dev.jpje.rfidmqtt.llrp.TagRead;
import dev.jpje.rfidmqtt.reader.VirtualLlrpReader;
import org.junit.jupiter.api.Test;

/** Real TCP session between the LLRP client and the virtual reader (no MQTT). */
class LlrpEndToEndTest {

  private static final Duration AWAIT = Duration.ofSeconds(5);
  private static final String CONNECTED = "CONNECTED";
  private static final String INVENTORY_RUNNING = "INVENTORY_RUNNING";
  private static final String ROSPEC_DISABLED = "ROSPEC_DISABLED";
  private static final int DEFAULT_ANTENNAS = 4;
  private static final int TWO_ANTENNAS = 2;
  private static final int ONE_ANTENNA = 1;
  private static final int REPORT_PERIOD_MS = 100;
  private static final int INITIAL_TAGS = 10;
  private static final int FOUR_TAGS = 4;
  private static final int APPLIED_POWER_DBM = 12;
  private static final int DEFAULT_POWER_DBM = 27;
  private static final int MIN_READS = 20;
  private static final int MIN_ANTENNA = 1;
  private static final int MAX_ANTENNA = 4;
  private static final int MIN_RSSI = -75;
  private static final int MAX_RSSI = -35;
  private static final int UNKNOWN_ANTENNA = 3;

  @Test
  void inventoryFlowsBetweenStartAndStop() throws Exception {
    final List<TagRead> reads = new CopyOnWriteArrayList<>();
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, DEFAULT_ANTENNAS, REPORT_PERIOD_MS, INITIAL_TAGS)) {
      reader.start();
      final var client = client(reader, states, reads);
      client.start();
      awaitState(states, CONNECTED);

      await().during(Duration.ofMillis(300)).untilAsserted(() ->
          assertThat(reads).as("no reads before START_ROSPEC").isEmpty());

      client.startInventory();
      await().atMost(AWAIT).until(() -> reads.size() > MIN_READS);
      assertThat(reads).as("inventory reads").allSatisfy(read -> {
        assertThat(read.epcHex()).as("SGTIN-96 EPC").startsWith("30").hasSize(24);
        assertThat(read.antennaId()).as("antenna id").isBetween(MIN_ANTENNA, MAX_ANTENNA);
        assertThat(read.peakRssi()).as("RSSI").isBetween(MIN_RSSI, MAX_RSSI);
      });

      client.stopInventory();
      await().pollDelay(Duration.ofMillis(250)).until(() -> true);
      final int afterStop = reads.size();
      await().during(Duration.ofMillis(400)).untilAsserted(() ->
          assertThat(reads).as("no reads after STOP_ROSPEC").hasSize(afterStop));

      client.stop();
      assertThatThrownBy(client::startInventory).as("start after client stop").isInstanceOf(IOException.class);
    }
  }

  @Test
  void disabledRoSpecRejectsStartUntilReenabled() throws Exception {
    final List<TagRead> reads = new CopyOnWriteArrayList<>();
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, ONE_ANTENNA, REPORT_PERIOD_MS, FOUR_TAGS)) {
      reader.start();
      final var client = client(reader, states, reads);
      client.start();
      awaitState(states, CONNECTED);

      client.startInventory();
      client.stopInventory();
      // DISABLE_ROSPEC teaches the legal INACTIVE -> DISABLED edge: START now fails with status 101.
      client.disableRoSpec();
      assertThatThrownBy(client::startInventory)
          .as("START from DISABLED")
          .isInstanceOf(IOException.class)
          .hasMessageContaining("Illegal START_ROSPEC");
      assertThat(states).as("disabled state event").contains(ROSPEC_DISABLED);

      client.enableRoSpec();
      await().atMost(AWAIT).until(() -> states.stream().filter(CONNECTED::equals).count() >= 2);
      client.startInventory();
      final int beforeResume = reads.size();
      await().atMost(AWAIT).until(() -> reads.size() > beforeResume);
      assertThat(reads).as("reads after re-enable").isNotEmpty();
      client.stopInventory();
      client.stop();
    }
  }

  @Test
  void powerTravelsOverLlrp() throws Exception {
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, TWO_ANTENNAS, REPORT_PERIOD_MS, FOUR_TAGS)) {
      reader.start();
      final var client = client(reader, states);
      client.start();
      awaitState(states, CONNECTED);

      client.setPower(1, APPLIED_POWER_DBM);
      assertThat(reader.power(1)).as("configured antenna power").isEqualTo(APPLIED_POWER_DBM);
      assertThat(reader.power(2)).as("default antenna power").isEqualTo(DEFAULT_POWER_DBM);
      client.stop();
    }
  }

  @Test
  void filterTravelsOverLlrpWhileInventoryIsRunning() throws Exception {
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, TWO_ANTENNAS, REPORT_PERIOD_MS, FOUR_TAGS)) {
      reader.start();
      final var client = client(reader, states);
      client.start();
      awaitState(states, CONNECTED);

      client.setFilter("30");
      assertThat(reader.config()).as("initial filter").containsEntry("filter", "30");
      client.startInventory();
      awaitState(states, INVENTORY_RUNNING);
      client.setFilter("E280");
      assertThat(reader.config()).as("updated filter").containsEntry("filter", "E280");
      await().atMost(AWAIT).until(() -> states.stream()
          .filter(INVENTORY_RUNNING::equals).count() >= 2);
      client.stop();
    }
  }

  @Test
  void configurationSentBeforeConnectIsAppliedWhenSessionStarts() throws Exception {
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, ONE_ANTENNA, REPORT_PERIOD_MS, 0)) {
      reader.start();
      final var client = client(reader, states);
      client.setPower(1, APPLIED_POWER_DBM);
      client.setFilter("E280");
      client.start();
      awaitState(states, CONNECTED);

      assertThat(reader.power(1)).as("pending power applied").isEqualTo(APPLIED_POWER_DBM);
      assertThat(reader.config()).as("pending filter applied").containsEntry("filter", "E280");
      client.stop();
    }
  }

  @Test
  void rejectedPendingPowerDoesNotPreventConnection() throws Exception {
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, ONE_ANTENNA, REPORT_PERIOD_MS, 0)) {
      reader.start();
      final var client = client(reader, states);
      client.setPower(UNKNOWN_ANTENNA, APPLIED_POWER_DBM); // the reader only has antenna 1
      client.start();
      awaitState(states, CONNECTED);

      assertThat(reader.power(1)).as("default power after rejected pending power").isEqualTo(DEFAULT_POWER_DBM);
      client.stop();
    }
  }

  private static LlrpClient client(final VirtualLlrpReader reader, final List<String> states) {
    return client(reader, states, new CopyOnWriteArrayList<>());
  }

  private static LlrpClient client(final VirtualLlrpReader reader, final List<String> states,
      final List<TagRead> reads) {
    return new LlrpClient("localhost", reader.getPort(), new LlrpClient.Listener() {
      @Override
      public void onReads(final List<TagRead> tagReads) {
        reads.addAll(tagReads);
      }

      @Override
      public void onState(final String state, final String detail) {
        states.add(state);
      }
    });
  }

  private static void awaitState(final List<String> states, final String state) {
    await().atMost(AWAIT).until(() -> states.contains(state));
  }
}
