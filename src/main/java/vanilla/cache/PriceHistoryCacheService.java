package vanilla.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import vanilla.entity.ProductPriceHistory;
import vanilla.entity.ProductStatus;
import vanilla.repository.ProductPriceHistoryRepository;
import vanilla.repository.ProductRepository;

/**
 * Valkey cache for product price-history periods.
 *
 * <h3>Key layout</h3>
 *
 * <ul>
 *   <li>{@code price_history:<code>} — ZSet of <em>closed</em> periods; score = {@code ended_at}
 *       epoch-seconds (UTC), member = JSON {@code {"priceCents":…, "startedAt":"…",
 *       "endedAt":"…"}}. The sentinel open-ended row is never stored here.
 *   <li>{@code product:codes} — Set of every product code; used by Lua scripts to iterate all
 *       products without a full DB scan.
 *   <li>{@code status:<code>} — String holding the {@link ProductStatus} name (e.g. {@code ACTIVE},
 *       {@code DELETED}). Absent key is treated as {@code ACTIVE} by Lua scripts.
 * </ul>
 *
 * <p>All Valkey operations are best-effort: failures are logged and swallowed so callers fall back
 * to the database.
 */
@Slf4j
public class PriceHistoryCacheService extends AbstractCache {

  static final LocalDateTime SENTINEL = LocalDateTime.of(2111, 11, 11, 11, 11, 11);
  static final String PRODUCT_CODES_KEY = "product:codes";
  static final String STATUS_KEY_PREFIX = "status:";

  private final ProductPriceHistoryRepository historyRepository;
  private final ProductRepository productRepository;
  private final ObjectMapper objectMapper;

  public PriceHistoryCacheService(
      StringRedisTemplate template,
      ProductPriceHistoryRepository historyRepository,
      ProductRepository productRepository) {
    super(template);
    this.historyRepository = historyRepository;
    this.productRepository = productRepository;
    this.objectMapper =
        new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
  }

  @Override
  protected String keyPrefix() {
    return "price_history:";
  }

  /** Warm up the cache on startup: loads all closed periods, product codes, and statuses. */
  @PostConstruct
  public void loadAll() {
    productRepository
        .findAll()
        .forEach(
            p -> {
              addProductCode(p.getCode());
              cacheProductStatus(p.getCode(), p.getStatus());
            });
    historyRepository.findAllClosedPeriods(SENTINEL).forEach(this::addPeriodToZSet);
    log.info("Price history cache loaded.");
  }

  /**
   * Evicts and reloads all closed periods and status for {@code code} from the database. Also
   * ensures the code is present in {@code product:codes}.
   */
  public void reload(String code) {
    evict(code);
    addProductCode(code);
    productRepository.findByCode(code).ifPresent(p -> cacheProductStatus(code, p.getStatus()));
    historyRepository.findClosedPeriodsByCode(code, SENTINEL).forEach(this::addPeriodToZSet);
  }

  /** Removes price history, status, and code from their respective cache keys. */
  public void evictHistory(String code) {
    evict(code);
    removeProductCode(code);
    removeProductStatus(code);
  }

  /** Returns all raw JSON members of the {@code price_history:<code>} ZSet (for tests/Lua). */
  public Set<String> getRawHistory(String code) {
    try {
      return template().opsForZSet().range(keyPrefix() + code, 0, -1);
    } catch (Exception e) {
      log.warn("Cache ZSet read failed for '{}{}': {}", keyPrefix(), code, e.getMessage());
      return Set.of();
    }
  }

  /** Returns all members of {@code product:codes} (for tests/Lua). */
  public Set<String> getProductCodes() {
    try {
      return template().opsForSet().members(PRODUCT_CODES_KEY);
    } catch (Exception e) {
      log.warn("Cache Set read failed for '{}': {}", PRODUCT_CODES_KEY, e.getMessage());
      return Set.of();
    }
  }

  private void addPeriodToZSet(ProductPriceHistory h) {
    String code = h.getProduct() != null ? h.getProduct().getCode() : "unknown";
    LocalDateTime endedAt = h.getEndedAt();
    if (endedAt == null) {
      log.warn("Skipping price period for '{}': endedAt is null", code);
      return;
    }
    try {
      String json =
          objectMapper.writeValueAsString(
              new PricePeriod(h.getPriceCents(), h.getStartedAt(), endedAt));
      double score = endedAt.toEpochSecond(ZoneOffset.UTC);
      template().opsForZSet().add(keyPrefix() + code, json, score);
    } catch (JsonProcessingException e) {
      log.warn("Failed to serialize price period for '{}': {}", code, e.getMessage());
    } catch (Exception e) {
      log.warn("Cache ZSet write failed for '{}{}': {}", keyPrefix(), code, e.getMessage());
    }
  }

  private void cacheProductStatus(String code, ProductStatus status) {
    ProductStatus effective = status != null ? status : ProductStatus.ACTIVE;
    try {
      template().opsForValue().set(STATUS_KEY_PREFIX + code, effective.name());
    } catch (Exception e) {
      log.warn("Failed to cache status for '{}': {}", code, e.getMessage());
    }
  }

  private void removeProductStatus(String code) {
    try {
      template().delete(STATUS_KEY_PREFIX + code);
    } catch (Exception e) {
      log.warn("Failed to remove status key for '{}': {}", code, e.getMessage());
    }
  }

  private void addProductCode(String code) {
    try {
      template().opsForSet().add(PRODUCT_CODES_KEY, code);
    } catch (Exception e) {
      log.warn("Failed to add '{}' to {}: {}", code, PRODUCT_CODES_KEY, e.getMessage());
    }
  }

  private void removeProductCode(String code) {
    try {
      template().opsForSet().remove(PRODUCT_CODES_KEY, code);
    } catch (Exception e) {
      log.warn("Failed to remove '{}' from {}: {}", code, PRODUCT_CODES_KEY, e.getMessage());
    }
  }
}
