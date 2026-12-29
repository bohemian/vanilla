package vanilla.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@Entity
@Table(name = "product_price_history")
public class ProductPriceHistory {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private int id;

  @ManyToOne
  @JoinColumn(name = "product_id")
  private Product product;

  private int priceCents;
  private LocalDateTime startedAt;
  private LocalDateTime endedAt;
}
