package dev.jpje.rfidmqtt.epc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class Sgtin96ParamEdgeTest {

  @ParameterizedTest
  @ValueSource(strings = {
    "300000000000000000000000",
    "3074257BF7194E4000001A85"
  })
  void roundTripsValidHex(final String hex) {
    final var parsed = Sgtin96.tryParse(hex);
    assertThat(parsed).isPresent();
    assertThat(parsed.get().toHex()).isEqualTo(hex.toUpperCase(java.util.Locale.ROOT));
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "30000000000000000000000",
    "300000000000000000000000F",
    "ZZZZZZZZZZZZZZZZZZZZZZZZ",
    "3000000000000000000000G"
  })
  void rejectsInvalidHex(final String hex) {
    assertThat(Sgtin96.tryParse(hex)).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" "})
  void returnsEmptyForMissingInput(final String input) {
    assertThat(Sgtin96.tryParse(input)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "0.680000000.000000001.000000000",
    "7.680000000.000000001.100000000"
  })
  void roundTripsUriFormat(final String uri) {
    assertThat(Sgtin96.tryParse(uri)).isPresent();
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "not-a-uri",
    "1.2.3",
    "1.2.3.4.5",
    "x.680000000.0.0"
  })
  void rejectsMalformedUris(final String uri) {
    assertThat(Sgtin96.tryParse(uri)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "8, 0, 0, 0, 0",
    "-1, 0, 0, 0, 0",
    "0, 7, 0, 0, 0",
    "0, 0, 0, 0, 1099511627776"
  })
  void rejectsOutOfRangeFields(final int filter, final int partition, final long companyPrefix,
                               final long itemReference, final long serial) {
    assertThatThrownBy(() -> new Sgtin96(filter, partition, companyPrefix, itemReference, serial))
      .isInstanceOf(IllegalArgumentException.class);
  }
}
