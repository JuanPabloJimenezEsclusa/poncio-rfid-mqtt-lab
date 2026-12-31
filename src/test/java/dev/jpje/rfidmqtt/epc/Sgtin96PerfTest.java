package dev.jpje.rfidmqtt.epc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class Sgtin96PerfTest {

  private static final int WARM_UP_ITERATIONS = 3;
  private static final int MEASURED_ITERATIONS = 10_000;
  private static final double MIN_OPS_PER_SECOND = 100_000;

  @Test
  void measuresSgtin96ParseThroughput() {
    for (int i = 0; i < WARM_UP_ITERATIONS; i++) {
      Sgtin96.parse("3.0614141.812345.6789");
    }

    final List<String> sgts = List.of(
      "3.0614141.812345.6789",
      "0.000000000001.000000000001.0000",
      "6.1234567.12345.9999"
    );

    final long startNs = System.nanoTime();
    for (int iter = 0; iter < MEASURED_ITERATIONS; iter++) {
      for (final String sgt : sgts) {
        Sgtin96.parse(sgt);
      }
    }
    final double elapsedSeconds = (System.nanoTime() - startNs) / 1_000_000_000.0;

    final double opsPerSec = MEASURED_ITERATIONS * sgts.size() / elapsedSeconds;
    assertThat(opsPerSec).isGreaterThanOrEqualTo(MIN_OPS_PER_SECOND);
  }
}
