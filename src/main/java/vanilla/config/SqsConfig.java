package vanilla.config;

import java.net.URI;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.SqsClientBuilder;
import vanilla.cache.ProductPriceCacheService;
import vanilla.messaging.PriceChangeListener;
import vanilla.messaging.PriceChangePublisher;

/**
 * Wires SQS-backed price change eventing when {@code app.messaging.sqs.queue-url} is set.
 *
 * <p>When absent (local dev, OpenAPI doc generation) no SQS beans are created and price change
 * events are silently skipped.
 *
 * <p>Set {@code APP_MESSAGING_SQS_QUEUE_URL} in production to the ElastiCache-tier SQS queue URL.
 * The optional {@code APP_MESSAGING_SQS_ENDPOINT_OVERRIDE} is used by integration tests to point at
 * a LocalStack container instead of real AWS.
 */
@Slf4j
@Configuration
@ConditionalOnProperty("app.messaging.sqs.queue-url")
@EnableScheduling
public class SqsConfig {

  @Bean
  public SqsClient sqsClient(
      @Value("${app.messaging.sqs.region:us-east-1}") String region,
      @Value("${app.messaging.sqs.endpoint-override:}") String endpointOverride) {
    SqsClientBuilder builder = SqsClient.builder().region(Region.of(region));
    if (!endpointOverride.isEmpty()) {
      log.info("SQS: using endpoint override {} (LocalStack / test)", endpointOverride);
      builder
          .endpointOverride(URI.create(endpointOverride))
          .credentialsProvider(
              StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")));
    }
    return builder.build();
  }

  @Bean
  public PriceChangePublisher priceChangePublisher(
      SqsClient sqsClient, @Value("${app.messaging.sqs.queue-url}") String queueUrl) {
    log.info("Price change publisher: SQS queue {}", queueUrl);
    return new PriceChangePublisher(sqsClient, queueUrl);
  }

  @Bean
  @ConditionalOnProperty("app.cache.redis.host")
  public PriceChangeListener priceChangeListener(
      SqsClient sqsClient,
      @Value("${app.messaging.sqs.queue-url}") String queueUrl,
      ProductPriceCacheService priceCache) {
    log.info("Price change listener: polling SQS queue {}", queueUrl);
    return new PriceChangeListener(sqsClient, queueUrl, priceCache);
  }
}
