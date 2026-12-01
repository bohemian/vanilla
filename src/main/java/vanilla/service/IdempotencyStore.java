package vanilla.service;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

/**
 * In-memory idempotency store for POST endpoints. Clients supply an {@code Idempotency-Key} header;
 * the same key always returns the original response without re-executing the request.
 *
 * <p>Keys are namespaced per endpoint (e.g. {@code "products:<uuid>"}) to prevent cross-endpoint
 * collisions. The underlying map is a {@link ConcurrentHashMap}; {@code putIfAbsent} ensures the
 * first response written for a key is the one that persists under concurrent requests.
 *
 * <p><b>Note:</b> this store is local to a single process. Multi-replica deployments must replace
 * it with a shared store (e.g. Redis) so idempotency keys are visible across all instances.
 */
@Service
public class IdempotencyStore {

  private final ConcurrentHashMap<String, ResponseEntity<?>> store = new ConcurrentHashMap<>();

  @SuppressWarnings("unchecked")
  public <T> Optional<ResponseEntity<T>> get(String key) {
    return Optional.ofNullable((ResponseEntity<T>) store.get(key));
  }

  /** Stores {@code response} under {@code key} only if the key is not already present (atomic). */
  public void put(String key, ResponseEntity<?> response) {
    store.putIfAbsent(key, response);
  }
}
