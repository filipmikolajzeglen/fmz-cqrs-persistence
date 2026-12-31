package com.filipmikolajzeglen.cqrs.persistence.inbox;

import java.util.Objects;

import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.ExecutionContext;
import com.filipmikolajzeglen.cqrs.core.ScopedCommandExecutor;
import jakarta.persistence.EntityManager;

/** The unique key arbitrates concurrent deliveries. No exception is swallowed in a failed transaction. */
public final class ProcessInboxMessageCommandExecutor
      implements ScopedCommandExecutor<ProcessInboxMessageCommand, InboxResult>
{
   private final EntityManager entityManager;
   private final InboxContext inboxContext;

   public ProcessInboxMessageCommandExecutor(EntityManager entityManager)
   {
      this(entityManager, InboxContext.of());
   }

   public ProcessInboxMessageCommandExecutor(EntityManager entityManager, InboxContext inboxContext)
   {
      this.entityManager = Objects.requireNonNull(entityManager, "entityManager");
      this.inboxContext = Objects.requireNonNull(inboxContext, "inboxContext");
   }

   @Override
   public ExecutionContext executionContext(ProcessInboxMessageCommand command)
   {
      return inboxContext.restore(command.getSubscriberId(), command.getMessageId(), command.metadata());
   }

   @Override
   public InboxResult execute(AutonomousCommandContext context, ProcessInboxMessageCommand command)
   {
      if (!entityManager.isJoinedToTransaction())
      {
         throw new IllegalStateException("ProcessInboxMessageCommand requires an active JPA transaction");
      }
      int inserted = entityManager.createNativeQuery(
            "insert into fmz_inbox (subscriber_id, message_id) values (?1, ?2) on conflict do nothing")
            .setParameter(1, command.getSubscriberId())
            .setParameter(2, command.getMessageId().toString())
            .executeUpdate();
      if (inserted == 0)
      {
         return InboxResult.DUPLICATE;
      }
      context.execute(command.createCommand());
      return InboxResult.PROCESSED;
   }
}
