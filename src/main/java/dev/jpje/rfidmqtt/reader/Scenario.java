package dev.jpje.rfidmqtt.reader;

import java.util.List;

/**
 * A reproducible RF field: the same seed and tick sequence always produce the same reports.
 * Bound from {@code lab.scenarios.<name>} in application.yml.
 */
public record Scenario(Long seed, List<String> tags, List<Event> timeline) {

  public Scenario {
    tags = tags == null ? List.of() : List.copyOf(tags);
    timeline = timeline == null ? List.of() : List.copyOf(timeline);
  }

  /**
   * One change of the field at a given offset from the start of the scenario.
   */
  public record Event(Long atMs, List<String> add, List<String> remove, Integer addCount) {

    public Event {
      add = add == null ? List.of() : List.copyOf(add);
      remove = remove == null ? List.of() : List.copyOf(remove);
    }
  }
}
