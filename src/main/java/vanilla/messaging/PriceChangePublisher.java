package vanilla.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Publishes product price change events to SQS.
 *
 * <p>Active only when {@code app.messaging.sqs.queue-url} is configured. Failures are logged and
 * swallowed so callers are not affected by transient SQS unavailability.
 */
@Slf4j
public class PriceChangePublisher {

  private final SqsClient sqsClient;
  private final String queueUrl;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public PriceChangePublisher(SqsClient sqsClient, String queueUrl) {
    this.sqsClient = sqsClient;
    this.queueUrl = queueUrl;
  }

  public void publish(String productCode, int priceCents) {
    try {
      String body = objectMapper.writeValueAsString(new PriceChangeEvent(productCode, priceCents));
      sqsClient.sendMessage(
          SendMessageRequest.builder().queueUrl(queueUrl).messageBody(body).build());
      log.debug("Published price change: {} → {} cents", productCode, priceCents);
    } catch (JsonProcessingException e) {
      log.error("Failed to serialise price change event for '{}': {}", productCode, e.getMessage());
    } catch (Exception e) {
      log.error("Failed to publish price change event for '{}': {}", productCode, e.getMessage());
    }
  }
}
