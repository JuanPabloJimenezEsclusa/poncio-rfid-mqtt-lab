package dev.jpje.rfidmqtt.reader;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import dev.jpje.rfidmqtt.epc.Sgtin96;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

/** The lab promise: same scenario + same seed = same reports. */
class ScenarioDeterminismTest {

  private static final String SCENARIO_NAME = "s";
  private static final long SEED = 42L;
  private static final int DETERMINISM_ROUNDS = 30;
  private static final long SWAP_EVENT_AT_MS = 200L;
  private static final long ADD_REMOVE_EVENT_AT_MS = 400L;
  private static final int TAGS_TO_ADD = 3;
  private static final int EXPECTED_TAGS_AFTER_SECOND_EVENT = 4;
  private static final String IN = "sgtin:1.8400000.008595.12";
  private static final String OUT = "sgtin:1.8400000.008595.13";

  @Test
  void sameSeedSameSequence() throws IOException {
    try (
      var firstReader = new VirtualLlrpReader(0, 4, 100, 0, Map.of(SCENARIO_NAME, scenario()), SCENARIO_NAME);
      var secondReader = new VirtualLlrpReader(0, 4, 100, 0, Map.of(SCENARIO_NAME, scenario()), SCENARIO_NAME)) {
      IntStream.rangeClosed(1, DETERMINISM_ROUNDS).forEach(tick ->
          assertThat(stable(firstReader.readRound())).as("tick %d", tick)
              .isEqualTo(stable(secondReader.readRound())));
    }
  }

  @Test
  void timelineSwapsTagsInTheField() throws IOException {
    try (var reader = new VirtualLlrpReader(0, 4, 100, 0, Map.of(SCENARIO_NAME, scenario()), SCENARIO_NAME)) {
      assertThat(reader.fieldEpcs()).as("initial field").containsExactly(epc(IN));

      advanceRounds(reader, 2);
      assertThat(reader.fieldEpcs()).as("after swap event").containsExactlyInAnyOrder(epc(IN), epc(OUT));

      advanceRounds(reader, 2);
      assertThat(reader.fieldEpcs()).as("after add/remove event")
          .hasSize(EXPECTED_TAGS_AFTER_SECOND_EVENT)
          .contains(epc(OUT))
          .doesNotContain(epc(IN));
    }
  }

  @Test
  void emptyScenarioUsesDefaults() throws IOException {
    final var empty = new Scenario(null, null, null);
    assertThat(empty.tags()).as("default scenario tags").isEmpty();
    assertThat(empty.timeline()).as("default scenario timeline").isEmpty();

    final var event = new Scenario.Event(null, null, null, null);
    assertThat(event.add()).as("default event add list").isEmpty();
    assertThat(event.remove()).as("default event remove list").isEmpty();
    assertThat(event.addCount()).as("default event add count").isNull();

    try (var reader = new VirtualLlrpReader(0, 1, 100, 0, Map.of(SCENARIO_NAME, empty), SCENARIO_NAME)) {
      assertThat(reader.fieldEpcs()).as("empty scenario field").isEmpty();
      assertThat(reader.readRound()).as("empty scenario reads").isEmpty();
    }
  }

  private static void advanceRounds(final VirtualLlrpReader reader, final int rounds) {
    IntStream.range(0, rounds).forEach(_ -> reader.readRound());
  }

  private static Scenario scenario() {
    return new Scenario(SEED, List.of(IN), List.of(
        new Scenario.Event(SWAP_EVENT_AT_MS, List.of(OUT), List.of(), null),
        new Scenario.Event(ADD_REMOVE_EVENT_AT_MS, List.of(), List.of(IN), TAGS_TO_ADD)));
  }

  /** Everything a report carries except wall-clock time, which is by definition not repeatable. */
  private static List<String> stable(final List<TagRead> reads) {
    return reads.stream()
        .map(read -> read.epcHex() + "/" + read.antennaId() + "/" + read.peakRssi() + "/" + read.seenCount())
        .toList();
  }

  private static String epc(final String spec) {
    return Sgtin96.parse(spec.substring("sgtin:".length())).toHex();
  }
}
