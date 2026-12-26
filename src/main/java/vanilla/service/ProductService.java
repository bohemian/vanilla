package vanilla.service;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vanilla.cache.ProductPriceCacheService;
import vanilla.entity.Product;
import vanilla.messaging.PriceChangePublisher;
import vanilla.repository.ProductRepository;

@Service
public class ProductService {

  private final ProductRepository productRepository;
  private final Optional<ProductPriceCacheService> priceCache;
  private final Optional<PriceChangePublisher> priceChangePublisher;

  public ProductService(
      ProductRepository productRepository,
      Optional<ProductPriceCacheService> priceCache,
      Optional<PriceChangePublisher> priceChangePublisher) {
    this.productRepository = productRepository;
    this.priceCache = priceCache;
    this.priceChangePublisher = priceChangePublisher;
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
    priceCache.ifPresent(c -> c.setPrice(code, priceCents));
    priceChangePublisher.ifPresent(p -> p.publish(code, priceCents));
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
      priceCache.ifPresent(c -> c.setPrice(code, priceCents));
      priceChangePublisher.ifPresent(p -> p.publish(code, priceCents));
    }
    return updated;
  }

  @Transactional
  public boolean deleteProduct(String code) {
    productRepository.deleteHistoryByProductCode(code);
    boolean deleted = productRepository.deleteByCodeNative(code) > 0;
    if (deleted) {
      priceCache.ifPresent(c -> c.evict(code));
    }
    return deleted;
  }
}
