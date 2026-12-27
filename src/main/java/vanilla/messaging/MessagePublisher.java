package vanilla.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/**
 * Wraps any event in a {@link CloudEventEnvelope}, serialises it as JSON, and sends it to the
 * configured SQS queue.
 *
 * <p>Failures are logged and swallowed so callers are not affected by transient unavailability.
 */
@Slf4j
public class MessagePublisher {

  private final SqsClient client;
  private final String destination;
  private final String source;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public MessagePublisher(SqsClient client, String destination, String source) {
    this.client = client;
    this.destination = destination;
    this.source = source;
  }

  public void publish(Object event) {
    try {
      CloudEventEnvelope<?> envelope = CloudEventEnvelope.wrap(source, event);
      String body = objectMapper.writeValueAsString(envelope);
      client.sendMessage(
          SendMessageRequest.builder().queueUrl(destination).messageBody(body).build());
      log.debug("Published {} as CloudEvent {}", event.getClass().getSimpleName(), envelope.id());
    } catch (JsonProcessingException e) {
      log.error(
          "Failed to serialise {} for SQS: {}", event.getClass().getSimpleName(), e.getMessage());
    } catch (Exception e) {
      log.error(
          "Failed to publish {} to SQS: {}", event.getClass().getSimpleName(), e.getMessage());
    }
  }
}
