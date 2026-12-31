package dev.jpje.rfidmqtt.llrp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class LlrpMessagesEpcPrefixTest {

  private static final int MAX_PREFIX_LENGTH = 16_380;

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  ", "\t"})
  void blankInputsReturnEmptyString(final String input) {
    assertThat(LlrpMessages.normalizeEpcPrefix(input)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "abc123, ABC123",
    "e2801160600002054cc7a1b1, E2801160600002054CC7A1B1",
    "' e2801160600002054cc7a1b1 ', E2801160600002054CC7A1B1"
  })
  void trimsAndUppercasesHex(final String input, final String expected) {
    assertThat(LlrpMessages.normalizeEpcPrefix(input)).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"GHI", "ZZZ00", "0xABC", "AB CD", "ab-cd"})
  void rejectsNonHexCharacters(final String input) {
    assertThatThrownBy(() -> LlrpMessages.normalizeEpcPrefix(input))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("hexadecimal");
  }

  @Test
  void rejectsOversizedPrefix() {
    final var longPrefix = "A".repeat(MAX_PREFIX_LENGTH + 1);
    assertThatThrownBy(() -> LlrpMessages.normalizeEpcPrefix(longPrefix))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("demasiado largo");
  }

  @Test
  void acceptsMaximumLengthPrefix() {
    final var maxPrefix = "A".repeat(MAX_PREFIX_LENGTH);
    assertThat(LlrpMessages.normalizeEpcPrefix(maxPrefix)).hasSize(MAX_PREFIX_LENGTH);
  }

  @Test
  void rejectsNullReadListInRoAccessReport() {
    assertThatThrownBy(() -> LlrpMessages.roAccessReport(1, null))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("cannot be null");
  }

  @Test
  void acceptsEmptyReadListInRoAccessReport() {
    assertThat(LlrpMessages.roAccessReport(1, List.of())).isEmpty();
  }

  @Test
  void rejectsNullEpcInTagRead() {
    final var read = new TagRead(null, 1, -50, 0L, 1);
    assertThatThrownBy(() -> LlrpMessages.roAccessReport(1, List.of(read)))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("EPC hex cannot be null or empty");
  }

  @Test
  void rejectsBlankEpcInTagRead() {
    final var read = new TagRead("  ", 1, -50, 0L, 1);
    assertThatThrownBy(() -> LlrpMessages.roAccessReport(1, List.of(read)))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("EPC hex cannot be null or empty");
  }

  @Test
  void rejectsNonHexEpcInTagRead() {
    final var read = new TagRead("XYZ", 1, -50, 0L, 1);
    assertThatThrownBy(() -> LlrpMessages.roAccessReport(1, List.of(read)))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("hex characters");
  }
}
