package vanilla.cache;

import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Thin Redis cache for product prices.
 *
 * <p>Stores {@code price:{code} → priceCents} as plain strings. Active only when {@code
 * app.cache.redis.host} is configured — created as a bean by {@link vanilla.config.CacheConfig}.
 * Cache operations are best-effort: Redis failures are logged and swallowed so the caller can fall
 * back to the database.
 */
@Slf4j
public class ProductPriceCacheService {

  private static final String KEY_PREFIX = "price:";

  private final StringRedisTemplate redis;

  public ProductPriceCacheService(StringRedisTemplate redis) {
    this.redis = redis;
  }

  public Optional<Integer> getPrice(String productCode) {
    try {
      String value = redis.opsForValue().get(KEY_PREFIX + productCode);
      return value == null ? Optional.empty() : Optional.of(Integer.parseInt(value));
    } catch (Exception e) {
      log.warn("Cache read failed for '{}': {}", productCode, e.getMessage());
      return Optional.empty();
    }
  }

  public void setPrice(String productCode, int priceCents) {
    try {
      redis.opsForValue().set(KEY_PREFIX + productCode, String.valueOf(priceCents));
    } catch (Exception e) {
      log.warn("Cache write failed for '{}': {}", productCode, e.getMessage());
    }
  }

  public void evict(String productCode) {
    try {
      redis.delete(KEY_PREFIX + productCode);
    } catch (Exception e) {
      log.warn("Cache eviction failed for '{}': {}", productCode, e.getMessage());
    }
  }
}
