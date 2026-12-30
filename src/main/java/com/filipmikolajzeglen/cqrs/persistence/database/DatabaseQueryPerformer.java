package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.QueryPerformer;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Selection;
import lombok.RequiredArgsConstructor;

/** Loads managed entities by default or populates a fresh, unmanaged read model for a narrow select. */
@RequiredArgsConstructor
public class DatabaseQueryPerformer<ENTITY> implements QueryPerformer<DatabaseQuery<ENTITY>, ENTITY>
{
   private final EntityManager entityManager;

   @Override
   public <RESULT> RESULT perform(DatabaseQuery<ENTITY> query, ResultStrategy<ENTITY, RESULT> resultStrategy)
   {
      if (!query.getSelectedProperties().isEmpty())
      {
         var properties = query.getSelectedProperties();
         var reader = new SelectedEntityReader<>(query.getEntityType(), properties, entityManager);
         return new JpaQueryExecution<ENTITY, Tuple, RESULT>(entityManager, query, Tuple.class,
               (cb, root) -> cb.tuple(properties.stream().map(root::get).toArray(Selection<?>[]::new)))
               .execute(resultStrategy.transformed(reader));
      }
      return new JpaQueryExecution<ENTITY, ENTITY, RESULT>(entityManager, query, query.getEntityType(), (cb, root) -> root)
            .execute(resultStrategy);
   }
}
