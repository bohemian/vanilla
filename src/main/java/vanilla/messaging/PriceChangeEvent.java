package vanilla.messaging;

/** Payload for SQS price-change events. Published on every product price update. */
public record PriceChangeEvent(String productCode, int priceCents) {}
