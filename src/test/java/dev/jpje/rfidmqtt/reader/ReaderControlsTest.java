package dev.jpje.rfidmqtt.reader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

/** The knobs a real reader exposes (power, Select, memory) behave as the lab describes. */
class ReaderControlsTest {

  private static final String SGTIN = "sgtin:1.8400000.008595.12";
  private static final String RAW = "epc:E2801160600002054CC7A1B1";

  @Test
  void lowerPowerSeesFewerTags() {
    final var strong = new VirtualLlrpReader(0, 1, 100, 200);
    final var weak = new VirtualLlrpReader(0, 1, 100, 200);
    weak.setPower(0, 6); // 6 dBm: a tag 3 m away is already too far

    assertThat(readsOver(strong, 5)).isGreaterThan(readsOver(weak, 5) * 2);
    assertThat(strong.readRound()).allSatisfy(read -> assertThat(read.peakRssi()).isBetween(-75, -35));
    assertThat(weak.readRound()).allSatisfy(read -> assertThat(read.peakRssi()).isLessThan(-60));
  }

  @Test
  void selectFilterOnlyReportsMatchingEpcs() {
    final var reader = new VirtualLlrpReader(0, 2, 100, 0);
    reader.addTags(List.of(SGTIN, RAW));
    reader.filter("E280");

    assertThat(readsOver(reader, 10)).isPositive();
    assertThat(reader.readRound()).allSatisfy(read -> assertThat(read.epcHex()).startsWith("E280"));
  }

  @Test
  void memoryReadsAddTidAndUser() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 1, 100, 3)) {
      assertThat(reader.readRound()).allSatisfy(read -> assertThat(read.tid()).isNull());

      reader.memory(true, true);
      final List<TagRead> reads = reader.readRound();
      assertThat(reads).isNotEmpty().allSatisfy(read -> {
        assertThat(read.tid()).hasSize(24);
        assertThat(read.user()).hasSize(8);
      });
    }
  }

  @Test
  void configReflectsTheCurrentKnobs() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 2, 100, 0)) {
      reader.setPower(1, 12);
      reader.filter("3036");
      reader.memory(true, false);

      final Map<String, Object> config = reader.config();
      assertThat(config).containsEntry("filter", "3036")
        .containsEntry("readTid", true)
        .containsEntry("readUser", false);
      assertThat((List<?>) config.get("antennas")).hasSize(2);
      assertThat(reader.power(1)).isEqualTo(12);
      assertThat(reader.power(2)).isEqualTo(27);
    }
  }

  @Test
  void fieldAddRemoveClearAndSpecFormats() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 1, 100, 0)) {
      reader.addTags(List.of(SGTIN, "urn:epc:tag:sgtin-96:3.0614141.812345.6789", RAW,
        "3036AABBCCDDEEFF00112233"));
      assertThat(reader.fieldSize()).isEqualTo(4);

      reader.removeTags(List.of(SGTIN));
      assertThat(reader.fieldSize()).isEqualTo(3);
      reader.removeRandomTags(2);
      assertThat(reader.fieldSize()).isEqualTo(1);
      reader.clearField();
      assertThat(reader.fieldSize()).isZero();

      reader.addTags(List.of());
      reader.removeTags(List.of());
      assertThat(reader.fieldSize()).isZero();
    }
  }

  @Test
  void invalidSettingsAndMissingScenarioAreRejected() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 2, 100, 0)) {

      assertThatThrownBy(() -> reader.setPower(3, 10))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("antenna 0..2");
      reader.setPower(0, 40);
      assertThat(reader.power(1)).isEqualTo(33);
      reader.filter(null);
      assertThat(reader.config()).containsEntry("filter", "");
      assertThatThrownBy(() -> reader.applyScenario("missing"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown scenario");
    }
  }

  private static int readsOver(final VirtualLlrpReader reader, final int rounds) {
    int total = 0;
    for (int round = 0; round < rounds; round++) {
      total += reader.readRound().size();
    }
    return total;
  }
}
