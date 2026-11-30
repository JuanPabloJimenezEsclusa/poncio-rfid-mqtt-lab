package com.example.rfidmqtt.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.rfidmqtt.llrp.TagRead;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The knobs a real reader exposes (power, Select, memory) behave as the lab describes. */
class ReaderControlsTest {

  private static final String SGTIN = "sgtin:1.8400000.008595.12";
  private static final String RAW = "epc:E2801160600002054CC7A1B1";

  @Test
  void lowerPowerSeesFewerTags() {
    var strong = new VirtualLlrpReader(0, 1, 100, 200);
    var weak = new VirtualLlrpReader(0, 1, 100, 200);
    weak.setPower(0, 6); // 6 dBm: a tag 3 m away is already too far

    assertThat(readsOver(strong, 5)).isGreaterThan(readsOver(weak, 5) * 2);
    assertThat(strong.readRound()).allSatisfy(r -> assertThat(r.peakRssi()).isBetween(-75, -35));
    assertThat(weak.readRound()).allSatisfy(r -> assertThat(r.peakRssi()).isLessThan(-60));
  }

  @Test
  void selectFilterOnlyReportsMatchingEpcs() {
    var reader = new VirtualLlrpReader(0, 2, 100, 0);
    reader.addTags(List.of(SGTIN, RAW));
    reader.filter("E280");

    assertThat(readsOver(reader, 10)).isPositive();
    assertThat(reader.readRound()).allSatisfy(r -> assertThat(r.epcHex()).startsWith("E280"));
  }

  @Test
  void memoryReadsAddTidAndUser() {
    var reader = new VirtualLlrpReader(0, 1, 100, 3);
    assertThat(reader.readRound()).allSatisfy(r -> assertThat(r.tid()).isNull());

    reader.memory(true, true);
    List<TagRead> reads = reader.readRound();
    assertThat(reads).isNotEmpty().allSatisfy(r -> {
      assertThat(r.tid()).hasSize(24);
      assertThat(r.user()).hasSize(8);
    });
  }

  @Test
  void configReflectsTheCurrentKnobs() {
    var reader = new VirtualLlrpReader(0, 2, 100, 0);
    reader.setPower(1, 12);
    reader.filter("3036");
    reader.memory(true, false);

    Map<String, Object> config = reader.config();
    assertThat(config).containsEntry("filter", "3036")
        .containsEntry("readTid", true)
        .containsEntry("readUser", false);
    assertThat((List<?>) config.get("antennas")).hasSize(2);
    assertThat(reader.power(1)).isEqualTo(12);
    assertThat(reader.power(2)).isEqualTo(27);
  }

  private static int readsOver(VirtualLlrpReader reader, int rounds) {
    int total = 0;
    for (int i = 0; i < rounds; i++) {
      total += reader.readRound().size();
    }
    return total;
  }
}