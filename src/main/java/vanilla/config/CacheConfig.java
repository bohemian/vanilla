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
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import vanilla.cache.DiscountedProductsLuaScript;
import vanilla.cache.PriceHistoryCacheService;
import vanilla.cache.ProductPriceCacheService;
import vanilla.cache.ValkeyLease;
import vanilla.lease.DistributedLease;
import vanilla.messaging.PriceChangeEventHandler;
import vanilla.repository.ProductPriceHistoryRepository;
import vanilla.repository.ProductRepository;

/**
 * Configures the Valkey connection when {@code app.cache.valkey.host} is set.
 *
 * <p>When the property is absent (local dev without ElastiCache, OpenAPI doc generation, etc.) no
 * cache beans are created and the application falls back to database reads for all price lookups.
 *
 * <p>In production set {@code APP_CACHE_VALKEY_HOST} and optionally {@code APP_CACHE_VALKEY_PORT}
 * (defaults to 6379) to point at the ElastiCache Valkey primary endpoint.
 */
@Slf4j
@Configuration
public class CacheConfig {

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public LettuceConnectionFactory cacheConnectionFactory(
      @Value("${app.cache.valkey.host}") String host,
      @Value("${app.cache.valkey.port:6379}") int port) {
    log.info("Price cache: Valkey at {}:{}", host, port);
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
  @ConditionalOnProperty("app.cache.valkey.host")
  public StringRedisTemplate stringCacheTemplate(LettuceConnectionFactory connectionFactory) {
    return new StringRedisTemplate(connectionFactory);
  }

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public ProductPriceCacheService productPriceCacheService(
      StringRedisTemplate stringCacheTemplate) {
    return new ProductPriceCacheService(stringCacheTemplate);
  }

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public PriceHistoryCacheService priceHistoryCacheService(
      StringRedisTemplate stringCacheTemplate,
      ProductPriceHistoryRepository historyRepository,
      ProductRepository productRepository) {
    return new PriceHistoryCacheService(stringCacheTemplate, historyRepository, productRepository);
  }

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public RedisMessageListenerContainer leaseListenerContainer(
      LettuceConnectionFactory cacheConnectionFactory) {
    RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    container.setConnectionFactory(cacheConnectionFactory);
    return container;
  }

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public DistributedLease distributedLease(
      StringRedisTemplate stringCacheTemplate,
      RedisMessageListenerContainer leaseListenerContainer) {
    return new ValkeyLease(stringCacheTemplate, leaseListenerContainer);
  }

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public DiscountedProductsLuaScript discountedProductsLuaScript(
      StringRedisTemplate stringCacheTemplate, ProductRepository productRepository) {
    return new DiscountedProductsLuaScript(stringCacheTemplate, productRepository);
  }

  @Bean
  @ConditionalOnProperty("app.cache.valkey.host")
  public PriceChangeEventHandler priceChangeEventHandler(
      ProductPriceCacheService productPriceCacheService,
      PriceHistoryCacheService priceHistoryCacheService,
      DistributedLease distributedLease) {
    return new PriceChangeEventHandler(
        productPriceCacheService, priceHistoryCacheService, distributedLease);
  }
}
