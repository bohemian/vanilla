package vanilla.cache;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Base class for versioned entity caches backed by Valkey.
 *
 * <h3>Key separation</h3>
 *
 * <ul>
 *   <li><b>Entity type</b> — owns the version pointer: {@code version:{entityType}:{entityId}}.
 *       E.g. {@code version:product:W1}.
 *   <li><b>Index name</b> — owns the data: {@code {indexName}:{entityId}.{version}}. E.g. {@code
 *       price_history:W1.&lt;uuid&gt;}. Multiple indexes can share a single entity version.
 * </ul>
 *
 * <h3>Consistency guarantee</h3>
 *
 * All indexes belonging to one update are written at the same version before the version pointer is
 * flipped. Readers always see a consistent snapshot — either fully old or fully new, never a mix
 * across indexes.
 *
 * <h3>Write protocols</h3>
 *
 * <p><b>Single index</b> — convenience method:
 *
 * <pre>{@code
 * put("price", "product", "W1", json);
 * }</pre>
 *
 * <p><b>Multiple indexes</b> — allocate one version, write all indexes, then commit:
 *
 * <pre>{@code
 * beginUpdate("product", "W1")
 *     .put("price",         priceJson)
 *     .put("price_history", historyJson)
 *     .commit();
 * }</pre>
 *
 * <h3>Read</h3>
 *
 * One Lua round trip: resolve the version pointer for the entity, then fetch the data at that
 * version from the named index.
 *
 * <pre>{@code
 * get("price_history", "product", "W1")  // → Optional<String>
 * }</pre>
 *
 * <h3>Extending</h3>
 *
 * <pre>{@code
 * public class ProductHistoryCache extends AbstractVersionedCache {
 *   public ProductHistoryCache(StringRedisTemplate t) { super(t); }
 *
 *   public Optional<List<PricePeriod>> get(String code) {
 *     return super.get("price_history", "product", code).map(this::deserialize);
 *   }
 *   public void put(String code, List<PricePeriod> periods) {
 *     super.put("price_history", "product", code, serialize(periods));
 *   }
 *   public void evict(String code) { super.evict("product", code); }
 * }
 * }</pre>
 *
 * Register the subclass as a {@code @Bean} in a {@code @ConditionalOnProperty}
 * {@code @Configuration} to keep it inactive when Valkey is unconfigured.
 */
@Slf4j
public abstract class AbstractVersionedCache {

  /**
   * TTL applied to every versioned data entry. Long enough that in-flight readers which resolved
   * the version pointer just before an eviction can still fetch the data. Superseded versions are
   * never re-read and expire silently.
   */
  private static final Duration DATA_TTL = Duration.ofHours(1);

  /**
   * Lua script: resolve the current version for an entity, then return the data stored at that
   * version in the named index. Single round trip; returns {@code null} on a cache miss.
   *
   * <ul>
   *   <li>ARGV[1] = indexName (e.g. {@code "price_history"})
   *   <li>ARGV[2] = entityType (e.g. {@code "product"})
   *   <li>ARGV[3] = entityId (e.g. {@code "W1"})
   * </ul>
   *
   * <p>Dynamic key construction via ARGV is intentional: the data key cannot be known until the
   * version is retrieved. This is safe for standalone Valkey (non-cluster).
   */
  private static final RedisScript<String> GET_SCRIPT =
      RedisScript.of(
          """
          local v = redis.call('get', 'version:' .. ARGV[2] .. ':' .. ARGV[3])
          if not v then return false end
          return redis.call('get', ARGV[1] .. ':' .. ARGV[3] .. '.' .. v)
          """,
          String.class);

  private final StringRedisTemplate template;

  protected AbstractVersionedCache(StringRedisTemplate template) {
    this.template = template;
  }

  /**
   * Returns the serialised data for {@code entityId} from {@code indexName}, resolved at the
   * current entity version. Returns empty on a cache miss or Valkey error.
   */
  protected Optional<String> get(String indexName, String entityType, String entityId) {
    try {
      return Optional.ofNullable(
          template.execute(GET_SCRIPT, List.of(), indexName, entityType, entityId));
    } catch (Exception e) {
      log.warn(
          "Versioned cache read failed for {} / {}:{}: {}",
          indexName,
          entityType,
          entityId,
          e.getMessage());
      return Optional.empty();
    }
  }

  /**
   * Convenience method for single-index updates. Equivalent to:
   *
   * <pre>{@code
   * beginUpdate(entityType, entityId).put(indexName, data).commit();
   * }</pre>
   */
  protected void put(String indexName, String entityType, String entityId, String data) {
    beginUpdate(entityType, entityId).put(indexName, data).commit();
  }

  /**
   * Begins a multi-index update. Allocates a new version; call {@link EntityUpdate#put} for each
   * index, then {@link EntityUpdate#commit} to flip the version pointer atomically.
   */
  protected EntityUpdate beginUpdate(String entityType, String entityId) {
    return new EntityUpdate(entityType, entityId, UUID.randomUUID().toString());
  }

  /**
   * Removes the version pointer for {@code entityId} of {@code entityType}. Subsequent reads across
   * all indexes for this entity return empty. Versioned data expires naturally via its TTL.
   */
  protected void evict(String entityType, String entityId) {
    try {
      template.delete(versionKey(entityType, entityId));
    } catch (Exception e) {
      log.warn(
          "Versioned cache eviction failed for {}:{}: {}", entityType, entityId, e.getMessage());
    }
  }

  // ── Internal helpers ────────────────────────────────────────────────────────

  private static String versionKey(String entityType, String entityId) {
    return "version:" + entityType + ":" + entityId;
  }

  private static String dataKey(String indexName, String entityId, String version) {
    return indexName + ":" + entityId + "." + version;
  }

  // ── EntityUpdate ────────────────────────────────────────────────────────────

  /**
   * Accumulates index writes for a single version before atomically committing the version pointer.
   * Obtain via {@link #beginUpdate}.
   */
  public final class EntityUpdate {

    private final String entityType;
    private final String entityId;
    private final String version;

    private EntityUpdate(String entityType, String entityId, String version) {
      this.entityType = entityType;
      this.entityId = entityId;
      this.version = version;
    }

    /**
     * Writes {@code data} to {@code indexName} at this update's version. Invisible to readers until
     * {@link #commit} is called.
     */
    public EntityUpdate put(String indexName, String data) {
      try {
        template.opsForValue().set(dataKey(indexName, entityId, version), data, DATA_TTL);
      } catch (Exception e) {
        log.warn(
            "Versioned cache index write failed for {} / {}:{}: {}",
            indexName,
            entityType,
            entityId,
            e.getMessage());
      }
      return this;
    }

    /**
     * Atomically flips the version pointer to this update's version, making all previously written
     * indexes visible to readers simultaneously.
     */
    public void commit() {
      try {
        template.opsForValue().set(versionKey(entityType, entityId), version);
      } catch (Exception e) {
        log.warn(
            "Versioned cache commit failed for {}:{}: {}", entityType, entityId, e.getMessage());
      }
    }
  }
}
