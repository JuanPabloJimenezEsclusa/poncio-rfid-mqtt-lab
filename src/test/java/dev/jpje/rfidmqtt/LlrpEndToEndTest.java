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

  @Test
  void inventoryLifecycleOverTcp() throws Exception {
    final List<TagRead> reads = new CopyOnWriteArrayList<>();
    final List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, 4, 100, 10)) {
      reader.start();
      final var client = new LlrpClient("localhost", reader.getPort(), new LlrpClient.Listener() {
        @Override
        public void onReads(final List<TagRead> tagReads) {
          reads.addAll(tagReads);
        }

        @Override
        public void onState(final String state, final String detail) {
          states.add(state);
        }
      });
      client.start();
      await().atMost(Duration.ofSeconds(5)).until(() -> states.contains("CONNECTED"));

      await().during(Duration.ofMillis(300)).untilAsserted(() ->
          assertThat(reads).as("no reads before START_ROSPEC").isEmpty());

      client.startInventory();
      await().atMost(Duration.ofSeconds(5)).until(() -> reads.size() > 20);
      assertThat(reads).allSatisfy(read -> {
        assertThat(read.epcHex()).startsWith("30").hasSize(24);
        assertThat(read.antennaId()).isBetween(1, 4);
        assertThat(read.peakRssi()).isBetween(-75, -35);
      });

      client.stopInventory();
      await().pollDelay(Duration.ofMillis(250)).until(() -> true);
      final int after = reads.size();
      await().during(Duration.ofMillis(400)).untilAsserted(() ->
          assertThat(reads).as("no reads after STOP_ROSPEC").hasSize(after));

      // DISABLE_ROSPEC teaches the legal INACTIVE -> DISABLED edge: START now fails with status 101.
      client.disableRoSpec();
      assertThatThrownBy(client::startInventory)
          .isInstanceOf(IOException.class).hasMessageContaining("Illegal START_ROSPEC");
      assertThat(states).contains("ROSPEC_DISABLED");

      client.enableRoSpec();
      await().atMost(Duration.ofSeconds(5)).until(() -> states.stream().filter("CONNECTED"::equals).count() >= 2);
      client.startInventory();
      final int beforeResume = reads.size();
      await().atMost(Duration.ofSeconds(5)).until(() -> reads.size() > beforeResume);
      assertThat(reads).isNotEmpty();
      client.stopInventory();

      client.stop();
      assertThatThrownBy(client::startInventory).isInstanceOf(IOException.class);
    }
  }
}
