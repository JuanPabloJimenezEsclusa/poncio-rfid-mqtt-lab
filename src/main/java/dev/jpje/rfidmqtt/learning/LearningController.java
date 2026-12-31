package dev.jpje.rfidmqtt.learning;

import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Small Java endpoints behind the teaching tools of the panel and interactive route.
 */
@RestController
@RequestMapping("/api/learning")
public class LearningController {

  private final EpcLearningService epc = new EpcLearningService();
  private final LlrpLearningService llrp = new LlrpLearningService();
  private final LlrpSchemaService schema = new LlrpSchemaService();
  private final RoSpecLabService roSpecLab = new RoSpecLabService();

  @GetMapping("/epc/{hex}")
  public EpcLearningService.EpcExplanation epc(final @PathVariable String hex) {
    return epc.explain(hex);
  }

  @GetMapping("/llrp/{hex}")
  public LlrpLearningService.LlrpExplanation llrp(final @PathVariable String hex) {
    return llrp.explain(hex);
  }

  @GetMapping("/llrp/schema")
  public ResponseEntity<LlrpSchemaService.Schema> llrpSchema() {
    final var headers = new HttpHeaders();
    headers.setCacheControl("public, max-age=3600");
    return new ResponseEntity<>(schema.schema(), headers, HttpStatus.OK);
  }

  @GetMapping("/llrp/rospec")
  public RoSpecLabService.Plan llrpRoSpec(final @RequestParam(defaultValue = "1") long roSpecId) {
    return roSpecLab.plan(roSpecId);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  @ResponseStatus(HttpStatus.BAD_REQUEST)
  public Map<String, String> badRequest(final IllegalArgumentException exception) {
    return Map.of("error", String.valueOf(exception.getMessage()));
  }
}
