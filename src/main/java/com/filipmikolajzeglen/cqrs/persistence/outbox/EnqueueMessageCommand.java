package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.Objects;
import java.util.UUID;

import com.filipmikolajzeglen.cqrs.core.Command;

/** Enqueue in the current write transaction. The ID is stable across delivery attempts. */
public final class EnqueueMessageCommand extends Command<UUID>
{
   private final OutboxMessage message;

   public EnqueueMessageCommand(OutboxMessage message)
   {
      this.message = Objects.requireNonNull(message, "message");
      if (!message.metadata().isEmpty())
      {
         throw new IllegalArgumentException("Outbox metadata must come from the execution context at enqueue time");
      }
   }

   public static EnqueueMessageCommand of(String topic, String payload)
   {
      return new EnqueueMessageCommand(new OutboxMessage(UUID.randomUUID(), topic, payload));
   }

   public OutboxMessage getMessage()
   {
      return message;
   }
}
