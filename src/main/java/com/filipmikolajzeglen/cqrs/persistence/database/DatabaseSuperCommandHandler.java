package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.CommandHandler;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/** Executes explicit bulk updates in the caller's transaction. */
@RequiredArgsConstructor
public class DatabaseSuperCommandHandler implements CommandHandler<DatabaseSuperCommand<?>, Integer>
{
   private final EntityManager entityManager;

   @Override
   public Integer handle(DatabaseSuperCommand<?> command)
   {
      return command.execute(entityManager);
   }
}
