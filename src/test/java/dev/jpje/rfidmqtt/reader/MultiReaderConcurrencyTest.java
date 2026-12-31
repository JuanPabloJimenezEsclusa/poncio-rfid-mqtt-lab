package dev.jpje.rfidmqtt.reader;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import dev.jpje.rfidmqtt.epc.Sgtin96;
import dev.jpje.rfidmqtt.llrp.TagRead;
import org.junit.jupiter.api.Test;

class MultiReaderConcurrencyTest {

  private static final String SCENARIO_NAME = "test";
  private static final int READER_COUNT = 4;
  private static final int DEFAULT_ANTENNAS = 1;
  private static final int DEFAULT_REPORT_PERIOD_MS = 100;
  private static final long AWAIT_SECONDS = 5;

  @Test
  void parallelReadersKeepIndependentFields() throws Exception {
    final Map<String, Scenario> scenarioMap = Map.of(SCENARIO_NAME, new Scenario(42L, List.of(), List.of()));
    final List<VirtualLlrpReader> readers = Collections.synchronizedList(new ArrayList<>());
    final CountDownLatch readyLatch = new CountDownLatch(READER_COUNT);

    try (ExecutorService pool = Executors.newFixedThreadPool(READER_COUNT)) {
      IntStream.range(0, READER_COUNT).forEach(index -> pool.submit(() -> {
        final var reader = new VirtualLlrpReader(index, DEFAULT_ANTENNAS, DEFAULT_REPORT_PERIOD_MS, 0,
          scenarioMap, SCENARIO_NAME);
        reader.addTags(List.of("sgtin:3.0614141.812345." + (1000 + index)));
        readers.add(reader);
        readyLatch.countDown();
      }));
      assertThat(readyLatch.await(AWAIT_SECONDS, TimeUnit.SECONDS)).as("all readers created").isTrue();
    }

    assertThat(readers).hasSize(READER_COUNT);

    final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
    final CountDownLatch readLatch = new CountDownLatch(READER_COUNT);
    try (ExecutorService pool = Executors.newFixedThreadPool(READER_COUNT)) {
      for (final var reader : readers) {
        pool.submit(() -> {
          try {
            reader.readRound();
          } catch (final RuntimeException exception) {
            failures.add(exception);
          } finally {
            readLatch.countDown();
          }
        });
      }
      assertThat(readLatch.await(AWAIT_SECONDS, TimeUnit.SECONDS)).as("all reads completed").isTrue();
    }

    assertThat(failures).isEmpty();
    final List<String> epcs = readers.stream().flatMap(reader -> reader.fieldEpcs().stream()).toList();
    assertThat(epcs).hasSize(READER_COUNT).doesNotHaveDuplicates();
  }

  @Test
  void tagReadCarriesTidAndUserFields() {
    final var epc = Sgtin96.parse("3.0614141.812345.6789").toHex();
    final TagRead read = new TagRead(epc, 1, -50, 1_700_000_000_000_000L, 1, "tag-id-001", "user-metadata");

    assertThat(read.tid()).isEqualTo("tag-id-001");
    assertThat(read.user()).isEqualTo("user-metadata");
    assertThat(read.antennaId()).isEqualTo(1);
    assertThat(read.peakRssi()).isEqualTo(-50);
    assertThat(read.epcHex()).isEqualTo(epc);
  }
}
