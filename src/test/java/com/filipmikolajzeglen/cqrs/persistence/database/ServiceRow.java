package com.filipmikolajzeglen.cqrs.persistence.database;

import java.util.List;
import java.util.Optional;

import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.PagedResult;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import com.filipmikolajzeglen.values.Input;

public record ServiceRow(String name, Long number)
{
   public static List<PropertyBuilder.Getter<DummyDatabaseEntity, ?>> attributes()
   {
      return List.of(DummyDatabaseEntity::getName, DummyDatabaseEntity::getNumber);
   }

   static DatabaseQuery<DummyDatabaseEntity> withInputs(Input<Long> number, Input<List<Long>> ids)
   {
      return DatabaseQuery.builder(DummyDatabaseEntity.class)
            .optionally().columns(Input.of(attributes()))
            .property(DummyDatabaseEntity::getNumber).optionally().equalTo(number)
            .property(DummyDatabaseEntity::getId).optionally().in(ids)
            .build();
   }

   static DatabaseQuery<DummyDatabaseEntity> withNullableInputs(String name, List<Long> ids)
   {
      return DatabaseQuery.builder(DummyDatabaseEntity.class)
            .optionally().columns(attributes())
            .property(DummyDatabaseEntity::getName).optionally().equalTo(name)
            .property(DummyDatabaseEntity::getId).optionally().in(ids)
            .build();
   }

   static DatabaseQuery<DummyDatabaseEntity> withOptionalInputs(Optional<String> name, Optional<List<Long>> ids)
   {
      return DatabaseQuery.builder(DummyDatabaseEntity.class)
            .select(Optional.of(attributes()))
            .property(DummyDatabaseEntity::getName).optionally().equalTo(name)
            .property(DummyDatabaseEntity::getId).optionally().in(ids)
            .build();
   }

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
