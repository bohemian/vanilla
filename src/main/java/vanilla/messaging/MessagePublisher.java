package vanilla.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Serialises any object as JSON and sends it to the configured SQS queue.
 *
 * <p>Failures are logged and swallowed so callers are not affected by transient unavailability.
 */
@Slf4j
public class MessagePublisher {

  private final SqsClient client;
  private final String destination;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public MessagePublisher(SqsClient client, String destination) {
    this.client = client;
    this.destination = destination;
  }

  public void publish(Object event) {
    try {
      String body = objectMapper.writeValueAsString(event);
      client.sendMessage(
          SendMessageRequest.builder().queueUrl(destination).messageBody(body).build());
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
