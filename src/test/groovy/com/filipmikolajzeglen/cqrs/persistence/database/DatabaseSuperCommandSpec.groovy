package com.filipmikolajzeglen.cqrs.persistence.database

import com.filipmikolajzeglen.values.Input

import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry
import com.filipmikolajzeglen.cqrs.persistence.DBSpecification

class DatabaseSuperCommandSpec extends DBSpecification {

   private static final String SQL_INIT_DATA ='/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseSuperCommandSpec.sql'

   @Override
   protected String sqlInitData() {
      return getClass().getResource(SQL_INIT_DATA).text
   }

   def "should update multiple entities using DatabaseSuperCommand.update"() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo("1111111")
            .build()
      def command = DatabaseSuperCommand.update(DummyDatabaseEntity)
            .set(DummyDatabaseEntity::setName, "Zmieniony")
            .set(DummyDatabaseEntity::setFlag, false)
            .where(query)
      def updatedCount = command.execute(entityManager)
      entityManager.flush()
      entityManager.clear()

      then:
      updatedCount == 1
      def changed = entityManager.createQuery(
            "select e from DummyDatabaseEntity e where e.name = :name", DummyDatabaseEntity)
            .setParameter("name", "Zmieniony")
            .resultList
      changed.size() == 1
      changed.every { !it.flag }
   }

   def "should update by property name"() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property("name").equalTo("2222222")
            .build()
      def command = DatabaseSuperCommand.update(DummyDatabaseEntity)
            .set("number", 99L)
            .where(query)
      def updated = command.execute(entityManager)
      entityManager.flush()
      entityManager.clear()

      then:
      updated == 1
      def found = entityManager.createQuery(
            "select e from DummyDatabaseEntity e where e.name = :name", DummyDatabaseEntity)
            .setParameter("name", "2222222")
            .singleResult
      found.number == 99L
   }

   def "should not update when where does not match"() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo("Nieistnieje")
            .build()
      def command = DatabaseSuperCommand.update(DummyDatabaseEntity)
            .set(DummyDatabaseEntity::setFlag, false)
            .where(query)
      def updated = command.execute(entityManager)
      entityManager.flush()
      entityManager.clear()

      then:
      updated == 0
   }

   def "should update all entities only through the explicit allRows method"() {
      given:
      def command = DatabaseSuperCommand.update(DummyDatabaseEntity)
            .set(DummyDatabaseEntity::setFlag, false).allRows()

      when:
      def updatedCount = command.execute(entityManager)
      entityManager.flush()
      entityManager.clear()

      then:
      updatedCount == 7
      def all = entityManager.createQuery(
            "select e from DummyDatabaseEntity e", DummyDatabaseEntity
      ).resultList
      all.size() == 7
      all.every { !it.flag }
   }

   def "should throw UnsupportedOperationException in applyToEntity for string property setter"() {
      given:
      def setter = DatabaseSuperCommand.Setter.from("someProperty", "value")

      when:
      setter.applyToEntity(new Object())

      then:
      def e = thrown(UnsupportedOperationException)
      e.message == "Not supported yet."
   }

   def "bulk updates only accept DatabaseQuery as their filter type"() {
      expect:
      DatabaseSuperCommand.UpdateBuilder.declaredMethods.findAll { it.name == 'where' }*.parameterTypes*.toList() ==
            [[DatabaseQuery]]
   }

   def "reject #reason instead of broadening the update"() {
      when:
      DatabaseSuperCommand.update(DummyDatabaseEntity)
            .set(DummyDatabaseEntity::setName, 'overwritten')
            .where(filter).execute(entityManager)

      then:
      thrown(IllegalArgumentException)
      entityManager.createQuery('select count(d) from DummyDatabaseEntity d where d.name = :name', Long)
            .setParameter('name', 'overwritten').singleResult == 0L

      where:
      reason             | filter
      'missing query'    | null
      'no predicates'    | DatabaseQuery.builder(DummyDatabaseEntity).build()
      'null predicate'   | DatabaseQuery.builder(DummyDatabaseEntity).withRestriction({ cb, root -> null }).build()
      'absent value'     | DatabaseQuery.builder(DummyDatabaseEntity).property('id').equalTo(Optional.empty()).build()
      'optional value'   | DatabaseQuery.builder(DummyDatabaseEntity).property('id').optionally().equalTo(Optional.empty()).build()
      'different entity' | DatabaseQuery.builder(SuperEntity).property('id').equalTo(1L).build()
   }

   def "a built update freezes its setters and never widens an empty id selection"() {
      given:
      def update = DatabaseSuperCommand.update(DummyDatabaseEntity).set('name', 'changed')
      def command = update.where(DatabaseQuery.builder(DummyDatabaseEntity).property('id').equalTo(1L).build())
      update.set('number', 99L)

      expect:
      command.execute(entityManager) == 1
      entityManager.find(DummyDatabaseEntity, 1L).number == 1000L
      update.where(DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([]).build()).execute(entityManager) == 0
   }

   def "dispatch bulk writes with all scope restrictions preserved"() {
      given:
      def dispatcher = new DispatcherRegistry([new DatabaseSuperCommandExecutor(entityManager)], [])
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property('flag').equalToIfPresent(Optional.of(true))
            .property('id').inIfPresent(Optional.of([1L, 2L]))
            .build()

      expect:
      dispatcher.execute(DatabaseSuperCommand.update(DummyDatabaseEntity).set('number', 9L).where(query)) == 1
      entityManager.find(DummyDatabaseEntity, 1L).number == 9L
      entityManager.find(DummyDatabaseEntity, 2L).number == 2000L
      entityManager.find(DummyDatabaseEntity, 5L).number == 5000L
   }

   def "reject an empty assignment list"() {
      when:
      DatabaseSuperCommand.update(DummyDatabaseEntity).allRows()

      then:
      thrown(IllegalArgumentException)
   }

   def "an omitted input cannot authorize a bulk update and an empty scope updates no rows"() {
      given:
      def change = DatabaseSuperCommand.update(DummyDatabaseEntity).set('name', 'changed')
      def builder = DatabaseQuery.builder(DummyDatabaseEntity)

      when:
      change.where(builder.property('id').optionally().equalTo(Input.omitted()).build()).execute(entityManager)

      then:
      thrown(IllegalArgumentException)
      change.where(builder.property('id').optionally().in(Input.of([])).build()).execute(entityManager) == 0
   }
}
