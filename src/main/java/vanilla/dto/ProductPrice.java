package vanilla.dto;

/**
 * Product price in a requested currency.
 *
 * <p>{@code conversionAvailable = false} means the exchange-rate circuit breaker is open or the
 * currency was not recognised; the amount is returned in USD as a fallback.
 */
public record ProductPrice(
    String code,
    int priceCents,
    String currency,
    double convertedAmount,
    boolean conversionAvailable) {}
