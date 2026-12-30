package dev.jpje.rfidmqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jpje.rfidmqtt.epc.Sgtin96;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class Sgtin96Test {

  private static final String EXAMPLE_HEX = "3074257BF7194E4000001A85";
  private static final String EXAMPLE_URI = "urn:epc:tag:sgtin-96:3.0614141.812345.6789";
  private static final int FILTER = 1;
  private static final long COMPANY_PREFIX = 1234L;
  private static final long ITEM_REFERENCE = 5L;
  private static final long MAX_SERIAL = 274_877_906_943L;

  @Test
  void decodesTheGs1TagDataStandardExample() {
    // GS1 EPC TDS example: urn:epc:tag:sgtin-96:3.0614141.812345.6789 = 3074257BF7194E4000001A85
    final Sgtin96 sgtin = Sgtin96.fromHex(EXAMPLE_HEX);

    assertThat(sgtin.tagUri()).as("tag URI").isEqualTo(EXAMPLE_URI);
    assertThat(sgtin.toHex()).as("round-tripped hex").isEqualTo(EXAMPLE_HEX);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6})
  void roundTripsEveryPartition(final int partition) {
    final var sgtin = new Sgtin96(FILTER, partition, COMPANY_PREFIX, ITEM_REFERENCE, MAX_SERIAL);

    assertThat(Sgtin96.fromHex(sgtin.toHex())).as("partition %d round trip", partition).isEqualTo(sgtin);
  }

  @Test
  void rejectsMalformedHex() {
    assertThatThrownBy(() -> Sgtin96.fromHex("3074257BF7194E4000001A8"))
        .as("odd-length hex").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.fromHex("3174257BF7194E4000001A85"))
        .as("wrong header").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.fromHex("301C00000000000000000000"))
        .as("non-SGTIN EPC").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsOutOfRangeFilterAndPartition() {
    assertThatThrownBy(() -> new Sgtin96(-1, 0, 0, 0, 0))
        .as("negative filter").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(8, 0, 0, 0, 0))
        .as("filter above 7").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, -1, 0, 0, 0))
        .as("negative partition").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 7, 0, 0, 0))
        .as("partition above 6").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsCompanyPrefixItemReferenceAndSerialOutOfRange() {
    assertThatThrownBy(() -> new Sgtin96(1, 5, 1L << 24, 1, 1))
        .as("company prefix too wide for partition 5").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 0, 0, 1L << 4, 0))
        .as("item reference too wide for partition 0").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 0, 0, 0, 1L << 38))
        .as("serial above 38 bits").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sgtin96(0, 0, 0, 0, -1))
        .as("negative serial").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsMalformedSpec() {
    assertThatThrownBy(() -> Sgtin96.parse("1.8400000.8595"))
        .as("spec without serial").isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sgtin96.parse("1.12345.8595.12"))
        .as("unknown company prefix length").isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesTheTagUriSpecification() {
    assertThat(Sgtin96.parse("3.0614141.812345.6789"))
        .as("parsed tag URI").isEqualTo(Sgtin96.fromHex(EXAMPLE_HEX));
  }
}
