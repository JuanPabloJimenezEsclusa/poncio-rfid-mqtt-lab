package dev.jpje.rfidmqtt.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

  private final CorrelationIdFilter filter = new CorrelationIdFilter();

  @BeforeEach
  void setUp() {
    MDC.clear();
  }

  @Test
  void generatesCorrelationIdOnEachRequest() throws Exception {
    final var response = new MockHttpServletResponse();
    this.filter.doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

    assertThat(response.getHeader("X-Correlation-Id")).isNotBlank();
    UUID.fromString(response.getHeader("X-Correlation-Id"));
  }

  @Test
  void ignoresClientSuppliedCorrelationId() throws Exception {
    final var request = new MockHttpServletRequest();
    final String clientId = UUID.randomUUID().toString();
    request.addHeader("X-Correlation-Id", clientId);
    final var response = new MockHttpServletResponse();

    this.filter.doFilter(request, response, new MockFilterChain());

    assertThat(response.getHeader("X-Correlation-Id"))
      .as("server generates its own id instead of trusting the client's")
      .isNotEqualTo(clientId);
    UUID.fromString(response.getHeader("X-Correlation-Id"));
  }

  @Test
  void exposesSameIdInMdcDuringChain() throws Exception {
    final var response = new MockHttpServletResponse();
    final var mdcValue = new AtomicReference<String>();

    final FilterChain chain = (req, res) -> {
      mdcValue.set(MDC.get(CorrelationIdFilter.CORRELATION_ID_KEY));
    };

    this.filter.doFilter(new MockHttpServletRequest(), response, chain);

    assertThat(mdcValue.get())
      .as("MDC should contain the correlation ID during chain execution")
      .isNotBlank()
      .isEqualTo(response.getHeader("X-Correlation-Id"));
  }

  @Test
  void clearsMdcOnExit() throws Exception {
    final var response = new MockHttpServletResponse();

    this.filter.doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

    assertThat(MDC.get(CorrelationIdFilter.CORRELATION_ID_KEY)).isNull();
  }
}
