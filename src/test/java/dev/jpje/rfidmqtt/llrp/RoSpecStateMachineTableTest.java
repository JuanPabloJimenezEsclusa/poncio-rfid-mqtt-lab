package dev.jpje.rfidmqtt.llrp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

class RoSpecStateMachineTableTest {

  @Test
  void allCommandsHaveTransitions() {
    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, Llrp.ENABLE_ROSPEC)).isPresent();
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, Llrp.START_ROSPEC)).isPresent();
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, Llrp.STOP_ROSPEC)).isPresent();
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, Llrp.DISABLE_ROSPEC)).isPresent();
  }

  @Test
  void illegalTransitionsReturnEmpty() {
    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, Llrp.START_ROSPEC)).isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, Llrp.STOP_ROSPEC)).isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, Llrp.ENABLE_ROSPEC)).isEmpty();
  }

  @Test
  void commandsMatchLlrpConstants() {
    final Set<Integer> expected = Set.of(
      Llrp.ENABLE_ROSPEC, Llrp.START_ROSPEC,
      Llrp.STOP_ROSPEC, Llrp.DISABLE_ROSPEC);
    assertThat(RoSpecStateMachine.commands()).isEqualTo(expected);
  }

  @Test
  void legalCommandsByState() {
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.DISABLED))
      .containsExactly("ENABLE_ROSPEC");
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.INACTIVE))
      .containsExactly("DISABLE_ROSPEC", "START_ROSPEC");
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.ACTIVE))
      .containsExactly("STOP_ROSPEC");
  }

  @Test
  void commandNamesAreCorrect() {
    assertThat(RoSpecStateMachine.commandName(Llrp.ENABLE_ROSPEC)).isEqualTo("ENABLE_ROSPEC");
    assertThat(RoSpecStateMachine.commandName(Llrp.START_ROSPEC)).isEqualTo("START_ROSPEC");
    assertThat(RoSpecStateMachine.commandName(99)).isEqualTo("message 99");
  }
}
