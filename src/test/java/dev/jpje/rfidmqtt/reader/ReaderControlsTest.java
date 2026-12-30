package dev.jpje.rfidmqtt.reader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

/** The knobs a real reader exposes (power, Select, memory) behave as the lab describes. */
class ReaderControlsTest {

  private static final String SGTIN = "sgtin:1.8400000.008595.12";
  private static final String RAW = "epc:E2801160600002054CC7A1B1";
  private static final String URN_SGTIN = "urn:epc:tag:sgtin-96:3.0614141.812345.6789";
  private static final String BARE_EPC = "3036AABBCCDDEEFF00112233";
  private static final String SELECT_PREFIX = "E280";
  private static final String OTHER_PREFIX = "3036";
  private static final int LOW_POWER_DBM = 6;
  private static final int APPLIED_POWER_DBM = 12;
  private static final int DEFAULT_POWER_DBM = 27;
  private static final int MAX_POWER_DBM = 33;
  private static final int ROUNDS = 5;
  private static final int TID_HEX_LENGTH = 24;
  private static final int USER_HEX_LENGTH = 8;

  @Test
  void lowerPowerSeesFewerTags() {
    final var strong = new VirtualLlrpReader(0, 1, 100, 200);
    final var weak = new VirtualLlrpReader(0, 1, 100, 200);
    weak.setPower(0, LOW_POWER_DBM);

    assertThat(readsOver(strong, ROUNDS)).as("reads at default power")
        .isGreaterThan(readsOver(weak, ROUNDS) * 2);
    assertThat(strong.readRound()).as("strong RSSI values")
        .allSatisfy(read -> assertThat(read.peakRssi()).isBetween(-75, -35));
    assertThat(weak.readRound()).as("weak RSSI values")
        .allSatisfy(read -> assertThat(read.peakRssi()).isLessThan(-60));
  }

  @Test
  void selectFilterOnlyReportsMatchingEpcs() {
    final var reader = new VirtualLlrpReader(0, 2, 100, 0);
    reader.addTags(List.of(SGTIN, RAW));
    reader.filter(SELECT_PREFIX);

    assertThat(readsOver(reader, 10)).as("matching reads").isPositive();
    assertThat(reader.readRound()).as("filtered EPCs")
        .allSatisfy(read -> assertThat(read.epcHex()).startsWith(SELECT_PREFIX));
  }

  @Test
  void memoryReadsAddTidAndUser() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 1, 100, 3)) {
      assertThat(reader.readRound()).as("memory off").allSatisfy(read -> assertThat(read.tid()).isNull());

      reader.memory(true, true);
      final List<TagRead> reads = reader.readRound();
      assertThat(reads).as("memory reads").isNotEmpty().allSatisfy(read -> {
        assertThat(read.tid()).as("TID hex length").hasSize(TID_HEX_LENGTH);
        assertThat(read.user()).as("USER hex length").hasSize(USER_HEX_LENGTH);
      });
    }
  }

  @Test
  void configReflectsTheCurrentKnobs() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 2, 100, 0)) {
      reader.setPower(1, APPLIED_POWER_DBM);
      reader.filter(OTHER_PREFIX);
      reader.memory(true, false);

      final Map<String, Object> config = reader.config();
      assertThat(config).as("reader config")
          .containsEntry("filter", OTHER_PREFIX)
          .containsEntry("readTid", true)
          .containsEntry("readUser", false);
      assertThat((List<?>) config.get("antennas")).as("antenna configs").hasSize(2);
      assertThat(reader.power(1)).as("applied power").isEqualTo(APPLIED_POWER_DBM);
      assertThat(reader.power(2)).as("default power").isEqualTo(DEFAULT_POWER_DBM);
    }
  }

  @Test
  void addsTagsInAllSupportedFormats() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 1, 100, 0)) {
      reader.addTags(List.of(SGTIN, URN_SGTIN, RAW, BARE_EPC));

      assertThat(reader.fieldSize()).as("tags added in all formats").isEqualTo(4);
    }
  }

  @Test
  void removesAndClearsTags() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 1, 100, 0)) {
      reader.addTags(List.of(SGTIN, URN_SGTIN, RAW, BARE_EPC));

      reader.removeTags(List.of(SGTIN));
      assertThat(reader.fieldSize()).as("after removing one tag").isEqualTo(3);
      reader.removeRandomTags(2);
      assertThat(reader.fieldSize()).as("after removing two random tags").isEqualTo(1);
      reader.clearField();
      assertThat(reader.fieldSize()).as("after clearing field").isZero();

      reader.addTags(List.of());
      reader.removeTags(List.of());
      assertThat(reader.fieldSize()).as("after empty additions and removals").isZero();
    }
  }

  @Test
  void rejectsPowerForUnknownAntenna() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 2, 100, 0)) {
      assertThatThrownBy(() -> reader.setPower(3, 10))
          .as("power for unknown antenna")
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("antenna 0..2");
    }
  }

  @Test
  void clampsPowerAndClearsFilter() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 2, 100, 0)) {
      reader.setPower(0, 40);
      assertThat(reader.power(1)).as("clamped power").isEqualTo(MAX_POWER_DBM);
      reader.filter(null);
      assertThat(reader.config()).as("cleared filter").containsEntry("filter", "");
    }
  }

  @Test
  void rejectsMissingScenario() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 2, 100, 0)) {
      assertThatThrownBy(() -> reader.applyScenario("missing"))
          .as("unknown scenario")
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Unknown scenario");
    }
  }

  private static int readsOver(final VirtualLlrpReader reader, final int rounds) {
    return IntStream.range(0, rounds)
        .map(round -> reader.readRound().size())
        .sum();
  }
}
