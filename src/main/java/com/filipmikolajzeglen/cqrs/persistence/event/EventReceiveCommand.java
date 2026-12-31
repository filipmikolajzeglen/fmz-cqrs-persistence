package com.filipmikolajzeglen.cqrs.persistence.event;

import java.util.Objects;

import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxResult;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;

/** Dispatch from the consumer, acknowledging the transport only after commit. */
public final class EventReceiveCommand extends Command<InboxResult>
{
   private final String subscriberId;
   private final OutboxMessage message;

   private EventReceiveCommand(String subscriberId, OutboxMessage message)
   {
      this.subscriberId = Objects.requireNonNull(subscriberId, "subscriberId");
      this.message = Objects.requireNonNull(message, "message");
   }

   public static EventReceiveCommand of(String subscriberId, OutboxMessage message)
   {
      return new EventReceiveCommand(subscriberId, message);
   }

   public String getSubscriberId()
   {
      return subscriberId;
   }

   public OutboxMessage getMessage()
   {
      return message;
   }
}
