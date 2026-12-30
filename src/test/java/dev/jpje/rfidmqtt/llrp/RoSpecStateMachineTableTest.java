package dev.jpje.rfidmqtt.llrp;

import static dev.jpje.rfidmqtt.llrp.Llrp.*;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RoSpecStateMachineTableTest {

  private static final int UNKNOWN_MESSAGE_TYPE = 1234;

  @Test
  void startsDisabledAndExposesCommands() {
    assertThat(RoSpecStateMachine.initial()).as("initial ROSpec state").isEqualTo(RoSpecState.DISABLED);
    assertThat(RoSpecStateMachine.commands()).as("ROSpec commands")
        .containsExactlyInAnyOrder(ENABLE_ROSPEC, START_ROSPEC, STOP_ROSPEC, DISABLE_ROSPEC);
  }

  @Test
  void exposesLegalCommandsPerState() {
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.DISABLED)).as("commands from DISABLED")
        .containsExactly("ENABLE_ROSPEC");
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.INACTIVE)).as("commands from INACTIVE")
        .containsExactly("DISABLE_ROSPEC", "START_ROSPEC");
    assertThat(RoSpecStateMachine.legalCommands(RoSpecState.ACTIVE)).as("commands from ACTIVE")
        .containsExactly("STOP_ROSPEC");
  }

  @Test
  void computesEveryLegalTransition() {
    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, ENABLE_ROSPEC)).as("ENABLE from DISABLED")
        .contains(RoSpecState.INACTIVE);
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, START_ROSPEC)).as("START from INACTIVE")
        .contains(RoSpecState.ACTIVE);
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, STOP_ROSPEC)).as("STOP from ACTIVE")
        .contains(RoSpecState.INACTIVE);
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, DISABLE_ROSPEC)).as("DISABLE from INACTIVE")
        .contains(RoSpecState.DISABLED);
  }

  @Test
  void rejectsIllegalUnknownAndNullTransitions() {
    assertThat(RoSpecStateMachine.next(RoSpecState.DISABLED, START_ROSPEC)).as("START from DISABLED").isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, DISABLE_ROSPEC)).as("DISABLE from ACTIVE").isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.INACTIVE, ENABLE_ROSPEC)).as("ENABLE from INACTIVE").isEmpty();
    assertThat(RoSpecStateMachine.next(RoSpecState.ACTIVE, UNKNOWN_MESSAGE_TYPE)).as("unknown command").isEmpty();
    assertThat(RoSpecStateMachine.next(null, ENABLE_ROSPEC)).as("null state").isEmpty();
    assertThat(RoSpecStateMachine.isCommand(ADD_ROSPEC)).as("ADD_ROSPEC is not a lifecycle command").isFalse();
    assertThat(RoSpecStateMachine.commandName(UNKNOWN_MESSAGE_TYPE)).as("unknown command name")
        .isEqualTo("message " + UNKNOWN_MESSAGE_TYPE);
  }
}
