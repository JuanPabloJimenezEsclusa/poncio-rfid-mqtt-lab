package dev.jpje.rfidmqtt.bridge;

import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.GenericFilter;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Structured logging with MDC correlation IDs.
 *
 * <p>Generates a UUID-based correlation ID for each request and exposes it in the
 * {@code X-Correlation-Id} response header and the MDC, so all log lines from that
 * request carry the same trace token.</p>
 *
 * <p>Removes MDC entries on exit to prevent thread-pool leakage when running
 * under virtual threads or any shared executor.</p>
 */
@Component
public class CorrelationIdFilter extends GenericFilter {

  public static final String CORRELATION_ID_KEY = "correlationId";

  private final AtomicReference<FilterConfig> config = new AtomicReference<>();

  @Override
  public void init(final FilterConfig filterConfig) {
    this.config.set(filterConfig);
  }

  @Override
  public void doFilter(
    final ServletRequest servletRequest,
    final ServletResponse servletResponse,
    final FilterChain chain) throws IOException, ServletException {

    final var request = (HttpServletRequest) servletRequest;
    final var response = (HttpServletResponse) servletResponse;

    final String correlationId = UUID.randomUUID().toString();
    response.setHeader("X-Correlation-Id", correlationId);

    MDC.put(CORRELATION_ID_KEY, correlationId);
    try {
      chain.doFilter(request, response);
    } finally {
      MDC.remove(CORRELATION_ID_KEY);
    }
  }

  @Override
  public void destroy() {
    final var cfg = this.config.getAndSet(null);
    if (cfg != null) {
      cfg.getServletContext().log("CorrelationIdFilter destroyed");
    }
  }
}
