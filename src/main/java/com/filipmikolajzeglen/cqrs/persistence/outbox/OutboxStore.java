package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/** Each operation uses a short, independent resource-local transaction. */
final class OutboxStore
{
   record Claim(String id, String topic, String payload, String metadataJson, int attempt, String token)
   {
      // Decode after committing the lease. Malformed rows follow the usual retry and failure policy.
      OutboxMessage message()
      {
         return new OutboxMessage(UUID.fromString(id), topic, payload, OutboxMetadata.decode(metadataJson));
      }
   }

   private final EntityManagerFactory factory;

   OutboxStore(EntityManagerFactory factory)
   {
      this.factory = Objects.requireNonNull(factory, "factory");
   }

   void verifySchema()
   {
      inTransaction(em -> em.createNativeQuery("""
            select id, topic, payload, metadata_json, created_at, available_at, attempts, lease_token,
                   last_error_type, sent_at, failed_at from fmz_outbox where 1 = 0
            """).getResultList());
   }

   Claim claim(long leaseMs)
   {
      return inTransaction(em -> {
         var rows = em.createNativeQuery("""
               select id, topic, payload, metadata_json, attempts from fmz_outbox
               where sent_at is null and failed_at is null and available_at <= current_timestamp
               order by available_at, id limit 1 for update skip locked
               """).getResultList();
         if (rows.isEmpty())
         {
            return null;
         }
         Object[] row = (Object[]) rows.get(0);
         String token = UUID.randomUUID().toString();
         em.createNativeQuery("""
               update fmz_outbox set attempts = attempts + 1, lease_token = ?1,
                   available_at = current_timestamp + cast(?2 as bigint) * interval '0.001' second
               where id = ?3
               """).setParameter(1, token).setParameter(2, leaseMs).setParameter(3, row[0]).executeUpdate();
         return new Claim((String) row[0], (String) row[1], (String) row[2], (String) row[3],
               ((Number) row[4]).intValue() + 1, token);
      });
   }

   // An expired lease may have a new owner. A late sender must not overwrite its result.
   boolean sent(Claim claim)
   {
      return inTransaction(em -> em.createNativeQuery("""
            update fmz_outbox set sent_at = current_timestamp, lease_token = null, last_error_type = null
            where id = ?1 and lease_token = ?2
            """).setParameter(1, claim.id()).setParameter(2, claim.token).executeUpdate() == 1);
   }

   boolean failed(Claim claim, Exception error, OutboxSettings settings)
   {
      boolean exhausted = settings.maxAttempts() > 0 && claim.attempt >= settings.maxAttempts();
      String type = error.getClass().getName();
      return inTransaction(em -> em.createNativeQuery("""
            update fmz_outbox set lease_token = null, last_error_type = ?1,
                   available_at = current_timestamp + cast(?2 as bigint) * interval '0.001' second,
                   failed_at = case when ?3 = 1 then current_timestamp else null end
            where id = ?4 and lease_token = ?5
            """).setParameter(1, type.substring(0, Math.min(type.length(), 512)))
            .setParameter(2, settings.retryDelay(claim.attempt)).setParameter(3, exhausted ? 1 : 0)
            .setParameter(4, claim.id()).setParameter(5, claim.token).executeUpdate() == 1);
   }

   private <T> T inTransaction(Function<EntityManager, T> operation)
   {
      try (var em = factory.createEntityManager())
      {
         var tx = em.getTransaction();
         tx.begin();
         try
         {
            T result = operation.apply(em);
            tx.commit();
            return result;
         }
         catch (RuntimeException | Error failure)
         {
            if (tx.isActive())
            {
               tx.rollback();
            }
            throw failure;
         }
      }
   }
}
