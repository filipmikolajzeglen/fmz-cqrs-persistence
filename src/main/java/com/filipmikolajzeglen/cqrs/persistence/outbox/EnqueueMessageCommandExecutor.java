package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.Objects;
import java.util.UUID;

import com.filipmikolajzeglen.cqrs.core.CommandExecutor;
import jakarta.persistence.EntityManager;

/** The outbox row and business data must use the same persistence unit and transaction. */
public final class EnqueueMessageCommandExecutor implements CommandExecutor<EnqueueMessageCommand, UUID>
{
   private final EntityManager entityManager;

   public EnqueueMessageCommandExecutor(EntityManager entityManager)
   {
      this.entityManager = Objects.requireNonNull(entityManager, "entityManager");
   }

   @Override
   public UUID execute(EnqueueMessageCommand command)
   {
      if (!entityManager.isJoinedToTransaction())
      {
         throw new IllegalStateException("EnqueueMessageCommand requires an active JPA transaction");
      }
      var message = command.getMessage();
      entityManager.createNativeQuery("insert into fmz_outbox (id, topic, payload) values (?1, ?2, ?3)")
            .setParameter(1, message.id().toString())
            .setParameter(2, message.topic())
            .setParameter(3, message.payload())
            .executeUpdate();
      return message.id();
   }
}
