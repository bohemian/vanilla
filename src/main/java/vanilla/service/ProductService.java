package vanilla.service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vanilla.cache.DiscountedProductsLuaScript;
import vanilla.cache.PriceHistoryCacheService;
import vanilla.cache.ProductPriceCacheService;
import vanilla.dto.DiscountedProduct;
import vanilla.entity.Product;
import vanilla.messaging.MessagePublisher;
import vanilla.messaging.PriceChangeEvent;
import vanilla.messaging.PriceEvictEvent;
import vanilla.repository.ProductRepository;

@Service
public class ProductService {

  private final ProductRepository productRepository;
  private final Optional<ProductPriceCacheService> priceCache;
  private final Optional<PriceHistoryCacheService> priceHistoryCache;
  private final Optional<DiscountedProductsLuaScript> luaScript;
  private final ApplicationEventPublisher eventPublisher;
  private final Optional<MessagePublisher> messagePublisher;

  public ProductService(
      ProductRepository productRepository,
      Optional<ProductPriceCacheService> priceCache,
      Optional<PriceHistoryCacheService> priceHistoryCache,
      Optional<DiscountedProductsLuaScript> luaScript,
      ApplicationEventPublisher eventPublisher,
      Optional<MessagePublisher> messagePublisher) {
    this.productRepository = productRepository;
    this.priceCache = priceCache;
    this.priceHistoryCache = priceHistoryCache;
    this.luaScript = luaScript;
    this.eventPublisher = eventPublisher;
    this.messagePublisher = messagePublisher;
  }

  @Transactional(readOnly = true)
  public List<Product> getAllProducts() {
    return productRepository.findAll();
  }

  @Transactional(readOnly = true)
  public Optional<Product> getByCode(String code) {
    return productRepository.findByCode(code);
  }

  /**
   * Returns the price in cents for the given product code.
   *
   * <p>Checks the Valkey/ElastiCache price cache first; falls back to the database on a cache miss
   * and populates the cache for subsequent lookups.
   */
  @Transactional(readOnly = true)
  public Optional<Integer> getProductPrice(String code) {
    Optional<Integer> cached = priceCache.flatMap(c -> c.getPrice(code));
    if (cached.isPresent()) {
      return cached;
    }
    Optional<Integer> dbPrice = productRepository.findByCode(code).map(Product::getPriceCents);
    dbPrice.ifPresent(price -> priceCache.ifPresent(c -> c.setPrice(code, price)));
    return dbPrice;
  }

  @Transactional(readOnly = true)
  public List<String> getActiveProductCodes(int maxPriceCents) {
    return productRepository.findAll().stream()
        .filter(p -> p.getPriceCents() <= maxPriceCents)
        .map(Product::getCode)
        .collect(Collectors.toList());
  }

  @Transactional
  public Product createProduct(String code, String name, int priceCents) {
    Product product = new Product();
    product.setCode(code);
    product.setName(name);
    product.setPriceCents(priceCents);
    Product saved = productRepository.save(product);
    publishPriceChange(code, priceCents);
    priceHistoryCache.ifPresent(c -> c.reload(code));
    return saved;
  }

  @Transactional
  public Optional<Product> updateProduct(String code, String name, int priceCents) {
    Optional<Product> updated =
        productRepository
            .findByCode(code)
            .map(
                p -> {
                  p.setName(name);
                  p.setPriceCents(priceCents);
                  return productRepository.save(p);
                });
    if (updated.isPresent()) {
      publishPriceChange(code, priceCents);
      priceHistoryCache.ifPresent(c -> c.reload(code));
    }
    return updated;
  }

  /** Convenience overload: defaults to {@code ACTIVE} status only. */
  @Transactional(readOnly = true)
  public List<DiscountedProduct> getDiscountedProducts(
      int minDiscountPercent, LocalDateTime before) {
    return getDiscountedProducts(minDiscountPercent, before, Collections.emptyList());
  }

  /**
   * Returns discounted products using the Valkey Lua script when available, falling back to the
   * database query. The Lua path computes discounts entirely from the cache in one roundtrip; the
   * DB path is authoritative when Valkey is unconfigured or the cache is cold.
   *
   * <p>{@code statuses} is a whitelist of status values; empty defaults to {@code ACTIVE} only (Lua
   * script handles the default). The DB fallback does not apply the status filter.
   */
  @Transactional(readOnly = true)
  public List<DiscountedProduct> getDiscountedProducts(
      int minDiscountPercent, LocalDateTime before, List<String> statuses) {
    return luaScript
        .map(s -> s.findDiscounted(minDiscountPercent, before, statuses))
        .filter(r -> !r.isEmpty())
        .orElseGet(() -> getDiscountedProductsFromDb(minDiscountPercent, before));
  }

  /**
   * Returns discounted products directly from the database, bypassing the cache. Used as the
   * fallback when Valkey is unavailable or the Lua script returns no results.
   */
  @Transactional(readOnly = true)
  public List<DiscountedProduct> getDiscountedProductsFromDb(
      int minDiscountPercent, LocalDateTime before) {
    return productRepository.findDiscountedProducts(minDiscountPercent, before).stream()
        .map(
            v ->
                new DiscountedProduct(
                    v.getCode(),
                    v.getName(),
                    v.getCurrentPriceCents(),
                    v.getPeakPriceCents(),
                    v.getDiscountPercent()))
        .toList();
  }

  @Transactional
  public boolean deleteProduct(String code) {
    productRepository.deleteHistoryByProductCode(code);
    boolean deleted = productRepository.deleteByCodeNative(code) > 0;
    if (deleted) {
      eventPublisher.publishEvent(new PriceEvictEvent(code));
      priceHistoryCache.ifPresent(c -> c.evictHistory(code));
    }
    return deleted;
  }

  private void publishPriceChange(String code, int priceCents) {
    PriceChangeEvent event = new PriceChangeEvent(code, priceCents);
    eventPublisher.publishEvent(event);
    messagePublisher.ifPresent(p -> p.publish(event));
  }
}
