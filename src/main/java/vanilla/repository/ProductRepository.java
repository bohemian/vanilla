package vanilla.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vanilla.dto.DiscountedProductView;
import vanilla.entity.Product;

@Repository
public interface ProductRepository extends JpaRepository<Product, Integer> {
  Optional<Product> findByCode(String code);

  Product findByNameLikeIgnoreCase(String name);

  List<Product> findAllByCodeIn(Collection<String> codes);

  @Modifying
  @Query(
      value =
          "DELETE FROM product_price_history WHERE product_id = (SELECT id FROM product WHERE code = :code)",
      nativeQuery = true)
  void deleteHistoryByProductCode(@Param("code") String code);

  @Modifying
  @Query(value = "DELETE FROM product WHERE code = :code", nativeQuery = true)
  int deleteByCodeNative(@Param("code") String code);

  /**
   * Returns products whose current price is at least {@code minDiscountPercent}% below the highest
   * price recorded in the six months before {@code before}. The sentinel open-ended row (ended_at =
   * '2111-11-11') is excluded so only closed historical periods are considered.
   */
  @Query(
      value =
          """
          SELECT p.code,
                 p.name,
                 p.price_cents                                                        AS current_price_cents,
                 MAX(h.price_cents)                                                   AS peak_price_cents,
                 CAST(ROUND((MAX(h.price_cents) - p.price_cents) * 100.0
                      / MAX(h.price_cents)) AS INTEGER)                              AS discount_percent
            FROM product p
            JOIN product_price_history h ON h.product_id = p.id
           WHERE h.ended_at   != TIMESTAMP '2111-11-11 11:11:11'
             AND h.started_at  < CAST(:before AS TIMESTAMP)
             AND h.ended_at    > CAST(:before AS TIMESTAMP) - INTERVAL '6 months'
             AND h.price_cents > p.price_cents
           GROUP BY p.id, p.code, p.name, p.price_cents
          HAVING CAST(ROUND((MAX(h.price_cents) - p.price_cents) * 100.0
                      / MAX(h.price_cents)) AS INTEGER) >= :minDiscountPercent
           ORDER BY discount_percent DESC
          """,
      nativeQuery = true)
  List<DiscountedProductView> findDiscountedProducts(
      @Param("minDiscountPercent") int minDiscountPercent, @Param("before") LocalDateTime before);
}
