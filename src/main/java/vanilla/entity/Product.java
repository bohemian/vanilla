package vanilla.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.util.List;
import lombok.Data;

@Data
@Entity
public class Product {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private int id;

  private String code;
  private String name;
  private int priceCents;

  @Enumerated(EnumType.STRING)
  private ProductStatus status = ProductStatus.ACTIVE;

  @ManyToMany
  @JoinTable(
      name = "product_product_category",
      joinColumns = @JoinColumn(name = "product_id"),
      inverseJoinColumns = @JoinColumn(name = "product_category_id"))
  private List<ProductCategory> categories;

  @JsonIgnore
  @OneToMany
  @JoinColumn(name = "product_id")
  private List<ProductPriceHistory> priceHistory;
}
