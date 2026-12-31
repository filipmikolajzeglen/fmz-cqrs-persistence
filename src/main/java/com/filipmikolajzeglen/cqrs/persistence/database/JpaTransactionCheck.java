package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.CommandInterceptor;
import jakarta.persistence.EntityManager;

/** Verify the managed command interceptor against the actual persistence unit at startup. */
public final class JpaTransactionCheck
{
   public static final String PROPERTY = "fmz.cqrs.jpa.require-transactions";

   private JpaTransactionCheck() {}

   private static final class CheckTransactionCommand extends Command<Boolean> {}

   public static void verify(EntityManager entityManager, CommandInterceptor transactions)
   {
      if (transactions == null)
      {
         throw new IllegalStateException("FMZ JPA requires a transaction manager for commands (" + PROPERTY + "=true)");
      }

      // Exercise the same transaction advice as a write, without dispatching a business command or issuing DML.
      final Boolean joined;
      try
      {
         joined = transactions.intercept(new CheckTransactionCommand(), entityManager::isJoinedToTransaction);
      }
      catch (RuntimeException cause)
      {
         throw new IllegalStateException("FMZ JPA could not start a command transaction. Check the transaction "
               + "manager configuration and select an unambiguous default for the persistence unit.", cause);
      }
      if (!Boolean.TRUE.equals(joined))
      {
         throw new IllegalStateException("FMZ JPA EntityManager did not join the command transaction. "
               + "Configure a transaction manager for the same persistence unit.");
      }
   }
}
