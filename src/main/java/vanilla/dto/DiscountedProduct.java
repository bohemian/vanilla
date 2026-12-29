package vanilla.dto;

public record DiscountedProduct(
    String code, String name, int currentPriceCents, int peakPriceCents, int discountPercent) {}
