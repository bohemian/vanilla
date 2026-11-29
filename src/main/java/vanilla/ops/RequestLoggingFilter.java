package vanilla.ops;

import io.micrometer.tracing.BaggageInScope;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Logs method, path, status code, and duration for every HTTP request.
 *
 * <p>Assigns a unique {@code requestId} per request (or propagates an incoming {@code X-Request-Id}
 * header) and sets it as OTel baggage. Micrometer Tracing then:
 *
 * <ol>
 *   <li>Copies it into MDC via {@code management.tracing.baggage.correlation.fields} so that it
 *       appears in every structured log line emitted during the request.
 *   <li>Propagates it as a W3C baggage header to any downstream HTTP calls made within the same
 *       trace.
 * </ol>
 *
 * <p>The same ID is returned to callers as {@code X-Request-Id} to aid correlation across client
 * and server logs.
 */
@Component
public class RequestLoggingFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);
  private static final String REQUEST_ID_HEADER = "X-Request-Id";
  private static final String BAGGAGE_KEY = "requestId";

  private final Tracer tracer;

  public RequestLoggingFilter(ObjectProvider<Tracer> tracerProvider) {
    this.tracer = tracerProvider.getIfAvailable(() -> Tracer.NOOP);
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String requestId =
        request.getHeader(REQUEST_ID_HEADER) != null
            ? request.getHeader(REQUEST_ID_HEADER)
            : UUID.randomUUID().toString();
    response.setHeader(REQUEST_ID_HEADER, requestId);

    // Set as OTel baggage: Micrometer Tracing propagates it downstream and copies it to MDC.
    // Fallback MDC.put handles the edge case where no span is active yet.
    // createBaggageInScope sets the value, makes it current in this scope, and copies it
    // to MDC via management.tracing.baggage.correlation.fields. The fallback MDC.put
    // handles the edge case where no span is yet active when this filter runs.
    MDC.put(BAGGAGE_KEY, requestId);
    long startNanos = System.nanoTime();
    try (BaggageInScope ignored = tracer.createBaggageInScope(BAGGAGE_KEY, requestId)) {
      chain.doFilter(request, response);
    } finally {
      long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
      log.info(
          "{} {} {} {}ms",
          request.getMethod(),
          request.getRequestURI(),
          response.getStatus(),
          durationMs);
      MDC.remove(BAGGAGE_KEY);
    }
  }
}
