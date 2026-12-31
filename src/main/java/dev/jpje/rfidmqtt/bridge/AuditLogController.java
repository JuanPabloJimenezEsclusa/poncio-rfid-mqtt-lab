package dev.jpje.rfidmqtt.bridge;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes recent bridge operations for auditing.
 */
@RestController
@RequestMapping("/api/bridge/audit")
final class AuditLogController {

  private final AuditLog auditLog;

  AuditLogController(final AuditLog auditLog) {
    this.auditLog = auditLog;
  }

  @GetMapping
  ResponseEntity<List<Map<String, Object>>> recent(@RequestParam(defaultValue = "50") final int last) {
    return ResponseEntity.ok(auditLog.getRecent(last));
  }
}
