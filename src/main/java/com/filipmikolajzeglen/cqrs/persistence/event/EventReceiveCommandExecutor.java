package com.filipmikolajzeglen.cqrs.persistence.event;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.DelegatingCommandExecutor;
import com.filipmikolajzeglen.cqrs.core.event.Event;
import com.filipmikolajzeglen.cqrs.core.event.EventSubscription;
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxResult;
import com.filipmikolajzeglen.cqrs.persistence.inbox.ProcessInboxMessageCommand;

public final class EventReceiveCommandExecutor implements DelegatingCommandExecutor<EventReceiveCommand, InboxResult>
{
   private record Route(String subscriberId, String topic) {}

   private final EventCodec codec;
   private final Map<Route, EventSubscription<?>> subscriptions = new HashMap<>();

   public EventReceiveCommandExecutor(EventCodec codec, Collection<EventSubscription<?>> subscriptions)
   {
      this.codec = Objects.requireNonNull(codec, "codec");
      for (var subscription : subscriptions)
      {
         var route = new Route(subscription.subscriberId(), EventTopics.of(subscription.eventType()));
         if (this.subscriptions.putIfAbsent(route, subscription) != null)
         {
            throw new IllegalArgumentException("Duplicate event subscription for " + route);
         }
      }
   }

   @Override
   public InboxResult execute(AutonomousCommandContext context, EventReceiveCommand command)
   {
      var message = command.getMessage();
      var route = new Route(command.getSubscriberId(), message.topic());
      var subscription = subscriptions.get(route);
      if (subscription == null)
      {
         throw new IllegalArgumentException("No event subscription for " + route);
      }
      return context.execute(ProcessInboxMessageCommand.of(route.subscriberId(), message.id(),
            () -> createCommand(subscription, message.payload())));
   }

   private <E extends Event> Command<?> createCommand(EventSubscription<E> subscription, String payload)
   {
      try
      {
         var event = Objects.requireNonNull(codec.decode(payload, subscription.eventType()), "Empty event");
         return subscription.factory().create(event);
      }
      catch (IOException e)
      {
         throw new UncheckedIOException("Cannot decode " + subscription.eventType().getName(), e);
      }
   }
}
