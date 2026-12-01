package vanilla.idempotency;

import java.util.Optional;
import org.springframework.http.ResponseEntity;

/**
 * Durable idempotency store for POST endpoints.
 *
 * <p>Clients supply an {@code Idempotency-Key: <UUID>} header on any mutating POST request.
 * Identical keys always return the original response without re-executing the request, so retries
 * and duplicate deliveries are safe.
 *
 * <p>Keys are namespaced per endpoint (e.g. {@code "products:<uuid>"}) to prevent cross-endpoint
 * collisions.
 *
 * <p>Implementations:
 *
 * <ul>
 *   <li>{@link InMemoryIdempotencyStore} — default; local to one process, suitable for local dev
 *       and single-replica deployments.
 *   <li>{@link DynamoDbIdempotencyStore} — shared across all pods; enabled by setting {@code
 *       app.idempotency.dynamodb.table-name} (or env var {@code
 *       APP_IDEMPOTENCY_DYNAMODB_TABLE_NAME}).
 * </ul>
 */
public interface IdempotencyStore {

  /**
   * Returns a previously stored response for {@code key}, or empty if not seen before.
   *
   * @param key namespaced idempotency key, e.g. {@code "products:<uuid>"}
   * @param bodyType the expected response body class, used by implementations that persist to
   *     external stores and need to deserialise the body back from JSON
   */
  <T> Optional<ResponseEntity<T>> get(String key, Class<T> bodyType);

  /**
   * Stores {@code response} under {@code key}. Implementations must be atomic: if two requests
   * race, the first stored response wins and the second write is silently discarded.
   */
  void put(String key, ResponseEntity<?> response);
}
