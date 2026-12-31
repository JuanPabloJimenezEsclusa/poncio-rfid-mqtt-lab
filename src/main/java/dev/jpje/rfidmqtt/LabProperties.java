package dev.jpje.rfidmqtt;

import java.util.List;
import java.util.Map;

import dev.jpje.rfidmqtt.reader.Scenario;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "lab")
public record LabProperties(Mqtt mqtt, List<Reader> readers, Map<String, Scenario> scenarios) {

  public LabProperties {
    readers = readers == null ? List.of() : List.copyOf(readers);
    scenarios = scenarios == null ? Map.of() : Map.copyOf(scenarios);
  }

  public record Mqtt(String url, String topicRoot, String username, String password, String caCert,
                     String clientCert, String clientKey) {
  }

  /**
   * One reader: virtual means this process runs the emulator on {@code port}.
   */
  public record Reader(String id, String host, int port, String bindAddress, Boolean virtual, int antennas,
                       long reportPeriodMs, int initialTags, String scenario, Boolean enabled) {

    public Reader {
      host = host == null || host.isBlank() ? "localhost" : host;
      antennas = antennas <= 0 ? 4 : antennas;
      reportPeriodMs = reportPeriodMs <= 0 ? 500 : reportPeriodMs;
      initialTags = Math.max(0, initialTags);
    }

    public boolean isVirtual() {
      return virtual == null || virtual;
    }

    public boolean isEnabled() {
      return enabled == null || enabled;
    }
  }
}
