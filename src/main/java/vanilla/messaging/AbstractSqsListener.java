package vanilla.messaging;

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
 * Base class for SQS-to-Spring-event bridges.
 *
 * <p>Handles all transport concerns — polling, deserialisation, acknowledgement, and error logging
 * — and publishes each successfully parsed message as a Spring application event. Business logic
 * lives in a {@code @EventListener} (or {@code @TransactionalEventListener}) method elsewhere,
 * completely decoupled from SQS.
 *
 * <h3>Adding a new SQS consumer</h3>
 *
 * <ol>
 *   <li>Define a record for the message payload (e.g. {@code record StockUpdateEvent(String sku,
 *       int qty) {}}).
 *   <li>Extend this class, declare the payload type, and register as a {@code @Bean}:
 *       <pre>{@code
 * public class StockUpdateListener extends AbstractSqsListener<StockUpdateEvent> {
 *   public StockUpdateListener(SqsClient sqs, String queueUrl, ApplicationEventPublisher pub) {
 *     super(sqs, queueUrl, pub);
 *   }
 *   @Override protected Class<StockUpdateEvent> eventType() { return StockUpdateEvent.class; }
 * }
 * }</pre>
 *   <li>Add an {@code @EventListener} (or {@code @TransactionalEventListener}) method to any Spring
 *       bean to react to the event.
 * </ol>
 */
@Slf4j
public abstract class AbstractSqsListener<E> {

  private final SqsClient sqsClient;
  private final String queueUrl;
  private final ApplicationEventPublisher eventPublisher;
  private final ObjectMapper objectMapper = new ObjectMapper();

  protected AbstractSqsListener(
      SqsClient sqsClient, String queueUrl, ApplicationEventPublisher eventPublisher) {
    this.sqsClient = sqsClient;
    this.queueUrl = queueUrl;
    this.eventPublisher = eventPublisher;
  }

  /** The payload type to deserialise each SQS message body into. */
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
          sqsClient
              .receiveMessage(
                  ReceiveMessageRequest.builder()
                      .queueUrl(queueUrl)
                      .maxNumberOfMessages(10)
                      .waitTimeSeconds(0)
                      .build())
              .messages();

      for (Message message : (messages != null ? messages : Collections.<Message>emptyList())) {
        processMessage(message);
      }
    } catch (Exception e) {
      log.error("SQS poll failed on {}: {}", queueUrl, e.getMessage());
    }
  }

  private void processMessage(Message message) {
    try {
      E event = objectMapper.readValue(message.body(), eventType());
      eventPublisher.publishEvent(event);
      sqsClient.deleteMessage(
          DeleteMessageRequest.builder()
              .queueUrl(queueUrl)
              .receiptHandle(message.receiptHandle())
              .build());
      log.debug("Processed SQS message {} as {}", message.messageId(), eventType().getSimpleName());
    } catch (Exception e) {
      log.error("Failed to process SQS message '{}': {}", message.messageId(), e.getMessage());
    }
  }
}
