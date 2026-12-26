package vanilla.messaging;

/** Spring application event fired when a product's price entry should be evicted from cache. */
public record PriceEvictEvent(String productCode) {}
