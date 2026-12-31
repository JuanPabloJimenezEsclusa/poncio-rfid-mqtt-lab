package dev.jpje.rfidmqtt;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LabConfiguration {

  /**
   * One bean owns every reader trio so start/stop order is explicit and not Spring's business.
   */
  @Bean(initMethod = "start", destroyMethod = "close")
  LabRuntime labRuntime(final LabProperties properties) {
    return new LabRuntime(properties);
  }
}
