package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.QueryPerformer;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/** Executes constructor and tuple projections directly in the JPA select clause. */
@RequiredArgsConstructor
public final class DatabaseProjectionQueryPerformer<E, T> implements QueryPerformer<DatabaseProjectionQuery<E, T>, T>
{
   private final EntityManager entityManager;

   @Override
   public <R> R perform(DatabaseProjectionQuery<E, T> query, ResultStrategy<T, R> strategy)
   {
      return new JpaQueryExecution<E, T, R>(entityManager, query.getSource(), query.getResultType(), query::select)
            .execute(strategy);
   }
}
