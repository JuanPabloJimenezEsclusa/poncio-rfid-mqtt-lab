package dev.jpje.rfidmqtt.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jpje.rfidmqtt.llrp.Llrp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RoSpecLabServiceTest {

  private static final int VALID_ROSPEC_ID = 1;
  private static final long MAX_ROSPEC_ID = 0xFFFFFFFFL;

  @Test
  void planContainsAllLifecycleSteps() {
    final var plan = new RoSpecLabService().plan(VALID_ROSPEC_ID);

    assertThat(plan.frames()).hasSize(7);
    assertThat(plan.frames().get(0).messageType()).isEqualTo(Llrp.DELETE_ROSPEC);
    assertThat(plan.frames().get(1).messageType()).isEqualTo(Llrp.ADD_ROSPEC);
    assertThat(plan.frames().get(2).messageType()).isEqualTo(Llrp.ENABLE_ROSPEC);
    assertThat(plan.frames().get(3).messageType()).isEqualTo(Llrp.START_ROSPEC);
    assertThat(plan.frames().get(4).messageType()).isEqualTo(Llrp.STOP_ROSPEC);
    assertThat(plan.frames().get(5).messageType()).isEqualTo(Llrp.DISABLE_ROSPEC);
    assertThat(plan.frames().get(6).messageType()).isEqualTo(Llrp.DELETE_ROSPEC);
  }

  @Test
  void framesHaveCorrectHexPayloads() {
    final var plan = new RoSpecLabService().plan(42);

    assertThat(plan.addRoSpecHex()).isNotBlank();
    assertThat(plan.frames()).allSatisfy(frame -> {
      assertThat(frame.hex()).matches("[0-9A-F]+");
      assertThat(frame.hex().length()).isGreaterThanOrEqualTo(20);
    });
  }

  @Test
  void statesFollowRoSpecStateMachine() {
    final var plan = new RoSpecLabService().plan(VALID_ROSPEC_ID);
    assertThat(plan.frames().get(1).expectedState()).isEqualTo("DISABLED");
    assertThat(plan.frames().get(2).expectedState()).isEqualTo("INACTIVE");
    assertThat(plan.frames().get(3).expectedState()).isEqualTo("ACTIVE");
    assertThat(plan.frames().get(4).expectedState()).isEqualTo("INACTIVE");
    assertThat(plan.frames().get(5).expectedState()).isEqualTo("DISABLED");
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L, MAX_ROSPEC_ID + 1})
  void rejectsInvalidRoSpecId(final long roSpecId) {
    assertThatThrownBy(() -> new RoSpecLabService().plan(roSpecId))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("entre 1 y 4294967295");
  }

  @Test
  void framesIncludeStepLabelsAndExplanation() {
    final var plan = new RoSpecLabService().plan(VALID_ROSPEC_ID);

    final var stepLabels = plan.frames().stream()
      .map(RoSpecLabService.Frame::step)
      .toList();
    assertThat(stepLabels).containsExactly("clear", "add", "enable", "start", "stop", "disable", "remove");

    assertThat(plan.frames()).allSatisfy(frame -> assertThat(frame.explanation()).isNotBlank());
  }
}
