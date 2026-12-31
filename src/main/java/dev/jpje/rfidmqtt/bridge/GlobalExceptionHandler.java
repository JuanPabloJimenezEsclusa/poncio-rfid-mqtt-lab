package dev.jpje.rfidmqtt.bridge;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.WebRequest;

/**
 * Global exception handler that limits error details in production responses.
 */
@ControllerAdvice
public class GlobalExceptionHandler {

  private static final int MAX_STACK_TRACE_LINES = 3;

  private static String extractPath(final WebRequest request) {
    return request.getDescription(false).replace("uri=", "");
  }

  /**
   * Trims stack trace to N lines for response safety.
   */
  static StackTraceElement[] sanitizeStackTrace(final Exception ex) {
    final StackTraceElement[] original = ex.getStackTrace();
    if (original.length <= MAX_STACK_TRACE_LINES) {
      return original;
    }
    final StackTraceElement[] trimmed = new StackTraceElement[MAX_STACK_TRACE_LINES];
    System.arraycopy(original, 0, trimmed, 0, MAX_STACK_TRACE_LINES);
    return trimmed;
  }

  @ExceptionHandler(Exception.class)
  public ErrorResponse handleException(final Exception ex, final WebRequest request) {
    return new ErrorResponse(
      HttpStatus.INTERNAL_SERVER_ERROR.value(),
      "Internal server error",
      extractPath(request),
      Instant.now().toString(),
      sanitizeStackTrace(ex));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ErrorResponse handleIllegalArgument(final IllegalArgumentException ex, final WebRequest request) {
    return new ErrorResponse(
      HttpStatus.BAD_REQUEST.value(),
      ex.getMessage(),
      extractPath(request),
      Instant.now().toString(),
      null);
  }

  record ErrorResponse(int status, String message, String path, String timestamp, StackTraceElement[] stackTrace) {
  }
}
