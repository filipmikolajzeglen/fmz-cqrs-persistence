package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.CommandExecutor;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * Executes {@link DatabaseCommand} using an {@link EntityManager}.
 *
 * @param <ENTITY> the entity type
 */
@RequiredArgsConstructor
public class DatabaseCommandExecutor<ENTITY> implements CommandExecutor<DatabaseCommand<ENTITY>, ENTITY>
{
   private final EntityManager entityManager;

   /**
    * Executes the given database command.
    *
    * @param command the command to execute
    * @return the result of the command execution
    */
   @Override
   public ENTITY execute(DatabaseCommand<ENTITY> command)
   {
      return command.execute(entityManager);
   }
}
