package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.Objects;
import java.util.UUID;

/** A stable delivery ID, application-defined topic and serialized payload. */
public record OutboxMessage(UUID id, String topic, String payload)
{
   public OutboxMessage
   {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(payload, "payload");
      if (topic == null || topic.isBlank() || topic.length() > 200)
      {
         throw new IllegalArgumentException("Expected a non-blank outbox topic of at most 200 characters");
      }
   }
}
