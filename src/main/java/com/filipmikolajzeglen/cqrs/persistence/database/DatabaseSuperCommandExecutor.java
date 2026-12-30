package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.CommandExecutor;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/** Executes explicit bulk updates in the caller's transaction. */
@RequiredArgsConstructor
public class DatabaseSuperCommandExecutor implements CommandExecutor<DatabaseSuperCommand<?>, Integer>
{
   private final EntityManager entityManager;

   @Override
   public Integer execute(DatabaseSuperCommand<?> command)
   {
      return command.execute(entityManager);
   }
}
