package vanilla.idempotency;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseEntity;

/**
 * In-process idempotency store backed by a {@link ConcurrentHashMap}.
 *
 * <p>Suitable for local development and single-replica deployments. In a multi-replica deployment
 * this store is <em>not</em> shared: two pods receiving requests with the same key will each
 * process independently. Use {@link DynamoDbIdempotencyStore} for multi-replica durability.
 *
 * <p>Activated when {@code app.idempotency.dynamodb.table-name} is <em>not</em> set.
 */
public class InMemoryIdempotencyStore implements IdempotencyStore {

  private final ConcurrentHashMap<String, ResponseEntity<?>> store = new ConcurrentHashMap<>();

  @Override
  @SuppressWarnings("unchecked")
  public <T> Optional<ResponseEntity<T>> get(String key, Class<T> bodyType) {
    return Optional.ofNullable((ResponseEntity<T>) store.get(key));
  }

  /**
   * {@inheritDoc}
   *
   * <p>Uses {@link ConcurrentHashMap#putIfAbsent} so the first write for a key wins under
   * concurrent requests within the same process.
   */
  @Override
  public void put(String key, ResponseEntity<?> response) {
    store.putIfAbsent(key, response);
  }
}
