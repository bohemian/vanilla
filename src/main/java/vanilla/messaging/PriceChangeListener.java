package vanilla.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import vanilla.cache.ProductPriceCacheService;

/**
 * Polls SQS for product price change events and updates the local Valkey/ElastiCache price cache.
 *
 * <p>Active only when {@code app.messaging.sqs.queue-url} is configured. The scheduler fires every
 * {@code app.messaging.sqs.poll-delay-ms} milliseconds (default 5 s). {@link #poll()} is also
 * public so integration tests can trigger it directly without waiting for the scheduler.
 */
@Slf4j
public class PriceChangeListener {

  private final SqsClient sqsClient;
  private final String queueUrl;
  private final ProductPriceCacheService priceCache;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public PriceChangeListener(
      SqsClient sqsClient, String queueUrl, ProductPriceCacheService priceCache) {
    this.sqsClient = sqsClient;
    this.queueUrl = queueUrl;
    this.priceCache = priceCache;
  }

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
      log.error("SQS poll failed: {}", e.getMessage());
    }
  }

  private void processMessage(Message message) {
    try {
      PriceChangeEvent event = objectMapper.readValue(message.body(), PriceChangeEvent.class);
      priceCache.setPrice(event.productCode(), event.priceCents());
      log.debug("Cache updated from SQS: {} → {} cents", event.productCode(), event.priceCents());
      sqsClient.deleteMessage(
          DeleteMessageRequest.builder()
              .queueUrl(queueUrl)
              .receiptHandle(message.receiptHandle())
              .build());
    } catch (Exception e) {
      log.error(
          "Failed to process price change message '{}': {}", message.messageId(), e.getMessage());
    }
  }
}
