package com.filipmikolajzeglen.cqrs.persistence.event;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.ExecutionContext;
import com.filipmikolajzeglen.cqrs.core.ScopedCommandExecutor;
import com.filipmikolajzeglen.cqrs.core.event.Event;
import com.filipmikolajzeglen.cqrs.core.event.EventSubscription;
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxContext;
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxResult;
import com.filipmikolajzeglen.cqrs.persistence.inbox.ProcessInboxMessageCommand;

public final class EventReceiveCommandExecutor implements ScopedCommandExecutor<EventReceiveCommand, InboxResult>
{
   private record Route(String subscriberId, String topic) {}

   private final EventCodec codec;
   private final Map<Route, EventSubscription<?>> subscriptions = new HashMap<>();
   private final InboxContext inboxContext;

   public EventReceiveCommandExecutor(EventCodec codec, Collection<EventSubscription<?>> subscriptions)
   {
      this(codec, subscriptions, InboxContext.of());
   }

   public EventReceiveCommandExecutor(EventCodec codec, Collection<EventSubscription<?>> subscriptions,
         InboxContext inboxContext)
   {
      this.inboxContext = Objects.requireNonNull(inboxContext, "inboxContext");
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
   public ExecutionContext executionContext(EventReceiveCommand command)
   {
      return inboxContext.restore(command.getSubscriberId(), command.getMessage());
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
      return context.execute(ProcessInboxMessageCommand.of(route.subscriberId(), message,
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
