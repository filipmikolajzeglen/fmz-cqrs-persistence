package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Immutable delivery envelope. Metadata is separate from the versioned payload and delivery ID. */
public record OutboxMessage(UUID id, String topic, String payload, Map<String, String> metadata)
{
   public OutboxMessage(UUID id, String topic, String payload)
   {
      this(id, topic, payload, Map.of());
   }

   public OutboxMessage
   {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(payload, "payload");
      metadata = Map.copyOf(metadata);
      // Local transports must enforce the same limits as persisted rows and Kafka headers.
      OutboxMetadata.encode(metadata);
      if (topic == null || topic.isBlank() || topic.length() > 200)
      {
         throw new IllegalArgumentException("Expected a non-blank outbox topic of at most 200 characters");
      }
   }
}
