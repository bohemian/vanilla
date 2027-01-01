package vanilla.cache;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import vanilla.lease.DistributedLease;

/**
 * {@link DistributedLease} implementation backed by Valkey.
 *
 * <p>Acquire uses {@code SET NX PX} — atomic, so exactly one instance wins the race. Release uses a
 * Lua compare-and-delete so an instance can never accidentally release a lease it no longer holds.
 *
 * <p>Registered as a {@code @Bean} by {@link vanilla.config.CacheConfig}; only active when {@code
 * app.cache.valkey.host} is set.
 */
@Slf4j
public class ValkeyLease extends AbstractCache implements DistributedLease {

  /** Unique identity for this JVM instance. Stable for the process lifetime. */
  private static final String INSTANCE_ID = UUID.randomUUID().toString();

  /** Atomically deletes the key only if its value matches this instance's ID. */
  private static final RedisScript<Long> RELEASE_SCRIPT =
      RedisScript.of(
          "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end",
          Long.class);

  public ValkeyLease(StringRedisTemplate template) {
    super(template);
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
    } catch (Exception e) {
      log.warn("Lease release failed for '{}': {} — will expire via TTL", name, e.getMessage());
    }
  }
}
