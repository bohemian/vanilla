package vanilla.cache;

import java.time.LocalDateTime;

/** A single closed price period stored in the {@code price_history:<code>} ZSet. */
public record PricePeriod(int priceCents, LocalDateTime startedAt, LocalDateTime endedAt) {}
