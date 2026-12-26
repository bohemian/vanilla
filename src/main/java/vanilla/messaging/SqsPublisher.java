package vanilla.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Generic SQS publisher. Serialises any object as JSON and sends it to the configured queue.
 *
 * <p>Failures are logged and swallowed so callers are not affected by transient SQS unavailability.
 */
@Slf4j
public class SqsPublisher {

  private final SqsClient sqsClient;
  private final String queueUrl;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public SqsPublisher(SqsClient sqsClient, String queueUrl) {
    this.sqsClient = sqsClient;
    this.queueUrl = queueUrl;
  }

  public void publish(Object event) {
    try {
      String body = objectMapper.writeValueAsString(event);
      sqsClient.sendMessage(
          SendMessageRequest.builder().queueUrl(queueUrl).messageBody(body).build());
      log.debug("Published {} to SQS", event.getClass().getSimpleName());
    } catch (JsonProcessingException e) {
      log.error(
          "Failed to serialise {} for SQS: {}", event.getClass().getSimpleName(), e.getMessage());
    } catch (Exception e) {
      log.error(
          "Failed to publish {} to SQS: {}", event.getClass().getSimpleName(), e.getMessage());
    }
  }
}
