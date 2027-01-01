package vanilla.lease

import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.reflect.MethodSignature
import org.springframework.context.ApplicationEventPublisher
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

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
    ApplicationEventPublisher publisher = Mock()
    CacheLeaseAspect aspect = new CacheLeaseAspect(Optional.of(lease), publisher)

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
        given:
        lease.tryAcquire("widget:W1", _) >> true

        when:
        aspect.around(joinPoint("run", "W1"), annotation("run", String))

        then:
        1 * lease.release("widget:W1")
        1 * publisher.publishEvent(_ as LeaseReleasedEvent)
    }

    def "queues behind current holder and proceeds once release event is received"() {
        given:
        // Lease is held at first; becomes free when the event fires
        def leaseFree = new java.util.concurrent.atomic.AtomicBoolean(false)
        lease.tryAcquire("widget:W1", _) >> { leaseFree.get() }

        when:
        def future = CompletableFuture.runAsync {
            aspect.around(joinPoint("run", "W1"), annotation("run", String))
        }
        // Allow async thread to block and register its wait latch
        Thread.sleep(200)
        leaseFree.set(true)
        aspect.onLeaseReleased(new LeaseReleasedEvent(aspect, "widget:W1"))
        // Timeout must exceed RETRY_INTERVAL_SECONDS in case the event fires before the
        // latch is registered (thread then falls back to the periodic timer)
        future.get(CacheLeaseAspect.RETRY_INTERVAL_SECONDS + 5, TimeUnit.SECONDS)

        then:
        // Completing without TimeoutException proves the retry succeeded
        noExceptionThrown()
    }

    def "resolves entity id via SpEL expression"() {
        given:
        lease.tryAcquire("widget:W2", _) >> true

        when:
        aspect.around(joinPoint("runNamed", "W2"), annotation("runNamed", String))

        then:
        1 * lease.release("widget:W2")
        1 * publisher.publishEvent(_ as LeaseReleasedEvent)
    }

    def "releases lease and publishes event even when the annotated method throws"() {
        given:
        lease.tryAcquire(_, _) >> true

        when:
        aspect.around(throwingJoinPoint("runAndThrow", "W1"), annotation("runAndThrow", String))

        then:
        thrown(RuntimeException)
        1 * lease.release("widget:W1")
        1 * publisher.publishEvent(_ as LeaseReleasedEvent)
    }

    def "is a no-op when no DistributedLease bean is present"() {
        given:
        def noLease = new CacheLeaseAspect(Optional.empty(), publisher)

        when:
        noLease.around(joinPoint("run", "W1"), annotation("run", String))

        then:
        0 * lease._
        0 * publisher._
    }
}
