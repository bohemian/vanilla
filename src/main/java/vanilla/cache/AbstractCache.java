package vanilla.cache;

import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Base class for Valkey-backed caches.
 *
 * <p>Subclasses declare the key namespace via {@link #keyPrefix()} and add typed accessors that
 * delegate to {@link #getRaw}/{@link #setRaw}/{@link #evict}. All cache operations are best-effort:
 * failures are logged and swallowed so callers can fall back to the database.
 *
 * <h3>Adding a new cache</h3>
 *
 * <pre>{@code
 * public class MyCache extends AbstractCache {
 *   public MyCache(StringRedisTemplate cache) { super(cache); }
 *
 *   @Override protected String keyPrefix() { return "my:"; }
 *
 *   public Optional<String> get(String key)   { return getRaw(key); }
 *   public void set(String key, String value) { setRaw(key, value); }
 *   public void remove(String key)            { evict(key); }
 * }
 * }</pre>
 *
 * Register the subclass as a {@code @Bean} in a {@code @ConditionalOnProperty}
 * {@code @Configuration} to keep it inactive when Valkey is unconfigured.
 */
@Slf4j
public abstract class AbstractCache {

  private final StringRedisTemplate cache;

  protected AbstractCache(StringRedisTemplate cache) {
    this.cache = cache;
  }

  /** Namespace prefix applied to every key, e.g. {@code "price:"}. */
  protected abstract String keyPrefix();

  protected Optional<String> getRaw(String key) {
    try {
      return Optional.ofNullable(cache.opsForValue().get(keyPrefix() + key));
    } catch (Exception e) {
      log.warn("Cache read failed for '{}{}': {}", keyPrefix(), key, e.getMessage());
      return Optional.empty();
    }
  }

  protected void setRaw(String key, String value) {
    try {
      cache.opsForValue().set(keyPrefix() + key, value);
    } catch (Exception e) {
      log.warn("Cache write failed for '{}{}': {}", keyPrefix(), key, e.getMessage());
    }
  }

  protected void evict(String key) {
    try {
      cache.delete(keyPrefix() + key);
    } catch (Exception e) {
      log.warn("Cache eviction failed for '{}{}': {}", keyPrefix(), key, e.getMessage());
    }
  }

  /** Exposes the underlying template for subclasses that need ZSet, Set, or other Redis ops. */
  protected StringRedisTemplate template() {
    return cache;
  }
}
