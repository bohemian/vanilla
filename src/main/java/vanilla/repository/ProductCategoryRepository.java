package vanilla.repository;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vanilla.entity.ProductCategory;

@Repository
public interface ProductCategoryRepository extends JpaRepository<ProductCategory, Integer> {

  Optional<ProductCategory> findByName(String name);

  /**
   * Returns the category with the given id and all its descendants, using the {@code hierarchy}
   * prefix index for efficiency.
   *
   * <p>Pass {@code id = 1} to retrieve the full tree.
   */
  @Query(
      value =
          "select * from product_category where hierarchy = :prefix or hierarchy like :prefix || ',%'",
      nativeQuery = true)
  List<ProductCategory> findSubtree(@Param("prefix") String prefix);
}
