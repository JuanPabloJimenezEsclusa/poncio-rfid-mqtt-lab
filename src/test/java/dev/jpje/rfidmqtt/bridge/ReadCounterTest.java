package dev.jpje.rfidmqtt.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class ReadCounterTest {

  @Test
  void incrementsBothInternalCountAndRegisteredMeter() {
    final var registry = new SimpleMeterRegistry();
    final var counter = new ReadCounter();
    counter.register(registry);

    counter.increment(3);

    assertThat(counter.getCount()).isEqualTo(3);
    assertThat(registry.get("rfid.reads.total").counter().count()).isEqualTo(3.0);
  }

  @Test
  void countsIncrementsBeforeRegistration() {
    final var counter = new ReadCounter();
    counter.increment(2);

    counter.increment(1);

    assertThat(counter.getCount()).isEqualTo(3);
  }
}
