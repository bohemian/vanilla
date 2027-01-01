package vanilla.messaging;

import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import vanilla.cache.PriceHistoryCacheService;
import vanilla.cache.ProductPriceCacheService;
import vanilla.lease.DistributedLease;

/**
 * Handles price-related Spring application events by updating the local Valkey/ElastiCache price
 * cache.
 *
 * <p>Uses {@link TransactionalEventListener} so cache writes only happen after the database
 * transaction commits, preventing stale cache entries if a transaction rolls back. {@code
 * fallbackExecution = true} ensures the handler also fires for events published outside a
 * transaction (e.g. from the SQS listener, which has no active transaction).
 *
 * <p>On startup, acquires a distributed lease before warming the history cache so that only one
 * instance performs the bulk load when multiple replicas start simultaneously. The lease expires
 * after {@value #WARMUP_LEASE_TTL_MINUTES} minutes, protecting against crashes mid-warmup.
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

  private static final String WARMUP_LEASE = "cache-warmup";
  private static final int WARMUP_LEASE_TTL_MINUTES = 5;

  private final ProductPriceCacheService priceCache;
  private final PriceHistoryCacheService historyCache;
  private final DistributedLease lease;

  public PriceChangeEventHandler(
      ProductPriceCacheService priceCache,
      PriceHistoryCacheService historyCache,
      DistributedLease lease) {
    this.priceCache = priceCache;
    this.historyCache = historyCache;
    this.lease = lease;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void onApplicationReady() {
    if (!lease.tryAcquire(WARMUP_LEASE, Duration.ofMinutes(WARMUP_LEASE_TTL_MINUTES))) {
      log.info("Cache warm-up skipped — another instance holds the lease");
      return;
    }
    try {
      historyCache.loadAll();
    } catch (Exception e) {
      log.warn("Cache warm-up failed — continuing with cold cache: {}", e.getMessage());
    }
    // Lease is not released: TTL prevents late-starting replicas from redundantly re-warming
    // a cache that was just fully loaded. It expires naturally after WARMUP_LEASE_TTL_MINUTES.
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPriceChange(PriceChangeEvent event) {
    priceCache.setPrice(event.productCode(), event.priceCents());
    historyCache.reload(event.productCode());
    log.debug("Cache updated: {} → {} cents", event.productCode(), event.priceCents());
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onPriceEvict(PriceEvictEvent event) {
    priceCache.evict(event.productCode());
    historyCache.evictHistory(event.productCode());
    log.debug("Cache evicted: {}", event.productCode());
  }
}
