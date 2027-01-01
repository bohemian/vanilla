package vanilla.lease;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.stereotype.Component;

/**
 * AOP aspect that backs {@link CacheLease}.
 *
 * <p>Acquires the named lease before the method executes and releases it in a {@code finally}
 * block. Because {@code @TransactionalEventListener(AFTER_COMMIT)} fires synchronously in the same
 * thread before control unwinds through the advice, releasing in {@code finally} correctly covers
 * any post-commit cache writes triggered by the method.
 *
 * <p>If no {@link DistributedLease} bean is present (Valkey unconfigured) the advice is a no-op.
 *
 * <p>When the lease is held by another instance, the calling thread waits — blocking until either a
 * {@link LeaseReleasedEvent} for the same lease name is received <em>or</em> the retry interval
 * ({@value #RETRY_INTERVAL_SECONDS} s) elapses — then immediately retries. This ensures updates
 * queue up serially rather than silently dropping cache coordination.
 */
@Slf4j
@Aspect
@Component
public class CacheLeaseAspect {

  static final long RETRY_INTERVAL_SECONDS = 3;

  private static final ExpressionParser PARSER = new SpelExpressionParser();
  private static final ParameterNameDiscoverer NAME_DISCOVERER =
      new DefaultParameterNameDiscoverer();

  private final Optional<DistributedLease> lease;
  private final ApplicationEventPublisher eventPublisher;

  /** Waiters keyed by lease name; each latch is released by a {@link LeaseReleasedEvent}. */
  private final ConcurrentHashMap<String, List<CountDownLatch>> waiters = new ConcurrentHashMap<>();

  public CacheLeaseAspect(
      Optional<DistributedLease> lease, ApplicationEventPublisher eventPublisher) {
    this.lease = lease;
    this.eventPublisher = eventPublisher;
  }

  @Around("@annotation(cacheLease)")
  public Object around(ProceedingJoinPoint pjp, CacheLease cacheLease) throws Throwable {
    if (lease.isEmpty()) {
      return pjp.proceed();
    }

    String entityId = resolveEntityId(pjp, cacheLease.id());
    String leaseName = cacheLease.value() + ":" + entityId;

    acquireWithRetry(leaseName, Duration.ofSeconds(cacheLease.ttlSeconds()));
    try {
      return pjp.proceed();
    } finally {
      lease.get().release(leaseName);
      eventPublisher.publishEvent(new LeaseReleasedEvent(this, leaseName));
    }
  }

  /**
   * Blocks until the lease is acquired. On each failed attempt, registers a {@link CountDownLatch}
   * so that an incoming {@link LeaseReleasedEvent} can wake the thread immediately rather than
   * waiting out the full {@value #RETRY_INTERVAL_SECONDS}-second poll interval.
   */
  private void acquireWithRetry(String leaseName, Duration ttl) throws InterruptedException {
    while (!lease.get().tryAcquire(leaseName, ttl)) {
      log.debug("Cache lease contended for {} — queuing behind current holder", leaseName);
      CountDownLatch latch = new CountDownLatch(1);
      waiters.computeIfAbsent(leaseName, k -> new CopyOnWriteArrayList<>()).add(latch);
      try {
        latch.await(RETRY_INTERVAL_SECONDS, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw e;
      } finally {
        waiters.getOrDefault(leaseName, List.of()).remove(latch);
      }
    }
  }

  /** Signals all threads waiting on this lease to retry acquisition immediately. */
  @EventListener
  public void onLeaseReleased(LeaseReleasedEvent event) {
    List<CountDownLatch> latches = waiters.get(event.getLeaseName());
    if (latches != null) {
      latches.forEach(CountDownLatch::countDown);
    }
  }

  private static String resolveEntityId(ProceedingJoinPoint pjp, String spel) {
    if (!spel.isEmpty()) {
      Method method = ((MethodSignature) pjp.getSignature()).getMethod();
      MethodBasedEvaluationContext ctx =
          new MethodBasedEvaluationContext(null, method, pjp.getArgs(), NAME_DISCOVERER);
      Object value = PARSER.parseExpression(spel).getValue(ctx);
      return value != null ? value.toString() : "unknown";
    }
    Object[] args = pjp.getArgs();
    return args.length > 0 && args[0] != null ? args[0].toString() : "unknown";
  }
}
