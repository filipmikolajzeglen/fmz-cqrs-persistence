package com.filipmikolajzeglen.cqrs.persistence.database

import com.filipmikolajzeglen.values.Input

import java.util.function.Function

import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry
import com.filipmikolajzeglen.cqrs.core.Order
import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import com.filipmikolajzeglen.cqrs.persistence.DBSpecification
import org.hibernate.SessionFactory
import org.hibernate.resource.jdbc.spi.StatementInspector

class DatabaseProjectionSpec extends DBSpecification {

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

   def "fetch exactly two columns in one statement without hydrating entities"() {
      given:
      def stats = entityManagerFactory.unwrap(SessionFactory).statistics
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property('flag').equalTo(true)
            .property('id').in([1L, 3L])
            .select('name', 'number').into(ServiceRow)

      when:
      def row = dispatcher.perform(query, ResultStrategy.single())

      then:
      row == new ServiceRow('John', 1000L)
      sql.size() == 1
      selected(sql.first()) == 'name,number'
      sql.first().contains('.flag')
      stats.entityLoadCount == 0
   }

   def "getters select only required columns and page once with stable ties and null values"() {
      when:
      def page = ServiceRow.secondPage(dispatcher)

      then:
      page.content == [new ServiceRow('John', 2000L), new ServiceRow('John', null)]
      [page.page, page.size, page.totalElements, page.totalPages] == [1, 2, 4L, 2]
      sql.size() == 2
      selected(sql[0]) == 'name,number'
      selected(sql[1]).startsWith('count(')
      entityManagerFactory.unwrap(SessionFactory).statistics.entityLoadCount == 0
   }

   def "slice and sort by an attribute outside the projection without an extra count"() {
      when:
      def slice = dispatcher.perform(ServiceRow.byName('John'), ResultStrategy.sliced(1, 2).orderedByDesc('id'))

      then:
      slice.content*.number() == [2000L, 2500L]
      slice.hasNext
      sql.size() == 1
      selected(sql.first()) == 'name,number'
   }

   def "one-column tuples keep aliases, duplicates and nulls and snapshot the builder"() {
      given:
      String[] properties = ['number']
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in([1L, 4L, 6L])
      def projection = builder.select(properties).asTuple()
      properties[0] = 'name'
      builder.property('id').equalTo(6L)

      when:
      def rows = dispatcher.perform(projection, ResultStrategy.all())

      then:
      rows.collect { it.get('number', Long) } == [1000L, 1000L, null]
      selected(sql.first()) == 'number'
      dispatcher.perform(builder.selectAll().build(), ResultStrategy.single()).id == 6L
   }

   def "ordered first, optional, count and existence share the same source constraints"() {
      given:
      def query = ServiceRow.byName('John')
      def missing = ServiceRow.byName('missing')

      expect:
      dispatcher.perform(query, ResultStrategy.count()) == 4L
      dispatcher.perform(query, ResultStrategy.exist())
      !dispatcher.perform(missing, ResultStrategy.exist())
      selected(sql[0]).startsWith('count(')
      selected(sql[1]) == '1'
      selected(sql[2]) == '1'
      dispatcher.perform(query, ResultStrategy.first().orderedByDesc('id')).get().number() == null
      dispatcher.perform(missing, ResultStrategy.optional()).empty
      dispatcher.perform(ServiceRow.byName('Filip'), ResultStrategy.optional()).get().name() == 'Filip'
      entityManagerFactory.unwrap(SessionFactory).statistics.entityLoadCount == 0

      when:
      dispatcher.perform(query, ResultStrategy.optional())

      then:
      thrown(IllegalStateException)
   }

   def "invalid #kind never falls back to a full entity read"() {
      when:
      def projection = make(DatabaseQuery.builder(DummyDatabaseEntity))
      dispatcher.perform(projection, ResultStrategy.all())

      then:
      thrown(IllegalArgumentException)
      sql.empty

      where:
      kind              | make
      'empty selection' | { it.select(new String[0]).asTuple() }
      'empty name'      | { it.select('  ').asTuple() }
      'relationship'    | { DatabaseQuery.builder(SuperEntity).select('dummyDatabaseEntity').asTuple() }
      'unknown name'    | { it.select('wrongName').asTuple() }
      'duplicate'       | { it.select('name', 'name').asTuple() }
      'entity target'   | { it.select('id').into(DummyDatabaseEntity) }
   }

   def "a normal DatabaseQuery selects two fields on the original model and orders before limiting"() {
      given:
      def ordinary = new DispatcherRegistry([], [new DatabaseQueryPerformer(entityManager)])
      def stats = entityManagerFactory.unwrap(SessionFactory).statistics

      when:
      def page = ServiceRow.readPartialPage(ordinary)

      then:
      page.content.size() == 2
      page.content.every { it.class == DummyDatabaseEntity && it.id == null && !entityManager.contains(it) }
      page.content*.name == ['Andrzej', 'Bartek']
      page.totalElements > 2
      sql.size() == 2
      selected(sql.first()) == 'name,number'
      sql.first().contains('order by')
      selected(sql.last()).startsWith('count(')
      stats.entityLoadCount == 0
   }

   def "select omitting primary key and primitive fields does not overwrite existing managed state"() {
      given:
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).property('id').equalTo(1L)
      def full = builder.build()
      def narrow = builder.select('name').build()
      def managed = dispatcher.perform(full, ResultStrategy.single())
      sql.clear()

      when:
      def row = dispatcher.perform(narrow, ResultStrategy.single())
      row.name = 'local only'
      entityManager.flush()

      then:
      sql.size() == 1
      selected(sql[0]) == 'name'
      !row.is(managed)
      !entityManager.contains(row)
      row.id == null && row.number == null && !row.flag
      entityManager.contains(managed)
      managed.id == 1L && managed.number == 1000L && managed.name == 'John' && managed.flag

      when:
      entityManager.clear()

      then:
      dispatcher.perform(full, ResultStrategy.single()).name == 'John'
   }

   def "read models with a selected id stay unmanaged and sorting can use an omitted column"() {
      given:
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).select('id', 'flag')
            .property('name').equalTo('John').withFallbackOrderBy('id', Order.Direction.ASC)
      def query = builder.build()
      builder.selectAll().withFallbackOrderBy('name', Order.Direction.ASC)

      expect:
      query.selectedProperties == ['id', 'flag']
      query.fallbackOrders.size() == 1
      dispatcher.perform(query, ResultStrategy.all())*.id == [1L, 3L, 5L, 6L]
      def row = dispatcher.perform(query, ResultStrategy.first().order('number', Order.Direction.ASC)).get()
      row.id == 1L && row.flag && row.name == null && row.number == null
      !entityManager.contains(row)
      sql.collect { selected(it) } == ['id,flag', 'id,flag']

      when:
      query.selectedProperties.clear()

      then:
      thrown(UnsupportedOperationException)
   }

   def "map only requested rows and preserve metadata for pages and slices"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .select('name', 'number').property('name').equalTo('John').build()
      def seen = []
      def assembler = { row ->
         assert row.id == null
         seen << row.number
         new ServiceRow(row.name, row.number)
      } as Function

      when:
      def result = dispatcher.perform(query, ResultStrategy.paged(1, 2).transformed(assembler))

      then:
      seen == [2000L, null]
      result.content == [new ServiceRow('John', 2000L), new ServiceRow('John', null)]
      [result.page, result.size, result.totalElements, result.totalPages] == [1, 2, 4L, 2]
      sql.size() == 2
      selected(sql[0]) == 'name,number'

      when:
      sql.clear()
      seen.clear()
      def slice = dispatcher.perform(query, ResultStrategy.sliced(1, 2).transformed(assembler))

      then:
      slice.content*.number() == [2500L, 2000L]
      [slice.offset, slice.limit, slice.hasNext] == [1, 2, true]
      seen == [2500L, 2000L]
      sql.size() == 1

      when:
      seen.clear()
      sql.clear()

      then:
      dispatcher.perform(query, ResultStrategy.count().transformed(assembler)) == 4L
      dispatcher.perform(query, ResultStrategy.exist().transformed(assembler))
      seen.empty
      selected(sql.first()).startsWith('count(')
      selected(sql.last()) == '1'
   }

   def "an invalid selection #property never causes a full entity fallback"() {
      when:
      dispatcher.perform(DatabaseQuery.builder(type).select(property).build(), ResultStrategy.all())

      then:
      thrown(IllegalArgumentException)
      sql.empty

      where:
      type                | property
      DummyDatabaseEntity | 'unknown'
      SuperEntity         | 'dummyDatabaseEntity'
   }

   def "a single SQL null is a present partial row and not an absent result"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).select('number').property('id').equalTo(6L).build()

      when:
      def result = dispatcher.perform(query, ResultStrategy.optional())

      then:
      result.present
      result.get().number == null
      result.get().id == null
      sql.size() == 1
      selected(sql.first()) == 'number'
   }

   def "strategy ordering is followed by fallback keys and identifier before paging"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property('id').in([1L, 2L, 3L, 4L, 5L])
            .orderBy('number', Order.Direction.DESC)
            .withFallbackOrderBy('name', Order.Direction.DESC)
            .select('id').build()

      expect: 'no client sort uses the complete fallback'
      dispatcher.perform(query, ResultStrategy.all())*.id == [3L, 5L, 2L, 1L, 4L]

      when: 'the client reverses the second fallback and promotes it to the primary key'
      sql.clear()
      def first = dispatcher.perform(query, ResultStrategy.paged(0, 3).orderedBy('name', Order.Direction.ASC))
      def next = dispatcher.perform(query, ResultStrategy.paged(1, 3).orderedByAsc('name'))

      then:
      first.content*.id == [2L, 4L, 3L]
      next.content*.id == [5L, 1L]
      selected(sql.first()) == 'id'
      def sorting = sql.first().toLowerCase(Locale.ROOT).split('order by')[1].split('offset|fetch')[0]
      sorting.count('.name') == 1
      sorting.indexOf('.name') < sorting.indexOf('.number desc')
      first.totalElements == 5L

      and: 'an explicit key takes priority even when a fallback repeats it'
      dispatcher.perform(query, ResultStrategy.all().orderedByAsc('number').orderedByAsc('id'))*.id ==
            [1L, 4L, 2L, 5L, 3L]
      query.fallbackOrders*.property == ['number', 'name']
   }

   def "absent or empty optional columns leave the default managed read unchanged - #columns"() {
      given:
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).property('id').equalTo(1L)

      when:
      def full = dispatcher.perform(builder.optionally().columns(columns).build(), ResultStrategy.single())

      then:
      entityManager.contains(full)
      full.id == 1L && full.name == 'John' && full.number == 1000L && full.flag
      builder.select('name').optionally().columns(columns).build().selectedProperties == ['name']

      where:
      columns << [Optional.empty(), Optional.of([])]
   }

   def "optional getters replace a previous selection and preserve column order after the caller changes the list"() {
      given:
      def columns = new ArrayList<>(ServiceRow.attributes())
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).select('id')
            .optionally().columns(Optional.of(columns)).property('id').equalTo(1L)
      columns.clear()
      sql.clear()

      when:
      def row = dispatcher.perform(builder.build(), ResultStrategy.single())

      then:
      sql.size() == 1
      selected(sql.first()) == 'name,number'
      row.name == 'John' && row.number == 1000L
      row.id == null && !entityManager.contains(row)
   }

   def "duplicate optional attributes are rejected just like explicit selections"() {
      given:
      def getter = ServiceRow.attributes().first()

      when:
      DatabaseQuery.builder(DummyDatabaseEntity).optionally().columns(Optional.of([getter, getter]))

      then:
      thrown(IllegalArgumentException)
   }

   def "collection select is required and optional selection affects only a single step"() {
      given:
      def builder = DatabaseQuery.builder(DummyDatabaseEntity)
            .select(ServiceRow.attributes()).optionally().columns([])

      expect:
      builder.build().selectedProperties == ['name', 'number']
      builder.select(Optional.empty()).build().selectedProperties == ['name', 'number']
      builder.selectAll().select(Optional.of([])).build().selectedProperties.empty

      when:
      builder.select([])

      then:
      thrown(IllegalArgumentException)
   }

   def "optional comparisons apply present values and never widen an empty IN selection - #caseName"() {
      given:
      def nullable = ServiceRow.withNullableInputs(name, ids)
      def wrapped = ServiceRow.withOptionalInputs(Optional.ofNullable(name), Optional.ofNullable(ids))
      sql.clear()

      when:
      def first = dispatcher.perform(nullable, ResultStrategy.all())
      def second = dispatcher.perform(wrapped, ResultStrategy.all())

      then:
      first.size() == expected
      first*.number == second*.number
      sql.collect { selected(it) } == ['name,number', 'name,number']

      where:
      caseName             | name   | ids             | expected
      'name only'          | 'John' | null            | 4
      'IDs only'           | null   | [1L, 2L]        | 2
      'both fields'        | 'John' | [1L, 2L, 3L]    | 2
      'neither field'      | null   | null            | 17
      'empty IDs'          | null   | []              | 0
   }

   def "optional comparisons retain negation and leave later required filters intact"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property('name').not().optionally().equalTo(Optional.of('John'))
            .property('flag').optionally().equalTo(Optional.empty())
            .property('id').in([1L, 2L])
            .build()

      expect:
      dispatcher.perform(query, ResultStrategy.all())*.id == [2L]
   }

   def "input selection retains omitted versus explicit null in SQL - #scenario"() {
      given:
      def query = ServiceRow.withInputs(number, ids)
      sql.clear()

      when:
      def results = dispatcher.perform(query, ResultStrategy.all())

      then:
      results.size() == count
      selected(sql.first()) == 'name,number'
      if (number.isSupplied() && number.get() == null) {
         assert results.every { it.number == null }
         assert sql.first().toLowerCase().contains(' is null')
      }

      where:
      scenario      | number          | ids                    | count
      'missing'     | Input.omitted() | Input.omitted()        | 17
      'SQL null'    | Input.of(null)  | Input.omitted()        | 4
      'concrete'    | Input.of(2500L) | Input.omitted()        | 1
      'empty scope' | Input.omitted() | Input.of([])           | 0
      'both inputs' | Input.of(null)  | Input.of([1L, 6L, 7L]) | 2
   }

   def "input omission preserves the prior selection and NOT applies to explicit null"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).select('number')
            .optionally().columns(Input.omitted())
            .optionally().columns(Input.of([]))
            .property('number').not().optionally().equalTo(Input.of(null)).build()

      expect:
      query.selectedProperties == ['number']
      dispatcher.perform(query, ResultStrategy.count()) == 13L
      dispatcher.perform(query, ResultStrategy.all()).every { it.number != null }
   }

   def "null collection payloads never silently remove the projection or an IN filter"() {
      when:
      DatabaseQuery.builder(DummyDatabaseEntity).optionally().columns(Input.of(null))

      then:
      thrown(NullPointerException)

      when:
      DatabaseQuery.builder(DummyDatabaseEntity).property('id').optionally().in(Input.of(null))

      then:
      thrown(NullPointerException)
   }
}
