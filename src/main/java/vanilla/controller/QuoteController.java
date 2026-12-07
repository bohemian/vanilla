package vanilla.controller;

import jakarta.validation.Valid;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vanilla.dto.Quote;
import vanilla.dto.QuoteParams;
import vanilla.idempotency.IdempotencyStore;
import vanilla.service.QuoteService;

@RestController
@RequestMapping("/v1")
public class QuoteController {

  private final QuoteService quoteService;
  private final IdempotencyStore idempotencyStore;

  public QuoteController(QuoteService quoteService, IdempotencyStore idempotencyStore) {
    this.quoteService = quoteService;
    this.idempotencyStore = idempotencyStore;
  }

  /**
   * Calculates a quote. Supports idempotency via the optional {@code Idempotency-Key} header:
   * replaying the same key returns the original response without recalculating.
   */
  @PostMapping(value = "/quote", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Quote> getQuote(
      @Valid @RequestBody QuoteParams params,
      @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
    if (idempotencyKey != null) {
      Optional<ResponseEntity<Quote>> cached =
          idempotencyStore.get("quote:" + idempotencyKey, Quote.class);
      if (cached.isPresent()) {
        return cached.get();
      }
    }
    Quote quote = quoteService.getQuote(params);
    ResponseEntity<Quote> response = ResponseEntity.ok(quote);
    if (idempotencyKey != null) {
      idempotencyStore.put("quote:" + idempotencyKey, response);
    }
    return response;
  }
}
