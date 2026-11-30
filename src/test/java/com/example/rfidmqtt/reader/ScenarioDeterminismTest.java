package com.example.rfidmqtt.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.rfidmqtt.epc.Sgtin96;
import com.example.rfidmqtt.llrp.TagRead;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The lab promise: same scenario + same seed = same reports. */
class ScenarioDeterminismTest {

  private static final String IN = "sgtin:1.8400000.008595.12";
  private static final String OUT = "sgtin:1.8400000.008595.13";

  private static Scenario scenario() {
    return new Scenario(42L, List.of(IN), List.of(
        new Scenario.Event(200L, List.of(OUT), List.of(), null),
        new Scenario.Event(400L, List.of(), List.of(IN), 3)));
  }

  @Test
  void sameSeedSameSequence() {
    var a = new VirtualLlrpReader(0, 4, 100, 0, Map.of("s", scenario()), "s");
    var b = new VirtualLlrpReader(0, 4, 100, 0, Map.of("s", scenario()), "s");
    for (int tick = 1; tick <= 30; tick++) {
      assertThat(stable(a.readRound())).as("tick %d", tick).isEqualTo(stable(b.readRound()));
    }
  }

  @Test
  void timelineSwapsTagsInTheField() {
    var reader = new VirtualLlrpReader(0, 4, 100, 0, Map.of("s", scenario()), "s");
    assertThat(reader.fieldEpcs()).containsExactly(epc(IN));

    reader.readRound(); // tick 1
    reader.readRound(); // tick 2: first event at 200 ms
    assertThat(reader.fieldEpcs()).containsExactlyInAnyOrder(epc(IN), epc(OUT));

    reader.readRound(); // tick 3
    reader.readRound(); // tick 4: remove one, add three
    assertThat(reader.fieldEpcs()).hasSize(4).contains(epc(OUT)).doesNotContain(epc(IN));
  }

  /** Everything a report carries except wall-clock time, which is by definition not repeatable. */
  private static List<String> stable(List<TagRead> reads) {
    return reads.stream()
        .map(r -> r.epcHex() + "/" + r.antennaId() + "/" + r.peakRssi() + "/" + r.seenCount())
        .toList();
  }

  private static String epc(String spec) {
    return Sgtin96.parse(spec.substring("sgtin:".length())).toHex();
  }
}