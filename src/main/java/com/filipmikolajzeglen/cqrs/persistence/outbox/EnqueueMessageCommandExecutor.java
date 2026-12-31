package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.Objects;
import java.util.UUID;

import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.DelegatingCommandExecutor;
import jakarta.persistence.EntityManager;

/** The outbox row and business data must use the same persistence unit and transaction. */
public final class EnqueueMessageCommandExecutor implements DelegatingCommandExecutor<EnqueueMessageCommand, UUID>
{
   private final EntityManager entityManager;
   private final OutboxContext outboxContext;

   public EnqueueMessageCommandExecutor(EntityManager entityManager)
   {
      this(entityManager, OutboxContext.of());
   }

   public EnqueueMessageCommandExecutor(EntityManager entityManager, OutboxContext outboxContext)
   {
      this.entityManager = Objects.requireNonNull(entityManager, "entityManager");
      this.outboxContext = Objects.requireNonNull(outboxContext, "outboxContext");
   }

   @Override
   public UUID execute(AutonomousCommandContext context, EnqueueMessageCommand command)
   {
      if (!entityManager.isJoinedToTransaction())
      {
         throw new IllegalStateException("EnqueueMessageCommand requires an active JPA transaction");
      }
      var message = command.getMessage();
      String metadata = OutboxMetadata.encode(outboxContext.capture(context.executionContext()));
      entityManager.createNativeQuery("""
            insert into fmz_outbox (id, topic, payload, metadata_json) values (?1, ?2, ?3, ?4)
            """)
            .setParameter(1, message.id().toString())
            .setParameter(2, message.topic())
            .setParameter(3, message.payload())
            .setParameter(4, metadata)
            .executeUpdate();
      return message.id();
   }
}
