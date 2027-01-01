package vanilla.lease;

import java.time.Duration;

/**
 * Distributed lease backed by a shared store (e.g. Valkey).
 *
 * <p>Use {@link #tryAcquire} to elect a single leader for a one-off action (e.g. cache warm-up,
 * scheduled batch job). The lease expires automatically after {@code ttl} so crashed instances
 * never hold it indefinitely.
 *
 * <h3>Adding a new lease use case</h3>
 *
 * <pre>{@code
 * if (lease.tryAcquire("my-job", Duration.ofMinutes(5))) {
 *     try { doWork(); }
 *     finally { lease.release("my-job"); }
 * }
 * }</pre>
 *
 * Each running JVM instance has a unique identity, so {@link #release} is safe to call even if
 * another instance has since re-acquired the same lease — it will be a no-op.
 */
public interface DistributedLease {

  /**
   * Attempts to acquire the named lease for {@code ttl}. Returns {@code true} if this instance is
   * now the holder; {@code false} if another instance already holds it. On store error returns
   * {@code false} (fail-closed) so the caller skips the guarded action rather than racing.
   */
  boolean tryAcquire(String name, Duration ttl);

  /**
   * Releases the lease only if held by this instance. Safe to call even when not held — it is a
   * no-op in that case. On store error the lease will expire naturally via its TTL.
   */
  void release(String name);
}
