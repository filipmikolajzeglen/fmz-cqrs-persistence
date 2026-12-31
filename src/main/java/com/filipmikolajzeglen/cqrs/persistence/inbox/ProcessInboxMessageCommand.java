package com.filipmikolajzeglen.cqrs.persistence.inbox;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import com.filipmikolajzeglen.cqrs.core.Command;

/** The key identifies a logical subscriber across all its replicas and restarts. */
public final class ProcessInboxMessageCommand extends Command<InboxResult>
{
   private final String subscriberId;
   private final UUID messageId;
   private final Supplier<? extends Command<?>> factory;

   private ProcessInboxMessageCommand(String subscriberId, UUID messageId, Supplier<? extends Command<?>> factory)
   {
      if (subscriberId == null || subscriberId.isBlank() || subscriberId.length() > 200)
      {
         throw new IllegalArgumentException("Expected a non-blank subscriber ID of at most 200 characters");
      }
      this.subscriberId = subscriberId;
      this.messageId = Objects.requireNonNull(messageId, "messageId");
      this.factory = Objects.requireNonNull(factory, "factory");
   }

   public static ProcessInboxMessageCommand of(String subscriberId, UUID messageId, Command<?> command)
   {
      Objects.requireNonNull(command, "command");
      return of(subscriberId, messageId, () -> command);
   }

   /** Produces the local command only after a successful insert. */
   public static ProcessInboxMessageCommand of(String subscriberId, UUID messageId, Supplier<? extends Command<?>> factory)
   {
      return new ProcessInboxMessageCommand(subscriberId, messageId, factory);
   }

   public String getSubscriberId()
   {
      return subscriberId;
   }

   public UUID getMessageId()
   {
      return messageId;
   }

   Command<?> createCommand()
   {
      return Objects.requireNonNull(factory.get(), "Inbox factory returned no command");
   }
}
