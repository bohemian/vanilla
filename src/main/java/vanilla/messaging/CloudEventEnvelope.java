package vanilla.messaging;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * CloudEvents 1.0 envelope for all messages sent to and received from the message queue.
 *
 * <p>Wraps any event payload in the standard CloudEvents attributes so messages are self-describing
 * and interoperable with any CloudEvents-aware consumer or tooling.
 *
 * @see <a href="https://cloudevents.io/">CloudEvents specification</a>
 */
public record CloudEventEnvelope<T>(
    String specversion,
    String id,
    String source,
    String type,
    String time,
    String datacontenttype,
    T data) {

  /**
   * Creates a CloudEvents 1.0 envelope around {@code data}.
   *
   * <ul>
   *   <li>{@code specversion} — always {@code "1.0"}
   *   <li>{@code id} — random UUID
   *   <li>{@code source} — the publishing application name
   *   <li>{@code type} — fully-qualified class name of {@code data}
   *   <li>{@code time} — current UTC instant in ISO-8601 format
   *   <li>{@code datacontenttype} — {@code "application/json"}
   * </ul>
   */
  static <T> CloudEventEnvelope<T> wrap(String source, T data) {
    Objects.requireNonNull(data, "event data cannot be null");
    return new CloudEventEnvelope<>(
        "1.0",
        UUID.randomUUID().toString(),
        source,
        data.getClass().getName(),
        Instant.now().toString(),
        "application/json",
        data);
  }
}
