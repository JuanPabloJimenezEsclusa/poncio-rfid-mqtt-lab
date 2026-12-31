package dev.jpje.rfidmqtt.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;

class GlobalExceptionHandlerTest {

  @Test
  void trimsStackTraceToMaxLines() {
    final var ex = new IOException("deep trace");
    final StackTraceElement[] original = ex.getStackTrace();

    final StackTraceElement[] trimmed = GlobalExceptionHandler.sanitizeStackTrace(ex);

    assertThat(trimmed).hasSize(3);
    assertThat(trimmed).containsExactly(original[0], original[1], original[2]);
  }

  @Test
  void keepsShortStackTrace() {
    final var ex = new IOException("short");
    final int originalLength = ex.getStackTrace().length;

    final StackTraceElement[] result = GlobalExceptionHandler.sanitizeStackTrace(ex);

    assertThat(result).hasSize(Math.min(originalLength, 3));
  }
}
