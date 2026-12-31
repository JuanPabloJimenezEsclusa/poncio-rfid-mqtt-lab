package dev.jpje.rfidmqtt.bridge;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Counts total tag reads and mirrors them into a Micrometer counter once registered.
 */
@Component
public final class ReadCounter {

  private final AtomicLong count = new AtomicLong();
  private final AtomicReference<Counter> registered = new AtomicReference<>();

  public void increment(final int numberOfReads) {
    count.addAndGet(numberOfReads);
    final Counter counter = registered.get();
    if (counter != null) {
      counter.increment(numberOfReads);
    }
  }

  public long getCount() {
    return count.get();
  }

  public Counter register(final MeterRegistry registry) {
    final Counter counter = Counter.builder("rfid.reads.total")
      .description("Total number of tags read across all readers")
      .register(registry);
    registered.set(counter);
    return counter;
  }
}
