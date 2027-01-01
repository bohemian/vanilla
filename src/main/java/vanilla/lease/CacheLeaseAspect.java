package vanilla.lease;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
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
 * <p>If no {@link DistributedLease} bean is present (Valkey unconfigured) the advice is a no-op. If
 * the lease cannot be acquired the method still runs — the lease is advisory.
 */
@Slf4j
@Aspect
@Component
public class CacheLeaseAspect {

  private static final ExpressionParser PARSER = new SpelExpressionParser();
  private static final ParameterNameDiscoverer NAME_DISCOVERER =
      new DefaultParameterNameDiscoverer();

  private final Optional<DistributedLease> lease;

  public CacheLeaseAspect(Optional<DistributedLease> lease) {
    this.lease = lease;
  }

  @Around("@annotation(cacheLease)")
  public Object around(ProceedingJoinPoint pjp, CacheLease cacheLease) throws Throwable {
    if (lease.isEmpty()) {
      return pjp.proceed();
    }

    String entityId = resolveEntityId(pjp, cacheLease.id());
    String leaseName = cacheLease.value() + ":" + entityId;
    boolean acquired =
        lease.get().tryAcquire(leaseName, Duration.ofSeconds(cacheLease.ttlSeconds()));
    if (!acquired) {
      log.debug("Cache lease not acquired for {} — proceeding without coordination", leaseName);
    }
    try {
      return pjp.proceed();
    } finally {
      if (acquired) {
        lease.get().release(leaseName);
      }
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
