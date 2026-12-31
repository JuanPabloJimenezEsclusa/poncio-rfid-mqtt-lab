package dev.jpje.rfidmqtt.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class AuditLogTest {

  @Test
  void returnsMostRecentEntries() {
    final var log = new AuditLog();
    log.record(AuditLog.Action.CONNECT, "first");
    log.record(AuditLog.Action.START_INVENTORY, "second");
    log.record(AuditLog.Action.STOP_INVENTORY, "third");

    final var recent = log.getRecent(2);

    assertThat(recent).hasSize(2);
    assertThat(recent.get(0)).containsEntry("action", "START_INVENTORY");
    assertThat(recent.get(1)).containsEntry("action", "STOP_INVENTORY");
  }

  @Test
  void negativeLimitReturnsEmpty() {
    final var log = new AuditLog();
    log.record(AuditLog.Action.CONNECT, "first");

    assertThat(log.getRecent(-1)).isEmpty();
  }

  @Test
  void capsStoredEntries() {
    final var log = new AuditLog();
    IntStream.range(0, 1_001).forEach(i -> log.record(AuditLog.Action.CLEAR_FIELD, "entry " + i));

    assertThat(log.getRecent(1_001)).hasSize(1_000);
  }
}
