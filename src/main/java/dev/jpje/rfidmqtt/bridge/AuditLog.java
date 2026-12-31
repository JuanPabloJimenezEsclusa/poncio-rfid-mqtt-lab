package dev.jpje.rfidmqtt.bridge;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.stereotype.Component;

/**
 * In-memory audit log for bridge operations, capped to the most recent entries.
 */
@Component
final class AuditLog {

  private static final int MAX_ENTRIES = 1_000;

  private final List<Entry> entries = new CopyOnWriteArrayList<>();

  void record(final Action action, final String detail) {
    entries.add(new Entry(action, detail, Instant.now()));
    if (entries.size() > MAX_ENTRIES) {
      entries.remove(0);
    }
  }

  List<Map<String, Object>> getRecent(final int max) {
    final int limit = Math.clamp(max, 0, entries.size());
    final List<Entry> recent = entries.subList(entries.size() - limit, entries.size());
    return recent.stream().map(Entry::toJson).toList();
  }

  enum Action {
    CONNECT, DISCONNECT, START_INVENTORY, STOP_INVENTORY,
    ADD_TAG, REMOVE_TAG, CLEAR_FIELD, POWER_CHANGE, FILTER_CHANGE
  }

  record Entry(Action action, String detail, Instant timestamp) {
    Map<String, Object> toJson() {
      return Map.of(
        "action", action.name(),
        "detail", detail,
        "timestamp", timestamp.toString()
      );
    }
  }
}
