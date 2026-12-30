package dev.jpje.rfidmqtt;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Publishes the few UI defaults that depend on the deployment (local vs free cloud). */
@RestController
@RequestMapping("/api/lab")
public class LabInfoController {

  private static final String DEFAULT_ACADEMY = "/academy/index.html";
  private static final String DEFAULT_REPOSITORY =
      "https://github.com/JuanPabloJimenezEsclusa/poncio-rfid-mqtt-lab";

  private final LabProperties props;
  private final LabUiProperties ui;

  public LabInfoController(final LabProperties props, final LabUiProperties ui) {
    this.props = props;
    this.ui = ui;
  }

  @GetMapping("/config")
  public Map<String, Object> config() {
    final String topicRoot = props.mqtt() == null || props.mqtt().topicRoot() == null
        || props.mqtt().topicRoot().isBlank()
        ? "rfid" : props.mqtt().topicRoot();
    final Map<String, Object> out = new LinkedHashMap<>();
    out.put("topicRoot", topicRoot);
    out.put("wsUrl", valueOrDefault(ui == null ? null : ui.wsUrl(), ""));
    out.put("academyUrl", valueOrDefault(ui == null ? null : ui.academyUrl(), DEFAULT_ACADEMY));
    out.put("repositoryUrl", valueOrDefault(ui == null ? null : ui.repositoryUrl(), DEFAULT_REPOSITORY));
    return out;
  }

  private static String valueOrDefault(final String value, final String fallback) {
    return value == null || value.isBlank() ? fallback : value;
  }
}
