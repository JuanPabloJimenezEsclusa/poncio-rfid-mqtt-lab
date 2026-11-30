package com.example.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.rfidmqtt.bridge.LlrpClient;
import com.example.rfidmqtt.llrp.TagRead;
import com.example.rfidmqtt.reader.VirtualLlrpReader;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** Real TCP session between the LLRP client and the virtual reader (no MQTT). */
class LlrpEndToEndTest {

  @Test
  void inventoryLifecycleOverTcp() throws Exception {
    List<TagRead> reads = new CopyOnWriteArrayList<>();
    List<String> states = new CopyOnWriteArrayList<>();
    try (var reader = new VirtualLlrpReader(0, 4, 100, 10)) {
      reader.start();
      var client = new LlrpClient("localhost", reader.getPort(), new LlrpClient.Listener() {
        @Override public void onReads(List<TagRead> r) { reads.addAll(r); }
        @Override public void onState(String s, String d) { states.add(s); }
      });
      client.start();
      waitUntil(() -> states.contains("CONNECTED"));

      Thread.sleep(300);
      assertThat(reads).as("no reads before START_ROSPEC").isEmpty();

      client.startInventory();
      waitUntil(() -> reads.size() > 20);
      assertThat(reads).allSatisfy(r -> {
        assertThat(r.epcHex()).startsWith("30").hasSize(24);
        assertThat(r.antennaId()).isBetween(1, 4);
        assertThat(r.peakRssi()).isBetween(-75, -35);
      });

      client.stopInventory();
      Thread.sleep(250);
      int after = reads.size();
      Thread.sleep(400);
      assertThat(reads).as("no reads after STOP_ROSPEC").hasSize(after);

      client.stop();
      assertThatThrownBy(client::startInventory).isInstanceOf(IOException.class);
    }
  }

  private static void waitUntil(java.util.function.BooleanSupplier c) throws InterruptedException {
    long end = System.currentTimeMillis() + 5000;
    while (!c.getAsBoolean()) {
      if (System.currentTimeMillis() > end) {
        throw new AssertionError("timeout");
      }
      Thread.sleep(20);
    }
  }
}
