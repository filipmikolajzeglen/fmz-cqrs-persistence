package com.filipmikolajzeglen.cqrs.persistence.inbox;

import java.util.Objects;

import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.DelegatingCommandExecutor;
import jakarta.persistence.EntityManager;

/** The unique key arbitrates concurrent deliveries. No exception is swallowed in a failed transaction. */
public final class ProcessInboxMessageCommandExecutor
      implements DelegatingCommandExecutor<ProcessInboxMessageCommand, InboxResult>
{
   private final EntityManager entityManager;

   public ProcessInboxMessageCommandExecutor(EntityManager entityManager)
   {
      this.entityManager = Objects.requireNonNull(entityManager, "entityManager");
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
