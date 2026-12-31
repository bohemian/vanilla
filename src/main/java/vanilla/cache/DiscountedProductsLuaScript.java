package vanilla.cache;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.annotation.Transactional;
import vanilla.dto.DiscountedProduct;
import vanilla.entity.Product;
import vanilla.repository.ProductRepository;

/**
 * Executes {@code lua/discounted_products.lua} on Valkey to find discounted products entirely from
 * the cache in a single roundtrip.
 *
 * <p>The script iterates {@code product:codes}, reads {@code price:<code>} for each product's
 * current price, and scans {@code price_history:<code>} ZSet scores within the 6-month window to
 * find the peak price. Products whose current price is at least {@code minDiscountPercent}% below
 * that peak are returned, sorted by discount descending.
 *
 * <p>Because the cache does not store product names, this service does one batched DB read to
 * enrich results with names after the Lua script returns.
 *
 * <p>Falls back to an empty list (never throws) so callers can degrade gracefully.
 */
@Slf4j
public class DiscountedProductsLuaScript {

  private final StringRedisTemplate template;
  private final ProductRepository productRepository;
  private final DefaultRedisScript<List> script;

  public DiscountedProductsLuaScript(
      StringRedisTemplate template, ProductRepository productRepository) {
    this.template = template;
    this.productRepository = productRepository;
    DefaultRedisScript<List> s = new DefaultRedisScript<>();
    s.setLocation(new ClassPathResource("lua/discounted_products.lua"));
    s.setResultType(List.class);
    this.script = s;
  }

  /** Convenience overload: defaults to {@code ACTIVE} status only. */
  public List<DiscountedProduct> findDiscounted(int minDiscountPercent, LocalDateTime before) {
    return findDiscounted(minDiscountPercent, before, Collections.emptyList());
  }

  /**
   * Returns products discounted by at least {@code minDiscountPercent}% relative to their peak
   * price in the six months before {@code before}, restricted to products whose status is in {@code
   * statuses}. An empty list defaults to {@code ACTIVE} only (handled in the Lua script).
   */
  @Transactional(readOnly = true)
  public List<DiscountedProduct> findDiscounted(
      int minDiscountPercent, LocalDateTime before, List<String> statuses) {
    long windowStart = before.minusMonths(6).toEpochSecond(ZoneOffset.UTC);
    String statusArg = statuses.isEmpty() ? "" : String.join(",", statuses);

    List<String> raw;
    try {
      @SuppressWarnings("unchecked")
      List<String> result =
          template.execute(
              script,
              Collections.emptyList(),
              String.valueOf(minDiscountPercent),
              String.valueOf(windowStart),
              statusArg);
      raw = result != null ? result : Collections.emptyList();
    } catch (Exception e) {
      log.error("Lua script execution failed: {}", e.getMessage());
      return Collections.emptyList();
    }

    if (raw.isEmpty()) {
      return Collections.emptyList();
    }
    if (raw.size() % 4 != 0) {
      log.warn("Unexpected Lua result size {}: {}", raw.size(), raw);
      return Collections.emptyList();
    }

    // Collect codes so we can batch-fetch names from DB in one query.
    List<String> codes = new ArrayList<>();
    for (int i = 0; i < raw.size(); i += 4) {
      codes.add(raw.get(i));
    }
    Map<String, String> nameByCode =
        productRepository.findAllByCodeIn(codes).stream()
            .collect(Collectors.toMap(Product::getCode, Product::getName));

    List<DiscountedProduct> results = new ArrayList<>();
    for (int i = 0; i < raw.size(); i += 4) {
      String code = raw.get(i);
      int currentPrice = Integer.parseInt(raw.get(i + 1));
      int peakPrice = Integer.parseInt(raw.get(i + 2));
      int discountPct = Integer.parseInt(raw.get(i + 3));
      results.add(
          new DiscountedProduct(
              code, nameByCode.getOrDefault(code, code), currentPrice, peakPrice, discountPct));
    }
    return results;
  }
}
