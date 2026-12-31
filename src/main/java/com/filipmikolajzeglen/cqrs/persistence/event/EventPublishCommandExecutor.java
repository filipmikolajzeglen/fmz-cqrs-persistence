package com.filipmikolajzeglen.cqrs.persistence.event;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.UUID;

import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.DelegatingCommandExecutor;
import com.filipmikolajzeglen.cqrs.core.event.EventPublishCommand;
import com.filipmikolajzeglen.cqrs.persistence.outbox.EnqueueMessageCommand;

public final class EventPublishCommandExecutor implements DelegatingCommandExecutor<EventPublishCommand, UUID>
{
   private final EventCodec codec;

   public EventPublishCommandExecutor(EventCodec codec)
   {
      this.codec = Objects.requireNonNull(codec, "codec");
   }

   @Override
   public UUID execute(AutonomousCommandContext context, EventPublishCommand command)
   {
      var event = command.getEvent();
      var topic = EventTopics.of(event.getClass());
      try
      {
         return context.execute(EnqueueMessageCommand.of(topic, codec.encode(event)));
      }
      catch (IOException e)
      {
         throw new UncheckedIOException("Cannot encode event for " + topic, e);
      }
   }
}
