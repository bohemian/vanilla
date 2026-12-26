package vanilla.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import vanilla.cache.ProductPriceCacheService;
import vanilla.messaging.PriceChangeEventHandler;

/**
 * Configures the Valkey/Redis connection when {@code app.cache.redis.host} is set.
 *
 * <p>When the property is absent (local dev without ElastiCache, OpenAPI doc generation, etc.) no
 * Redis beans are created and the application falls back to database reads for all price lookups.
 *
 * <p>In production set {@code APP_CACHE_REDIS_HOST} and optionally {@code APP_CACHE_REDIS_PORT}
 * (defaults to 6379) to point at the ElastiCache Valkey primary endpoint.
 */
@Slf4j
@Configuration
public class CacheConfig {

  @Bean
  @ConditionalOnProperty("app.cache.redis.host")
  public LettuceConnectionFactory redisConnectionFactory(
      @Value("${app.cache.redis.host}") String host,
      @Value("${app.cache.redis.port:6379}") int port) {
    log.info("Price cache: Valkey/Redis at {}:{}", host, port);
    RedisStandaloneConfiguration serverConfig = new RedisStandaloneConfiguration(host, port);
    LettuceClientConfiguration clientConfig =
        LettuceClientConfiguration.builder()
            .clientOptions(
                ClientOptions.builder()
                    .socketOptions(
                        SocketOptions.builder().connectTimeout(Duration.ofSeconds(2)).build())
                    .build())
            .commandTimeout(Duration.ofSeconds(2))
            .build();
    return new LettuceConnectionFactory(serverConfig, clientConfig);
  }

  @Bean
  @ConditionalOnProperty("app.cache.redis.host")
  public StringRedisTemplate stringRedisTemplate(LettuceConnectionFactory connectionFactory) {
    return new StringRedisTemplate(connectionFactory);
  }

  @Bean
  @ConditionalOnProperty("app.cache.redis.host")
  public ProductPriceCacheService productPriceCacheService(
      StringRedisTemplate stringRedisTemplate) {
    return new ProductPriceCacheService(stringRedisTemplate);
  }

  @Bean
  @ConditionalOnProperty("app.cache.redis.host")
  public PriceChangeEventHandler priceChangeEventHandler(
      ProductPriceCacheService productPriceCacheService) {
    return new PriceChangeEventHandler(productPriceCacheService);
  }
}
