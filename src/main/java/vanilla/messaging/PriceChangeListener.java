package vanilla.messaging;

import org.springframework.context.ApplicationEventPublisher;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Bridges the SQS price-change queue to Spring application events.
 *
 * <p>All polling, deserialisation, and acknowledgement is handled by {@link AbstractListener}. Each
 * consumed message is published as a {@link PriceChangeEvent} and handled by {@link
 * PriceChangeEventHandler}.
 */
public class PriceChangeListener extends AbstractListener<PriceChangeEvent> {

  public PriceChangeListener(
      SqsClient client, String destination, ApplicationEventPublisher eventPublisher) {
    super(client, destination, eventPublisher);
  }

  @Override
  protected Class<PriceChangeEvent> eventType() {
    return PriceChangeEvent.class;
  }
}
