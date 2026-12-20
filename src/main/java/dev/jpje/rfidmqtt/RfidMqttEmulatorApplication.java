package dev.jpje.rfidmqtt;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class RfidMqttEmulatorApplication {

  static void main(final String[] args) {
    SpringApplication.run(RfidMqttEmulatorApplication.class, args);
  }
}
