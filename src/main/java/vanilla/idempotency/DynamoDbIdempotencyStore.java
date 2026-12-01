package vanilla.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

/**
 * DynamoDB-backed idempotency store for multi-replica deployments.
 *
 * <p>Each entry is stored as a DynamoDB item with the idempotency key as the partition key. A
 * conditional {@code attribute_not_exists} expression makes the first write atomic across pods: if
 * two replicas receive the same key simultaneously, only one write succeeds; the other receives
 * {@link ConditionalCheckFailedException}, which is silently discarded so both callers return the
 * stored response.
 *
 * <p>Items carry a {@code ttl} attribute (Unix seconds). Enable DynamoDB TTL on the table with
 * attribute name {@code ttl} to automatically purge expired entries.
 *
 * <h3>Required DynamoDB table schema</h3>
 *
 * <pre>
 * Partition key : idempotency_key  (String)
 * TTL attribute : ttl              (Number)
 * </pre>
 *
 * <h3>IAM permissions required by the pod's service account</h3>
 *
 * <pre>
 * dynamodb:GetItem
 * dynamodb:PutItem
 * </pre>
 *
 * <p>Activated when {@code app.idempotency.dynamodb.table-name} is set (env var: {@code
 * APP_IDEMPOTENCY_DYNAMODB_TABLE_NAME}).
 */
@Slf4j
public class DynamoDbIdempotencyStore implements IdempotencyStore {

  private static final long TTL_SECONDS = 24 * 60 * 60; // 24 hours
  private static final String ATTR_KEY = "idempotency_key";
  private static final String ATTR_STATUS = "status_code";
  private static final String ATTR_BODY = "body";
  private static final String ATTR_HEADERS = "headers";
  private static final String ATTR_TTL = "ttl";

  private final DynamoDbClient dynamoDb;
  private final String tableName;
  private final ObjectMapper objectMapper;

  public DynamoDbIdempotencyStore(DynamoDbClient dynamoDb, String tableName) {
    this.dynamoDb = dynamoDb;
    this.tableName = tableName;
    this.objectMapper = new ObjectMapper();
  }

  @Override
  public <T> Optional<ResponseEntity<T>> get(String key, Class<T> bodyType) {
    GetItemResponse response =
        dynamoDb.getItem(
            GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of(ATTR_KEY, AttributeValue.fromS(key)))
                .build());

    if (!response.hasItem() || response.item().isEmpty()) {
      return Optional.empty();
    }

    try {
      Map<String, AttributeValue> item = response.item();
      int statusCode = num(item, ATTR_STATUS);
      String bodyJson = str(item, ATTR_BODY);
      String headersJson = str(item, ATTR_HEADERS, "{}");

      T body = bodyJson.isEmpty() ? null : objectMapper.readValue(bodyJson, bodyType);
      Map<String, String> rawHeaders =
          objectMapper.readValue(headersJson, new TypeReference<Map<String, String>>() {});
      HttpHeaders httpHeaders = new HttpHeaders();
      rawHeaders.forEach(httpHeaders::set);

      return Optional.of(new ResponseEntity<>(body, httpHeaders, statusCode));
    } catch (JsonProcessingException e) {
      log.error("Failed to deserialise idempotency entry for key '{}': {}", key, e.getMessage());
      return Optional.empty();
    }
  }

  @Override
  public void put(String key, ResponseEntity<?> response) {
    try {
      String bodyJson =
          response.getBody() != null ? objectMapper.writeValueAsString(response.getBody()) : "";
      Map<String, String> rawHeaders = response.getHeaders().toSingleValueMap();
      String headersJson = objectMapper.writeValueAsString(rawHeaders);
      long ttl = System.currentTimeMillis() / 1000 + TTL_SECONDS;

      Map<String, AttributeValue> item = new HashMap<>();
      item.put(ATTR_KEY, AttributeValue.fromS(key));
      item.put(ATTR_STATUS, AttributeValue.fromN(String.valueOf(response.getStatusCode().value())));
      item.put(ATTR_BODY, AttributeValue.fromS(bodyJson));
      item.put(ATTR_HEADERS, AttributeValue.fromS(headersJson));
      item.put(ATTR_TTL, AttributeValue.fromN(String.valueOf(ttl)));

      dynamoDb.putItem(
          PutItemRequest.builder()
              .tableName(tableName)
              .item(item)
              // Atomic first-write-wins: if two pods race, one gets this exception — both are fine.
              .conditionExpression("attribute_not_exists(" + ATTR_KEY + ")")
              .build());

    } catch (ConditionalCheckFailedException e) {
      // Another pod stored this key first — the first response is already in the table.
      log.debug(
          "Idempotency key '{}' already stored by another pod; discarding duplicate write", key);
    } catch (JsonProcessingException e) {
      log.error("Failed to serialise idempotency entry for key '{}': {}", key, e.getMessage());
    }
  }

  private static String str(Map<String, AttributeValue> item, String attr) {
    return item.get(attr).s(); // safe: we are the sole writers; attr is always present
  }

  private static String str(Map<String, AttributeValue> item, String attr, String defaultValue) {
    AttributeValue av = item.get(attr);
    return av != null ? av.s() : defaultValue;
  }

  private static int num(Map<String, AttributeValue> item, String attr) {
    return Integer.parseInt(
        item.get(attr).n()); // safe: we are the sole writers; attr is always present
  }
}
