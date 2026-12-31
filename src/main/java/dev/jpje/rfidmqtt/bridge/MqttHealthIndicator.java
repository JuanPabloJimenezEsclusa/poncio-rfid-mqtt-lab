package dev.jpje.rfidmqtt.bridge;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.jpje.rfidmqtt.LabProperties;
import dev.jpje.rfidmqtt.LabRuntime;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Exposes MQTT connectivity per reader and broker reachability on {@code /actuator/health}.
 */
@Component("mqtt")
public final class MqttHealthIndicator implements HealthIndicator {

  private static final int CONNECT_TIMEOUT_MS = 3000;
  private static final int DEFAULT_TCP_PORT = 1883;
  private static final int DEFAULT_TLS_PORT = 8883;

  private final List<MqttGateway> gateways;
  private final LabProperties.Mqtt mqttCfg;

  public MqttHealthIndicator(final LabRuntime labRuntime, final LabProperties props) {
    this.gateways = labRuntime.getGateways();
    this.mqttCfg = props.mqtt();
  }

  @Override
  public Health health() {
    final Map<String, String> readers = status();
    final BrokerHealth broker = brokerHealth();
    final boolean allReadersUp = readers.values().stream().allMatch("up"::equals);
    final Health.Builder builder = broker.reachable() && allReadersUp ? Health.up() : Health.down();
    return builder
      .withDetail("broker", broker)
      .withDetail("readers", readers)
      .build();
  }

  public Map<String, String> status() {
    final var result = new LinkedHashMap<String, String>();
    for (final var gateway : gateways) {
      result.put(gateway.readerId(), gateway.healthStatus());
    }
    return result;
  }

  /**
   * Checks broker reachability with a plain TCP connect.
   */
  public BrokerHealth brokerHealth() {
    final URI uri;
    try {
      uri = URI.create(mqttCfg.url());
    } catch (final IllegalArgumentException exception) {
      return new BrokerHealth(mqttCfg.url(), false, exception.getMessage());
    }
    final boolean tls = "ssl".equalsIgnoreCase(uri.getScheme()) || "wss".equalsIgnoreCase(uri.getScheme());
    final int port = uri.getPort() > 0 ? uri.getPort() : (tls ? DEFAULT_TLS_PORT : DEFAULT_TCP_PORT);
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress(uri.getHost(), port), CONNECT_TIMEOUT_MS);
      return new BrokerHealth(uri.toString(), true, "connected");
    } catch (final IOException exception) {
      return new BrokerHealth(uri.toString(), false, String.valueOf(exception.getMessage()));
    }
  }

  public record BrokerHealth(String url, boolean reachable, String detail) {
  }
}
