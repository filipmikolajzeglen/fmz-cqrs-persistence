package com.filipmikolajzeglen.cqrs.persistence.database;

import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.PagedResult;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;

public record ServiceRow(String name, Long number)
{
   public static DatabaseProjectionQuery<DummyDatabaseEntity, ServiceRow> byName(String name)
   {
      return DatabaseQuery.builder(DummyDatabaseEntity.class)
            .property(DummyDatabaseEntity::getName).equalTo(name)
            .select(DummyDatabaseEntity::getName, DummyDatabaseEntity::getNumber)
            .into(ServiceRow.class);
   }

   public static PagedResult<ServiceRow> secondPage(Dispatcher dispatcher)
   {
      return dispatcher.perform(byName("John"), ResultStrategy.<ServiceRow>paged(1, 2).orderedByAsc("name"));
   }

   public static PagedResult<DummyDatabaseEntity> readPartialPage(Dispatcher dispatcher)
   {
      var query = DatabaseQuery.builder(DummyDatabaseEntity.class)
            .select(DummyDatabaseEntity::getName, DummyDatabaseEntity::getNumber)
            .property(DummyDatabaseEntity::isFlag).equalTo(false)
            .build();
      var strategy = ResultStrategy.<DummyDatabaseEntity>paged(0, 2).orderedBy("name", Order.Direction.ASC);
      return dispatcher.perform(query, strategy);
   }
}
