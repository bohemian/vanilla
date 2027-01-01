package vanilla.cache;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import vanilla.lease.DistributedLease;

/**
 * {@link DistributedLease} implementation backed by Valkey.
 *
 * <p>Acquire uses {@code SET NX PX} — atomic, so exactly one instance wins the race. Release uses a
 * Lua compare-and-delete so an instance can never accidentally release a lease it no longer holds,
 * then publishes to {@value #RELEASE_CHANNEL} so waiting callers across all pods are woken
 * immediately.
 *
 * <p>{@link #awaitRelease} subscribes to the pub/sub channel for the duration of the wait, using a
 * per-call {@link CountDownLatch} as a local blocking primitive. The actual cross-pod signal is the
 * Valkey pub/sub message; the latch only serves to park the current thread efficiently.
 *
 * <p>Registered as a {@code @Bean} by {@link vanilla.config.CacheConfig}; only active when {@code
 * app.cache.valkey.host} is set.
 */
@Slf4j
public class ValkeyLease extends AbstractCache implements DistributedLease {

  /** Valkey pub/sub channel on which release events are broadcast to all pods. */
  static final String RELEASE_CHANNEL = "lease:released";

  /** Unique identity for this JVM instance. Stable for the process lifetime. */
  private static final String INSTANCE_ID = UUID.randomUUID().toString();

  /** Atomically deletes the key only if its value matches this instance's ID. */
  private static final RedisScript<Long> RELEASE_SCRIPT =
      RedisScript.of(
          "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end",
          Long.class);

  private final RedisMessageListenerContainer listenerContainer;

  public ValkeyLease(
      StringRedisTemplate template, RedisMessageListenerContainer listenerContainer) {
    super(template);
    this.listenerContainer = listenerContainer;
  }

  @Override
  protected String keyPrefix() {
    return "lease:";
  }

  @Override
  public boolean tryAcquire(String name, Duration ttl) {
    try {
      Boolean acquired = template().opsForValue().setIfAbsent(keyPrefix() + name, INSTANCE_ID, ttl);
      return Boolean.TRUE.equals(acquired);
    } catch (Exception e) {
      log.warn("Lease acquire failed for '{}': {} — skipping guarded action", name, e.getMessage());
      return false;
    }
  }

  @Override
  public void release(String name) {
    try {
      template().execute(RELEASE_SCRIPT, List.of(keyPrefix() + name), INSTANCE_ID);
      template().convertAndSend(RELEASE_CHANNEL, name);
    } catch (Exception e) {
      log.warn("Lease release failed for '{}': {} — will expire via TTL", name, e.getMessage());
    }
  }

  /**
   * Blocks until a {@value #RELEASE_CHANNEL} pub/sub message arrives for {@code name} or {@code
   * timeout} elapses. The pub/sub subscription is registered just before waiting and removed
   * immediately after, keeping overhead minimal.
   */
  @Override
  public void awaitRelease(String name, Duration timeout) throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    ChannelTopic topic = new ChannelTopic(RELEASE_CHANNEL);
    MessageListener listener =
        (message, pattern) -> {
          byte[] body = message.getBody();
          if (body != null && name.equals(new String(body))) {
            latch.countDown();
          }
        };
    listenerContainer.addMessageListener(listener, topic);
    try {
      latch.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw e;
    } finally {
      listenerContainer.removeMessageListener(listener, topic);
    }
  }
}
