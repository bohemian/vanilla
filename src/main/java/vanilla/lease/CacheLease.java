package vanilla.lease;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Acquires a distributed lease on a specific entity before the annotated method executes and
 * releases it once the method (and any synchronous post-commit cache updates) completes.
 *
 * <p>Prevents concurrent cache updates to the same entity across replicas, ensuring that a
 * mid-flight multi-index write is not interleaved with another instance's update.
 *
 * <h3>Entity ID resolution</h3>
 *
 * The entity ID is resolved from the method arguments via a SpEL expression in {@link #id}. When
 * {@link #id} is empty the first argument is used as-is (via {@code toString()}).
 *
 * <h3>Examples</h3>
 *
 * <pre>{@code
 * // First argument is the entity ID:
 * @CacheLease("product")
 * public void updateProduct(String productId) { ... }
 *
 * // Explicit SpEL when the ID is not the first argument:
 * @CacheLease(value = "product", id = "#params.productId")
 * public void updateProduct(UpdateParams params) { ... }
 * }</pre>
 *
 * <p>If the lease cannot be acquired (another instance holds it) the method still executes — the
 * lease is advisory for cache coordination, not a hard mutual-exclusion guard.
 *
 * <p>Has no effect when Valkey is not configured (no {@link DistributedLease} bean present).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CacheLease {

  /** Entity type that identifies the version pointer, e.g. {@code "product"}. */
  String value();

  /**
   * SpEL expression resolving the entity ID from the method arguments, e.g. {@code "#productId"}.
   * Defaults to the first argument when empty.
   */
  String id() default "";

  /** Lease TTL in seconds. The lease auto-expires if the JVM crashes before release. */
  long ttlSeconds() default 30;
}
