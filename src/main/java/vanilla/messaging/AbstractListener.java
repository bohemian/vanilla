package vanilla.messaging;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

/**
 * Base class for message-queue-to-Spring-event bridges.
 *
 * <p>Handles all transport concerns — polling, deserialisation, acknowledgement, and error logging
 * — and publishes each successfully parsed message as a Spring application event. Business logic
 * lives in a {@code @EventListener} (or {@code @TransactionalEventListener}) method elsewhere,
 * completely decoupled from the underlying transport.
 *
 * <h3>Adding a new listener</h3>
 *
 * <ol>
 *   <li>Define a record for the message payload (e.g. {@code record StockUpdateEvent(String sku,
 *       int qty) {}}).
 *   <li>Extend this class, declare the payload type, and register as a {@code @Bean}:
 *       <pre>{@code
 * public class StockUpdateListener extends AbstractListener<StockUpdateEvent> {
 *   public StockUpdateListener(SqsClient client, String destination, ApplicationEventPublisher pub) {
 *     super(client, destination, pub);
 *   }
 *   @Override protected Class<StockUpdateEvent> eventType() { return StockUpdateEvent.class; }
 * }
 * }</pre>
 *   <li>Add an {@code @EventListener} (or {@code @TransactionalEventListener}) method to any Spring
 *       bean to react to the event.
 * </ol>
 */
@Slf4j
public abstract class AbstractListener<E> {

  private final SqsClient client;
  private final String destination;
  private final ApplicationEventPublisher eventPublisher;
  private final ObjectMapper objectMapper = new ObjectMapper();

  protected AbstractListener(
      SqsClient client, String destination, ApplicationEventPublisher eventPublisher) {
    this.client = client;
    this.destination = destination;
    this.eventPublisher = eventPublisher;
  }

  /** The payload type to deserialise from the {@link CloudEventEnvelope#data()} field. */
  protected abstract Class<E> eventType();

  /**
   * Polls the queue and publishes each message as a Spring application event. Called by the
   * scheduler every {@code app.messaging.sqs.poll-delay-ms} milliseconds (default 5 s). Also public
   * so integration tests can trigger a poll directly without waiting for the scheduler.
   */
  @Scheduled(fixedDelayString = "${app.messaging.sqs.poll-delay-ms:5000}")
  public void poll() {
    try {
      List<Message> messages =
          client
              .receiveMessage(
                  ReceiveMessageRequest.builder()
                      .queueUrl(destination)
                      .maxNumberOfMessages(10)
                      .waitTimeSeconds(0)
                      .build())
              .messages();

      for (Message message : (messages != null ? messages : Collections.<Message>emptyList())) {
        processMessage(message);
      }
    } catch (Exception e) {
      log.error("Poll failed on {}: {}", destination, e.getMessage());
    }
  }

  private void processMessage(Message message) {
    try {
      JavaType envelopeType =
          objectMapper
              .getTypeFactory()
              .constructParametricType(CloudEventEnvelope.class, eventType());
      CloudEventEnvelope<E> envelope = objectMapper.readValue(message.body(), envelopeType);
      if (envelope.data() == null) {
        log.warn("Discarding message '{}': CloudEvent data field is null", message.messageId());
        return;
      }
      eventPublisher.publishEvent(envelope.data());
      client.deleteMessage(
          DeleteMessageRequest.builder()
              .queueUrl(destination)
              .receiptHandle(message.receiptHandle())
              .build());
      log.debug(
          "Processed CloudEvent {} [{}] as {}",
          envelope.id(),
          envelope.type(),
          eventType().getSimpleName());
    } catch (Exception e) {
      log.error("Failed to process message '{}': {}", message.messageId(), e.getMessage());
    }
  }
}
