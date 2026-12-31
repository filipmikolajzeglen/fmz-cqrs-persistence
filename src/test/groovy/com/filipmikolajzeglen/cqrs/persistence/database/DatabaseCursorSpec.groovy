package com.filipmikolajzeglen.cqrs.persistence.database

import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry
import com.filipmikolajzeglen.cqrs.core.Order
import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import com.filipmikolajzeglen.cqrs.persistence.DBSpecification
import org.hibernate.SessionFactory
import org.hibernate.resource.jdbc.spi.StatementInspector

class DatabaseCursorSpec extends DBSpecification {

   private final List<String> sql = []

   @Override
   protected String sqlInitData() {
      return getClass().getResource('DatabaseQuerySpec.sql').text
   }

   @Override
   protected Map<String, Object> additionalProperties() {
      return [
            'hibernate.generate_statistics': true,
            'hibernate.session_factory.statement_inspector': { String statement ->
               sql.add(statement)
               return statement
            } as StatementInspector
      ]
   }

   private DispatcherRegistry getDispatcher() {
      return new DispatcherRegistry([], [
            new DatabaseQueryPerformer(entityManager), new DatabaseProjectionQueryPerformer(entityManager)
      ])
   }

   // Check the actual SELECT clause. A filter or sort can legally reference a non-selected column.
   private static String selected(String sql) {
      return sql.toLowerCase(Locale.ROOT).split(/\s+from\s+/)[0]
            .replaceFirst(/^select\s+/, '').replaceAll(/\b\w+\./, '').replaceAll(/\s+/, '')
   }


   def "SQL seeks by stable ID and reads one extra record without an offset or count"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([1L, 3L, 5L, 6L]).build()

      when:
      def page = dispatcher.perform(query, ResultStrategy.cursor(2))
      def last = dispatcher.perform(query, ResultStrategy.cursor(2, page.nextCursor))

      then:
      page.content*.id == [1L,3L]
      page.hasNext && page.nextCursor ==~ /[A-Za-z0-9_-]+/
      last.content*.id == [5L,6L]
      !last.hasNext && last.nextCursor == null
      sql.size() == 2
      sql.every { !it.contains('offset') && !it.contains('count(') && it.contains('fetch first') }
      sql.last() =~ /\.id\s*>\s*\?/
   }

   def "mixed ordering skips no ties or nulls across windows of #limit for #direction"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .orderBy('name', Order.Direction.ASC).orderBy('number', Order.Direction.ASC).build()
      def all = dispatcher.perform(query, ResultStrategy.all().orderedBy('number', direction))
      sql.clear()
      def ids = []
      def token = null

      when:
      while (true) {
         def strategy = token == null ? ResultStrategy.cursor(limit) : ResultStrategy.cursor(limit, token)
         def page = dispatcher.perform(query, strategy.orderedBy('number', direction))
         ids.addAll(page.content*.id)
         assert ids.size() <= all.size()
         if (!page.hasNext) break
         token = page.nextCursor
      }

      then:
      ids == all*.id
      sql.size() == Math.ceilDiv(all.size(), limit)
      sql.every { !it.contains('offset') && !it.contains('count(') }

      where:
      limit | direction
      1     | Order.Direction.ASC
      3     | Order.Direction.DESC
   }

   def "only internal sort keys are appended and tuples expose just their public columns"() {
      given:
      def stats = entityManagerFactory.unwrap(SessionFactory).statistics
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).property('name').equalTo('John')
            .orderBy('number', Order.Direction.DESC).select('name')
      def query = builder.build()

      when:
      def page = dispatcher.perform(query, ResultStrategy.cursor(2))
      def next = dispatcher.perform(query, ResultStrategy.cursor(2, page.nextCursor))

      then:
      selected(sql[0]) == 'name,number,id'
      page.content*.name == ['John', 'John']
      next.content*.name == ['John', 'John']
      !next.hasNext
      (page.content + next.content).every { it.id == null && it.number == null }
      stats.entityLoadCount == 0

      when:
      def tuplePage = dispatcher.perform(builder.asTuple(), ResultStrategy.cursor(2))
      def tuple = tuplePage.content.first()

      then:
      tuple.get('name', String) == 'John'
      tuple.get(0) == 'John'
      tuple.get(tuple.elements.first()) == 'John'
      tuple.toArray().toList() == ['John']
      tuple.elements*.alias == ['name']
      tuplePage.nextCursor == page.nextCursor

      when:
      tuple.get(1)

      then:
      thrown(IllegalArgumentException)

      when:
      tuple.get('number')

      then:
      thrown(IllegalArgumentException)
   }

   def "constructor projection supports descending IDs and an empty final result"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([1L, 3L])
            .select('name', 'number').into(ServiceRow)

      when:
      def first = dispatcher.perform(query, ResultStrategy.cursor(1).orderedByDesc('id'))
      def last = dispatcher.perform(query, ResultStrategy.cursor(3, first.nextCursor).orderedByDesc('id'))

      then:
      first.content == [new ServiceRow('John', 2500L)]
      last.content == [new ServiceRow('John', 1000L)]
      !last.hasNext

      when:
      def empty = dispatcher.perform(DatabaseQuery.builder(DummyDatabaseEntity).property('id').equalTo(-1L).build(),
            ResultStrategy.cursor(2))

      then:
      empty.content.empty && !empty.hasNext
   }

   def "deleting the boundary row or inserting before it does not shift the next page"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).orderBy('name', Order.Direction.ASC).build()
      def original = dispatcher.perform(query, ResultStrategy.all())*.id
      def page = dispatcher.perform(query, ResultStrategy.cursor(2))
      entityManager.remove(page.content.last())
      entityManager.persist(DummyDatabaseEntity.of(null, 'AAA', false, 1L))
      entityManager.flush()
      entityManager.clear()

      when:
      def next = dispatcher.perform(query, ResultStrategy.cursor(3, page.nextCursor))

      then:
      next.content*.id == original[2..4]
   }

   def "invalid, truncated and incompatible cursors fail before executing SQL"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).build()
      def token = dispatcher.perform(query, ResultStrategy.cursor(1).orderedByAsc('name')).nextCursor
      sql.clear()

      when:
      dispatcher.perform(query, ResultStrategy.cursor(2, token).orderedByDesc('name'))

      then:
      thrown(IllegalArgumentException)
      sql.empty

      when:
      dispatcher.perform(query, ResultStrategy.cursor(2, token.dropRight(4)).orderedByAsc('name'))

      then:
      thrown(IllegalArgumentException)
      sql.empty

      when:
      dispatcher.perform(query, ResultStrategy.cursor(2, token + 'AAAA').orderedByAsc('name'))

      then:
      thrown(IllegalArgumentException)
      sql.empty
   }

   def "a continuation always reapplies the current restrictions"() {
      given:
      def all = DatabaseQuery.builder(DummyDatabaseEntity).build()
      def onlyVisible = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([1L, 3L, 5L]).build()
      def token = dispatcher.perform(all, ResultStrategy.cursor(2)).nextCursor

      when:
      def page = dispatcher.perform(onlyVisible, ResultStrategy.cursor(10, token))

      then:
      page.content*.id == [3L, 5L]
      !page.hasNext()
   }

   def "an oversized cursor fails before executing SQL"() {
      when:
      dispatcher.perform(DatabaseQuery.builder(DummyDatabaseEntity).build(), ResultStrategy.cursor(2, 'A' * 16385))

      then:
      thrown(IllegalArgumentException)
      sql.empty
   }

   def "reverse traversal restores every page across ties, nullable keys and mixed orders (#direction, #limit)"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).property('flag').equalTo(false)
            .orderBy('name', Order.Direction.ASC).build()
      def expected = dispatcher.perform(query, ResultStrategy.all().orderedBy('number', direction))*.id.collate(limit)
      def fetch = { token ->
         def strategy = token == null ? ResultStrategy.cursor(limit) : ResultStrategy.cursor(limit, token)
         dispatcher.perform(query, strategy.orderedBy('number', direction))
      }
      sql.clear()

      when:
      def page = fetch(null)
      def visited = []
      for (int i = 0; i < expected.size(); i++) {
         assert page.content*.id == expected[i]
         assert page.hasPrevious() == (i > 0)
         visited << page
         if (i + 1 < expected.size()) page = fetch(page.nextCursor)
      }
      assert !page.hasNext()
      for (int i = expected.size() - 2; i >= 0; i--) {
         page = fetch(page.previousCursor)
         assert page.content*.id == expected[i]
         assert page.nextCursor == visited[i].nextCursor
         assert page.previousCursor == visited[i].previousCursor
      }

      then:
      !page.hasPrevious()
      sql.size() == 2 * expected.size() - 1
      sql.every { !it.contains('offset') && !it.contains('count(') }

      where:
      limit | direction
      1     | Order.Direction.ASC
      3     | Order.Direction.DESC
      4     | Order.Direction.ASC
      16    | Order.Direction.DESC
   }

   def "a reverse cursor keeps tuple keys private and returns the nearest records for a changed limit"() {
      given:
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).orderBy('id', Order.Direction.DESC).select('name')
      def query = builder.asTuple()
      def first = dispatcher.perform(query, ResultStrategy.cursor(4))
      def second = dispatcher.perform(query, ResultStrategy.cursor(4, first.nextCursor))

      when:
      def back = dispatcher.perform(query, ResultStrategy.cursor(2, second.previousCursor))
      def again = dispatcher.perform(query, ResultStrategy.cursor(4, back.nextCursor))

      then:
      back.content.collect { it.get('name') } == first.content.takeRight(2).collect { it.get('name') }
      back.content.every { it.elements*.alias == ['name'] && it.toArray().length == 1 }
      back.hasPrevious() && back.hasNext()
      again.content.collect { it.get(0) } == second.content.collect { it.get(0) }

      when:
      dispatcher.perform(builder.orderBy('number', Order.Direction.ASC).build(),
            ResultStrategy.cursor(2, second.previousCursor))

      then:
      thrown(IllegalArgumentException)
   }

   def "reverse seek reuses the saved keys after boundary deletion and rechecks the opposite side"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([1L, 2L, 3L]).build()
      def first = dispatcher.perform(query, ResultStrategy.cursor(2))
      def last = dispatcher.perform(query, ResultStrategy.cursor(2, first.nextCursor))
      entityManager.remove(last.content.first())
      entityManager.flush()
      sql.clear()

      when:
      def previous = dispatcher.perform(query, ResultStrategy.cursor(2, last.previousCursor))
      def empty = dispatcher.perform(query, ResultStrategy.cursor(2, first.nextCursor))

      then:
      previous.content*.id == [1L, 2L]
      !previous.hasNext() && !previous.hasPrevious()
      empty.content.empty && !empty.hasNext() && !empty.hasPrevious()
      sql.size() == 2
   }

   def "a new filter is applied to both the page and the opposite direction"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).build()
      def token = dispatcher.perform(query, ResultStrategy.cursor(3)).nextCursor
      def filtered = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([5L, 6L]).build()

      when:
      def result = dispatcher.perform(filtered, ResultStrategy.cursor(1, token))

      then:
      result.content*.id == [5L]
      !result.hasPrevious() && result.hasNext()
   }
}
