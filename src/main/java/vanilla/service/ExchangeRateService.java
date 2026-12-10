package vanilla.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vanilla.dto.ExchangeRates;
import vanilla.dto.ProductPrice;
import vanilla.entity.Product;

/**
 * Fetches live USD exchange rates from <a href="https://www.frankfurter.app">Frankfurter</a>
 * (api.frankfurter.app) — a free, no-key-required ECB rate service — and converts product prices to
 * the requested currency.
 *
 * <p>A Resilience4j circuit breaker wraps every outbound HTTP call. After 50 % of calls in a
 * 10-call sliding window fail, the circuit opens for 30 seconds and subsequent calls receive an
 * immediate {@link CallNotPermittedException}. Both failure types (network error and open circuit)
 * fall back gracefully: the product price is returned in USD with {@code conversionAvailable =
 * false}.
 */
@Slf4j
@Service
public class ExchangeRateService {

  private final CircuitBreaker circuitBreaker;
  private final HttpClient httpClient;
  private final ObjectMapper objectMapper;
  private final String frankfurterUrl;

  public ExchangeRateService(
      @Value("${app.frankfurter.url:https://api.frankfurter.app}") String frankfurterUrl) {
    this.frankfurterUrl = frankfurterUrl;
    this.objectMapper =
        new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    CircuitBreakerConfig config =
        CircuitBreakerConfig.custom()
            .failureRateThreshold(50)
            .minimumNumberOfCalls(5)
            .slidingWindowSize(10)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .permittedNumberOfCallsInHalfOpenState(3)
            .build();
    this.circuitBreaker = CircuitBreakerRegistry.of(config).circuitBreaker("frankfurter");
  }

  /**
   * Returns the product's price converted to {@code currency}. Falls back to USD whenever the
   * Frankfurter service is unreachable or the circuit breaker is open.
   */
  public ProductPrice convertPrice(Product product, String currency) {
    double usd = product.getPriceCents() / 100.0;
    if ("USD".equalsIgnoreCase(currency)) {
      return new ProductPrice(product.getCode(), product.getPriceCents(), "USD", usd, true);
    }
    try {
      ExchangeRates rates = circuitBreaker.executeSupplier(() -> fetchRates("USD"));
      Double rate = rates.rates().get(currency.toUpperCase(Locale.ROOT));
      if (rate == null) {
        log.warn("Unknown currency '{}'; returning USD fallback", currency);
        return usdFallback(product);
      }
      double converted = Math.round(usd * rate * 100.0) / 100.0;
      return new ProductPrice(
          product.getCode(),
          product.getPriceCents(),
          currency.toUpperCase(Locale.ROOT),
          converted,
          true);
    } catch (CallNotPermittedException e) {
      log.warn("Exchange rate circuit breaker OPEN; returning USD fallback");
      return usdFallback(product);
    } catch (RuntimeException e) {
      log.warn("Exchange rate fetch failed ({}); returning USD fallback", e.getMessage());
      return usdFallback(product);
    }
  }

  /** Exposes the circuit breaker state for health checks and observability. */
  public CircuitBreaker.State circuitState() {
    return circuitBreaker.getState();
  }

  // package-private for unit testing
  ExchangeRates fetchRates(String baseCurrency) {
    try {
      HttpRequest request =
          HttpRequest.newBuilder()
              .uri(URI.create(frankfurterUrl + "/latest?base=" + baseCurrency))
              .timeout(Duration.ofSeconds(3))
              .header("Accept", "application/json")
              .GET()
              .build();
      HttpResponse<String> response =
          httpClient.send(request, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        throw new RuntimeException("Frankfurter API returned HTTP " + response.statusCode());
      }
      return objectMapper.readValue(response.body(), ExchangeRates.class);
    } catch (IOException e) {
      throw new RuntimeException("Exchange rate fetch failed", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new RuntimeException("Exchange rate fetch interrupted", e);
    }
  }

  private ProductPrice usdFallback(Product product) {
    return new ProductPrice(
        product.getCode(), product.getPriceCents(), "USD", product.getPriceCents() / 100.0, false);
  }
}
