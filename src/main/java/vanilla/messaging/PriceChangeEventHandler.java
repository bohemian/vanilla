package vanilla.messaging;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vanilla.cache.ProductPriceCacheService;

/**
 * Handles price-related Spring application events by updating the local Valkey/ElastiCache price
 * cache.
 *
 * <p>Uses {@link TransactionalEventListener} so cache writes only happen after the database
 * transaction commits, preventing stale cache entries if a transaction rolls back. {@code
 * fallbackExecution = true} ensures the handler also fires for events published outside a
 * transaction (e.g. from the SQS listener, which has no active transaction).
 *
 * <p>This class is registered as a {@code @Bean} by {@link vanilla.config.CacheConfig} when {@code
 * app.cache.valkey.host} is set, and has no Spring stereotype annotations of its own — keeping it a
 * plain class that is easy to unit-test directly.
 *
 * <h3>Adding a new cache use case</h3>
 *
 * Add a new {@code @TransactionalEventListener} method here (or in a new handler class). Spring
 * will dispatch the event to all registered listeners automatically.
 */
@Slf4j
public class PriceChangeEventHandler {

  private final ProductPriceCacheService priceCache;

  public PriceChangeEventHandler(ProductPriceCacheService priceCache) {
    this.priceCache = priceCache;
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPriceChange(PriceChangeEvent event) {
    priceCache.setPrice(event.productCode(), event.priceCents());
    log.debug("Cache updated: {} → {} cents", event.productCode(), event.priceCents());
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPriceEvict(PriceEvictEvent event) {
    priceCache.evict(event.productCode());
    log.debug("Cache evicted: {}", event.productCode());
  }
}
