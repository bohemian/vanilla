package vanilla.repository;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vanilla.entity.ProductPriceHistory;

@Repository
public interface ProductPriceHistoryRepository extends JpaRepository<ProductPriceHistory, Integer> {

  /** Returns all closed periods (non-sentinel ended_at) for a single product code. */
  @Query(
      "SELECT h FROM ProductPriceHistory h"
          + " WHERE h.product.code = :code AND h.endedAt <> :sentinel")
  List<ProductPriceHistory> findClosedPeriodsByCode(
      @Param("code") String code, @Param("sentinel") LocalDateTime sentinel);

  /** Returns all closed periods across every product — used for the initial cache warm-up. */
  @Query("SELECT h FROM ProductPriceHistory h WHERE h.endedAt <> :sentinel")
  List<ProductPriceHistory> findAllClosedPeriods(@Param("sentinel") LocalDateTime sentinel);
}
