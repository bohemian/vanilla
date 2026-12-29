package vanilla.dto;

/** Spring Data JPA projection for the discounted-products native query. */
public interface DiscountedProductView {
  String getCode();

  String getName();

  int getCurrentPriceCents();

  int getPeakPriceCents();

  int getDiscountPercent();
}
