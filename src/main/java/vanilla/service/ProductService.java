package vanilla.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
  private final ApplicationEventPublisher eventPublisher;
  private final Optional<MessagePublisher> messagePublisher;

  public ProductService(
      ProductRepository productRepository,
      Optional<ProductPriceCacheService> priceCache,
      Optional<PriceHistoryCacheService> priceHistoryCache,
      ApplicationEventPublisher eventPublisher,
      Optional<MessagePublisher> messagePublisher) {
    this.productRepository = productRepository;
    this.priceCache = priceCache;
    this.priceHistoryCache = priceHistoryCache;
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

  /**
   * Returns products whose current price is at least {@code minDiscountPercent}% below the highest
   * price recorded for them in the six months preceding {@code before}.
   */
  @Transactional(readOnly = true)
  public List<DiscountedProduct> getDiscountedProducts(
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
