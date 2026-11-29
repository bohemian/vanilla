package vanilla.ops;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures distributed tracing and MDC correlation.
 *
 * <p>Micrometer Tracing (bridged to OpenTelemetry) automatically injects {@code traceId} and {@code
 * spanId} into MDC for every active span, so they appear in every structured log line emitted
 * during a request without any code changes in service or repository classes.
 *
 * <p>{@code requestId} is propagated via W3C baggage and copied to MDC via {@code
 * management.tracing.baggage.correlation.fields}. The OTLP exporter endpoint is configured via
 * {@code OTLP_ENDPOINT} (default: {@code http://localhost:4318/v1/traces}).
 */
@Configuration
public class TracingConfiguration {

  /**
   * Adds {@code service} as a low-cardinality tag on every Observation (HTTP requests, DB queries,
   * scheduled tasks, etc.). This makes the service name visible as a span attribute in Jaeger /
   * Tempo, enabling cross-service filtering when multiple services export to the same collector.
   */
  @Bean
  ObservationRegistryCustomizer<ObservationRegistry> serviceTagObservationCustomizer(
      @Value("${spring.application.name}") String appName) {
    return registry ->
        registry
            .observationConfig()
            .observationFilter(
                (ObservationFilter)
                    context -> {
                      context.addLowCardinalityKeyValue(KeyValue.of("service", appName));
                      return context;
                    });
  }
}
