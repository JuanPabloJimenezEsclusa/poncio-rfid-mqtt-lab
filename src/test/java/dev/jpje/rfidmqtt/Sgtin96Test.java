package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jpje.rfidmqtt.epc.Sgtin96;
import org.junit.jupiter.api.Test;

class Sgtin96Test {

  @Test
  void decodesTheGs1TagDataStandardExample() {
    // GS1 EPC TDS example: urn:epc:tag:sgtin-96:3.0614141.812345.6789 = 3074257BF7194E4000001A85
    final Sgtin96 sgtin = Sgtin96.fromHex("3074257BF7194E4000001A85");
    assertThat(sgtin.tagUri()).isEqualTo("urn:epc:tag:sgtin-96:3.0614141.812345.6789");
    assertThat(sgtin.toHex()).isEqualTo("3074257BF7194E4000001A85");
  }

  @Test
  void roundTripsEveryPartition() {
    for (int partition = 0; partition <= 6; partition++) {
      final var sgtin = new Sgtin96(1, partition, 1234, 5, 274_877_906_943L); // item 5 fits 4 bits (partition 0), max 38-bit serial
      assertThat(Sgtin96.fromHex(sgtin.toHex())).isEqualTo(sgtin);
    }
  }

  @Test
  void rejectsWrongInput() {
    assertThatThrownBy(() -> Sgtin96.fromHex("E2801160600002054CC7A1B1")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(1, 5, 1L << 24, 1, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(-1, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(8, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, -1, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 7, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 0, 0, 1L << 4, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 0, 0, 0, 1L << 38)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 0, 0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.fromHex("3074257BF7194E4000001A8")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.fromHex("3174257BF7194E4000001A85")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.fromHex("301C00000000000000000000")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.parse("1.8400000.8595")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.parse("1.12345.8595.12")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesTheTagUriSpecification() {
    assertThat(Sgtin96.parse("3.0614141.812345.6789"))
        .isEqualTo(Sgtin96.fromHex("3074257BF7194E4000001A85"));
  }
}
