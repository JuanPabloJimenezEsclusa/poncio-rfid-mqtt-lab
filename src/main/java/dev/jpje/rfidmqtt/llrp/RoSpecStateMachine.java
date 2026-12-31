package dev.jpje.rfidmqtt.llrp;

import static dev.jpje.rfidmqtt.llrp.Llrp.DISABLE_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.ENABLE_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.START_ROSPEC;
import static dev.jpje.rfidmqtt.llrp.Llrp.STOP_ROSPEC;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * LLRP 2.0 ROSpec state machine as data: every command is legal from exactly one state.
 * Shared by the emulated reader and the teaching API so they cannot drift apart.
 */
public final class RoSpecStateMachine {

  private static final Map<Integer, Rule> RULES = Map.of(
    ENABLE_ROSPEC, new Rule(Set.of(RoSpecState.DISABLED), RoSpecState.INACTIVE, "ENABLE_ROSPEC"),
    START_ROSPEC, new Rule(Set.of(RoSpecState.INACTIVE), RoSpecState.ACTIVE, "START_ROSPEC"),
    STOP_ROSPEC, new Rule(Set.of(RoSpecState.ACTIVE), RoSpecState.INACTIVE, "STOP_ROSPEC"),
    DISABLE_ROSPEC, new Rule(Set.of(RoSpecState.INACTIVE), RoSpecState.DISABLED, "DISABLE_ROSPEC"));

  private RoSpecStateMachine() {
  }

  public static RoSpecState initial() {
    return RoSpecState.DISABLED;
  }

  /**
   * Returns the next state for a command, or empty when the transition is illegal.
   */
  public static Optional<RoSpecState> next(final RoSpecState current, final int commandType) {
    final Rule rule = RULES.get(commandType);
    if (current == null || rule == null || !rule.from().contains(current)) {
      return Optional.empty();
    }
    return Optional.of(rule.to());
  }

  public static boolean isCommand(final int messageType) {
    return RULES.containsKey(messageType);
  }

  public static String commandName(final int messageType) {
    final Rule rule = RULES.get(messageType);
    return rule == null ? "message " + messageType : rule.name();
  }

  public static Set<Integer> commands() {
    return RULES.keySet();
  }

  /**
   * Legal commands for a state; empty while the ROSpec is ACTIVE except STOP.
   */
  public static List<String> legalCommands(final RoSpecState current) {
    return RULES.values().stream()
      .filter(rule -> rule.from().contains(current))
      .map(Rule::name)
      .sorted()
      .toList();
  }

  public static Map<Integer, Set<RoSpecState>> allowedFrom() {
    final Map<Integer, Set<RoSpecState>> out = new java.util.TreeMap<>();
    RULES.forEach((type, rule) -> out.put(type, rule.from()));
    return java.util.Collections.unmodifiableMap(out);
  }

  public static Map<Integer, RoSpecState> targets() {
    final Map<Integer, RoSpecState> out = new java.util.TreeMap<>();
    RULES.forEach((type, rule) -> out.put(type, rule.to()));
    return java.util.Collections.unmodifiableMap(out);
  }

  private record Rule(Set<RoSpecState> from, RoSpecState to, String name) {
  }
}
