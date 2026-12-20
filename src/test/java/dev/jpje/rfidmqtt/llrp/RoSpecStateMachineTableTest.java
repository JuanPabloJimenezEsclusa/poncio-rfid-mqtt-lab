package dev.jpje.rfidmqtt.llrp;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RoSpecStateMachineTableTest {

  @Test
  void exposesTheFourCommandsAndTheirLegalStates() {
    assertThat(RoSpecStateMachine.initial()).isEqualTo(RoSpecState.DISABLED);
    assertThat(RoSpecStateMachine.commands())
        .containsExactlyInAnyOrder(ENABLE_ROSPEC, START_ROSPEC, STOP_ROSPEC, DISABLE_ROSPEC);
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.DISABLED)).containsExactly("ENABLE_ROSPEC");
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.INACTIVE))
        .containsExactly("DISABLE_ROSPEC", "START_ROSPEC");
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.ACTIVE)).containsExactly("STOP_ROSPEC");
  }

  @Test
  void computesEveryTransitionAndRejectsIllegalOrUnknownOnes() {
    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, ENABLE_ROSPEC)).contains(RoSpecState.INACTIVE);
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, START_ROSPEC)).contains(RoSpecState.ACTIVE);
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, STOP_ROSPEC)).contains(RoSpecState.INACTIVE);
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, DISABLE_ROSPEC)).contains(RoSpecState.DISABLED);

    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, START_ROSPEC)).isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, DISABLE_ROSPEC)).isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, ENABLE_ROSPEC)).isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, 1234)).isEmpty();
    assertThat(RoSpecStateMachine.next(null, ENABLE_ROSPEC)).isEmpty();
    assertThat(RoSpecStateMachine.isCommand(ADD_ROSPEC)).isFalse();
    assertThat(RoSpecStateMachine.commandName(1234)).isEqualTo("message 1234");
  }
}
