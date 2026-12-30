package vanilla.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vanilla.dto.DiscountedProduct;
import vanilla.dto.ProductPrice;
import vanilla.entity.Product;
import vanilla.idempotency.IdempotencyStore;
import vanilla.service.ExchangeRateService;
import vanilla.service.ProductService;

@Validated
@RestController
@RequestMapping("/v1")
public class ProductController {

  private final ProductService productService;
  private final ExchangeRateService exchangeRateService;
  private final IdempotencyStore idempotencyStore;

  public ProductController(
      ProductService productService,
      ExchangeRateService exchangeRateService,
      IdempotencyStore idempotencyStore) {
    this.productService = productService;
    this.exchangeRateService = exchangeRateService;
    this.idempotencyStore = idempotencyStore;
  }

  /**
   * Returns products that are currently discounted relative to their peak price in the six months
   * before {@code before} (defaults to now). A product qualifies when its current price is at least
   * {@code minDiscountPercent}% below that peak. Results are ordered by discount descending.
   *
   * <p>{@code statuses} filters by product status (e.g. {@code ACTIVE}, {@code DELETED}). Pass
   * multiple values as repeated query params: {@code ?statuses=ACTIVE&statuses=PENDING}. Omit to
   * default to {@code ACTIVE} only.
   */
  @GetMapping("/products/discounted")
  public List<DiscountedProduct> getDiscountedProducts(
      @RequestParam(defaultValue = "10") @Min(0) int minDiscountPercent,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
          LocalDateTime before,
      @RequestParam(required = false, defaultValue = "") List<String> statuses) {
    return productService.getDiscountedProducts(
        minDiscountPercent, before != null ? before : LocalDateTime.now(), statuses);
  }

  @GetMapping("/products")
  public List<String> getProductCodes(@RequestParam @Min(0) int maxPriceCents) {
    return productService.getActiveProductCodes(maxPriceCents);
  }

  @GetMapping("/products/{code}")
  public Optional<Product> getProductByCode(@PathVariable String code) {
    return productService.getByCode(code);
  }

  /**
   * Creates a product. Supports idempotency via the optional {@code Idempotency-Key} header:
   * replaying the same key returns the original 201 response without re-executing the creation.
   */
  @PostMapping("/products")
  public ResponseEntity<Product> createProduct(
      @Valid @RequestBody ProductRequest request,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    if (idempotencyKey != null) {
      Optional<ResponseEntity<Product>> cached =
          idempotencyStore.get("products:" + idempotencyKey, Product.class);
      if (cached.isPresent()) {
        return cached.get();
      }
    }
    if (productService.getByCode(request.code()).isPresent()) {
      return ResponseEntity.status(HttpStatus.CONFLICT).build();
    }
    Product created =
        productService.createProduct(request.code(), request.name(), request.priceCents());
    URI location = URI.create("/v1/products/" + created.getCode());
    ResponseEntity<Product> response = ResponseEntity.created(location).body(created);
    if (idempotencyKey != null) {
      idempotencyStore.put("products:" + idempotencyKey, response);
    }
    return response;
  }

  @PutMapping("/products/{code}")
  public ResponseEntity<Product> updateProduct(
      @PathVariable String code, @Valid @RequestBody ProductUpdateRequest request) {
    return productService
        .updateProduct(code, request.name(), request.priceCents())
        .map(ResponseEntity::ok)
        .orElse(ResponseEntity.notFound().build());
  }

  @DeleteMapping("/products/{code}")
  public ResponseEntity<Void> deleteProduct(@PathVariable String code) {
    return productService.deleteProduct(code)
        ? ResponseEntity.noContent().build()
        : ResponseEntity.notFound().build();
  }

  /**
   * Returns the product's price converted to the requested currency using live exchange rates from
   * Frankfurter (api.frankfurter.app). The circuit breaker falls back to USD when the upstream
   * service is unavailable; {@code conversionAvailable: false} in the response signals that
   * fallback is active.
   */
  @GetMapping("/products/{code}/price")
  public ResponseEntity<ProductPrice> getProductPrice(
      @PathVariable String code, @RequestParam(defaultValue = "USD") String currency) {
    return productService
        .getByCode(code)
        .map(p -> ResponseEntity.ok(exchangeRateService.convertPrice(p, currency)))
        .orElse(ResponseEntity.notFound().build());
  }
}
