package vanilla.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import vanilla.idempotency.DynamoDbIdempotencyStore;
import vanilla.idempotency.IdempotencyStore;
import vanilla.idempotency.InMemoryIdempotencyStore;

/**
 * Wires the active {@link IdempotencyStore} implementation.
 *
 * <p>When {@code app.idempotency.dynamodb.table-name} is set (env var: {@code
 * APP_IDEMPOTENCY_DYNAMODB_TABLE_NAME}), a {@link DynamoDbIdempotencyStore} is created. The
 * DynamoDB client is configured from the standard AWS credential/region provider chain ({@code
 * AWS_REGION}, instance profile, IRSA, etc.) — no additional configuration is required when running
 * on EKS with an IAM role for service accounts.
 *
 * <p>Otherwise an {@link InMemoryIdempotencyStore} is created as the default.
 */
@Slf4j
@Configuration
public class IdempotencyConfig {

  @Bean
  @ConditionalOnProperty("app.idempotency.dynamodb.table-name")
  public DynamoDbClient dynamoDbClient() {
    return DynamoDbClient.create();
  }

  @Bean
  @ConditionalOnProperty("app.idempotency.dynamodb.table-name")
  public IdempotencyStore dynamoDbIdempotencyStore(
      DynamoDbClient dynamoDbClient,
      @Value("${app.idempotency.dynamodb.table-name}") String tableName) {
    log.info("Idempotency store: DynamoDB table '{}'", tableName);
    return new DynamoDbIdempotencyStore(dynamoDbClient, tableName);
  }

  @Bean
  @ConditionalOnMissingBean(IdempotencyStore.class)
  public IdempotencyStore inMemoryIdempotencyStore() {
    log.warn(
        "Idempotency store: in-memory (single-process only). "
            + "Set APP_IDEMPOTENCY_DYNAMODB_TABLE_NAME for multi-replica durability.");
    return new InMemoryIdempotencyStore();
  }
}
