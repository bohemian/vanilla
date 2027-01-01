package vanilla.lease

import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.reflect.MethodSignature
import spock.lang.Specification

/**
 * Unit tests for {@link CacheLeaseAspect}.
 *
 * Calls the advice method directly — no Spring context needed. A mock {@link ProceedingJoinPoint}
 * supplies the method metadata; the real {@link CacheLease} annotation is read from the companion
 * {@link CacheLeaseTarget} Java class via reflection so annotation parsing is exercised end-to-end.
 * Using a Java class ensures {@link org.springframework.core.DefaultParameterNameDiscoverer} can
 * resolve parameter names from the bytecode debug table (needed for SpEL {@code #name} tests).
 */
class CacheLeaseAspectSpec extends Specification {

    DistributedLease lease = Mock()
    CacheLeaseAspect aspect = new CacheLeaseAspect(Optional.of(lease))

    // ── helpers ──────────────────────────────────────────────────────────────

    private static CacheLease annotation(String method, Class... params) {
        CacheLeaseTarget.getDeclaredMethod(method, params).getAnnotation(CacheLease)
    }

    private ProceedingJoinPoint joinPoint(String method, Object... args) {
        def m = CacheLeaseTarget.getDeclaredMethod(method, args.collect { it.class } as Class[])
        def sig = Stub(MethodSignature) { getMethod() >> m }
        Stub(ProceedingJoinPoint) {
            getSignature() >> sig
            getArgs() >> args
            proceed() >> null
        }
    }

    private ProceedingJoinPoint throwingJoinPoint(String method, Object... args) {
        def m = CacheLeaseTarget.getDeclaredMethod(method, args.collect { it.class } as Class[])
        def sig = Stub(MethodSignature) { getMethod() >> m }
        Stub(ProceedingJoinPoint) {
            getSignature() >> sig
            getArgs() >> args
            proceed() >> { throw new RuntimeException("boom") }
        }
    }

    // ── tests ─────────────────────────────────────────────────────────────────

    def "acquires and releases lease using first argument as entity id"() {
        when:
        aspect.around(joinPoint("run", "W1"), annotation("run", String))

        then:
        1 * lease.tryAcquire("widget:W1", _) >> true
        1 * lease.release("widget:W1")
    }

    def "method still executes when lease cannot be acquired"() {
        when:
        aspect.around(joinPoint("run", "W1"), annotation("run", String))

        then:
        1 * lease.tryAcquire(_, _) >> false
        noExceptionThrown()
        0 * lease.release(_)
    }

    def "resolves entity id via SpEL expression"() {
        when:
        aspect.around(joinPoint("runNamed", "W2"), annotation("runNamed", String))

        then:
        1 * lease.tryAcquire("widget:W2", _) >> true
        1 * lease.release("widget:W2")
    }

    def "releases lease even when the annotated method throws"() {
        when:
        aspect.around(throwingJoinPoint("runAndThrow", "W1"), annotation("runAndThrow", String))

        then:
        1 * lease.tryAcquire(_, _) >> true
        thrown(RuntimeException)
        1 * lease.release("widget:W1")
    }

    def "is a no-op when no DistributedLease bean is present"() {
        given:
        def noLease = new CacheLeaseAspect(Optional.empty())

        when:
        noLease.around(joinPoint("run", "W1"), annotation("run", String))

        then:
        0 * lease._
    }
}
