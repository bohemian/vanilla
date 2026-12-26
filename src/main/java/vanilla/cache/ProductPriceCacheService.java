package vanilla.cache;

import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Valkey/ElastiCache price cache. Keys: {@code price:{productCode}} → priceCents as a string. */
public class ProductPriceCacheService extends AbstractRedisCache {

  public ProductPriceCacheService(StringRedisTemplate redis) {
    super(redis);
  }

  @Override
  protected String keyPrefix() {
    return "price:";
  }

  public Optional<Integer> getPrice(String productCode) {
    return getRaw(productCode).map(Integer::parseInt);
  }

  public void setPrice(String productCode, int priceCents) {
    setRaw(productCode, String.valueOf(priceCents));
  }

  @Override
  public void evict(String productCode) {
    super.evict(productCode);
  }
}
