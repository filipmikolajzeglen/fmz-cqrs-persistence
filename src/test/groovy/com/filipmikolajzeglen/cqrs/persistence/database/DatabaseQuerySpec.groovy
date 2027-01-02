package com.filipmikolajzeglen.cqrs.persistence.database

import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import com.filipmikolajzeglen.cqrs.core.ResultStrategyType
import com.filipmikolajzeglen.cqrs.core.ResultStrategyVisitor
import com.filipmikolajzeglen.cqrs.persistence.DBSpecification
import com.filipmikolajzeglen.values.Input

class DatabaseQuerySpec extends DBSpecification {

   private static final String SQL_INIT_DATA = '/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseQuerySpec.sql'

   @Override
   protected String sqlInitData() {
      return getClass().getResource(SQL_INIT_DATA).text
   }

   def 'should fetch entities using #testCase propertyAccessor and methods: equalTo(), in(), isNotNull()'(
         String testCase, DatabaseQuery query) {
      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager).perform(query, ResultStrategy.all())

      then:
      result.size() == 3
      with(result[0]) {
         it.id == 1L
         it.name == 'John'
         it.flag
         it.number == 1000L
      }
      with(result[1]) {
         it.id == 3L
         it.name == 'John'
         !it.flag
         it.number == 2500L
      }
      with(result[2]) {
         it.id == 5L
         it.name == 'John'
         !it.flag
         it.number == 2000L
      }

      where:
      testCase   | query
      'Function' | DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 2L, 3L, 5L, 6L])
            .property(DummyDatabaseEntity::getNumber).isNotNull()
            .build()
      'String'   | DatabaseQuery.builder(DummyDatabaseEntity)
            .property('name').equalTo('John')
            .property('id').in([1L, 2L, 3L, 5L, 6L])
            .property('number').isNotNull()
            .build()
   }

   def 'should fetch entities with not() and isNull() methods'() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).not().equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 2L, 3L, 5L, 6L, 7L, 9L])
            .property(DummyDatabaseEntity::getNumber).isNull()
            .build()
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager).perform(query, ResultStrategy.all())

      then:
      result.size() == 2
      with(result[0]) {
         it.id == 7L
         it.name == 'Joanna'
         !it.flag
         it.number == null
      }
      with(result[1]) {
         it.id == 9L
         it.name == 'Jane'
         !it.flag
         it.number == null
      }
   }

   def 'should handle in() with collection containing null'() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).in([null, 'John'])
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.any { it.name == null } || result.any { it.name == 'John' }
   }

   def 'should fetch single entity using ResultStrategy.single()'() {
      given:
      def entityId = 1L
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getId).equalTo(entityId)
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager).perform(query, ResultStrategy.single())

      then:
      with(result) {
         it.id == entityId
         it.name == 'John'
         it.flag
         it.number == 1000L
      }
   }

   def 'should fetch single entity using ResultStrategy.optional()'() {
      given:
      def entityId = 1L
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getId).equalTo(entityId)
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager).perform(query, ResultStrategy.optional())

      then:
      with(result.get()) {
         it.id == entityId
         it.name == 'John'
         it.flag
         it.number == 1000L
      }
   }

   def 'should fetch paged result using ResultStrategy.paged() for page=#page, size=#size, totalCount=#totalCount'() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 3L, 5L])
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.paged(page, size, totalCount))

      then:
      with(result) {
         it.content*.id == expectedIds
         it.content.size() == expectedSize
         it.page == page
         it.size == size
         it.totalElements == totalCount
         it.totalPages == expectedTotalPages
      }

      where:
      page | size | totalCount || expectedIds  | expectedSize | expectedTotalPages
      0    | 2    | 3          || [1L, 3L]     | 2            | 2
      1    | 2    | 3          || [5L]         | 1            | 2
      0    | 3    | 3          || [1L, 3L, 5L] | 3            | 1
      1    | 3    | 3          || []           | 0            | 1
      0    | 1    | 3          || [1L]         | 1            | 3
      2    | 1    | 3          || [5L]         | 1            | 3
      3    | 1    | 3          || []           | 0            | 3
   }

   def 'should fetch sliced result using ResultStrategy.sliced() for offset=#offset, limit=#limit'() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 3L, 5L])
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.sliced(offset, limit))

      then:
      with(result) {
         it.content*.id == expectedIds
         it.content.size() == expectedSize
         it.offset == offset
         it.limit == limit
         it.hasNext == expectedHasNext
      }

      where:
      offset | limit || expectedIds  | expectedSize | expectedHasNext
      0      | 2     || [1L, 3L]     | 2            | true
      2      | 2     || [5L]         | 1            | false
      0      | 3     || [1L, 3L, 5L] | 3            | false
      1      | 1     || [3L]         | 1            | true
      2      | 1     || [5L]         | 1            | false
      3      | 1     || []           | 0            | false
   }

   def "should check existence using ResultStrategy.exist()"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .build()

      when:
      def exists = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.exist())

      then:
      exists == true

      when: 'no matching entity'
      def notExists = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(DatabaseQuery.builder(DummyDatabaseEntity)
                  .property(DummyDatabaseEntity::getName).equalTo('NotExistingName')
                  .build(), ResultStrategy.exist())

      then:
      notExists == false
   }

   def "should count entities using ResultStrategy.count()"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .build()

      when:
      def count = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.count())

      then:
      count == 4L

      when: 'no matching entity'
      def zeroCount = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(DatabaseQuery.builder(DummyDatabaseEntity)
                  .property(DummyDatabaseEntity::getName).equalTo('NotExistingName')
                  .build(), ResultStrategy.count())

      then:
      zeroCount == 0L
   }

   def 'should fetch first entity using ResultStrategy.first()'() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .build()

      when:
      def first = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.first())

      then:
      first.isPresent()
      first.get().name == 'John'

      when: 'no matching entity'
      def none = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(DatabaseQuery.builder(DummyDatabaseEntity)
                  .property(DummyDatabaseEntity::getName).equalTo('NotExistingName')
                  .build(), ResultStrategy.first())

      then:
      !none.isPresent()
   }

   def 'should build query with equalTo and in restriction'() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 2L, 3L])
            .build()

      then:
      query.entityType == DummyDatabaseEntity
      query.restrictions.size() == 2
   }

   def 'should apply not modifier'() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).not().equalTo('John')
            .build()

      then:
      query.restrictions.size() == 1
   }

   def "should skip absent equality and collection filters"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalToIfPresent(Optional.empty())
            .property(DummyDatabaseEntity::getId).inIfPresent(Optional.empty())
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then: "No restriction is added, so all entities are returned"
      result.size() == 17
   }

   def "optional filters must preserve provided values"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalToIfPresent(Optional.of('John'))
            .property(DummyDatabaseEntity::getId).inIfPresent(Optional.of([1L, 3L, 5L]))
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result*.id == [1L, 3L, 5L]
   }

   def "should work with Optional in equalTo and in"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo(Optional.of('John'))
            .property(DummyDatabaseEntity::getId).in(Optional.of([1L, 3L, 5L]))
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result*.id.sort() == [1L, 3L, 5L]
   }

   def "should skip restriction if Optional is empty in equalTo and in"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo(Optional.empty())
            .property(DummyDatabaseEntity::getId).in(Optional.empty())
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then: "No restriction is added, so all entities are returned"
      result.size() == 17
   }

   def "an empty collection must match no rows"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getId).in([])
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.empty
   }

   def "should not add restriction for Optional.empty() in in()"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getId).in(Optional.empty())
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then: "No restriction is added, so all entities are returned"
      result.size() == 17
   }

   def "a present empty collection must match no rows"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getId).in(Optional.of([]))
            .build()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.empty
   }

   def "should sort results ascending and descending by property using ResultStrategy.all()"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 3L, 5L])
            .build()

      when: "sort ascending"
      def ascResult = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>all().orderedByAsc("number"))

      then:
      ascResult*.id == [1L, 5L, 3L] // 1000, 2000, 2500

      when: "sort descending"
      def descResult = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>all().orderedByDesc("number"))

      then:
      descResult*.id == [3L, 5L, 1L] // 2500, 2000, 1000
   }

   def "should sort paged results by property"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 3L, 5L])
            .build()

      when: "paged, ascending"
      def pagedAsc = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>paged(0, 2, 3).orderedByAsc("number"))

      then:
      pagedAsc.content*.id == [1L, 5L] // 1000, 2000

      when: "paged, descending"
      def pagedDesc = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>paged(0, 2, 3).orderedByDesc("number"))

      then:
      pagedDesc.content*.id == [3L, 5L] // 2500, 2000
   }

   def "should sort first result by property"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 3L, 5L])
            .build()

      when: "first ascending"
      def firstAsc = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>first().orderedByAsc("number"))

      then:
      firstAsc.isPresent()
      firstAsc.get().id == 1L // 1000

      when: "first descending"
      def firstDesc = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>first().orderedByDesc("number"))

      then:
      firstDesc.isPresent()
      firstDesc.get().id == 3L // 2500
   }

   def "should sort sliced results by property"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .property(DummyDatabaseEntity::getId).in([1L, 3L, 5L])
            .build()

      when: "sliced ascending"
      def slicedAsc = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>sliced(0, 2).orderedByAsc("number"))

      then:
      slicedAsc.content*.id == [1L, 5L] // 1000, 2000

      when: "sliced descending"
      def slicedDesc = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.<DummyDatabaseEntity>sliced(0, 2).orderedByDesc("number"))

      then:
      slicedDesc.content*.id == [3L, 5L] // 2500, 2000
   }

   def "range operator #operator applies the same boundary to getters, names and supplied values"() {
      given:
      def performer = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
      def numbers = { filter ->
         def query = filter.property('id').in([1L, 2L, 3L, 4L, 5L, 6L]).build()
         performer.perform(query, ResultStrategy.all())*.id.sort()
      }

      expect:
      numbers(DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getNumber)."$operator"(2000L)) == ids
      numbers(DatabaseQuery.builder(DummyDatabaseEntity)
            .property('number').optionally()."$operator"(Input.of(2000L))) == ids
      numbers(DatabaseQuery.builder(DummyDatabaseEntity)
            .property('number').optionally()."$operator"(Optional.of(2000L))) == ids
      numbers(DatabaseQuery.builder(DummyDatabaseEntity)
            .property('number').optionally()."$operator"(2000L)) == ids

      where:
      operator               | ids
      'lessThan'             | [1L, 4L]
      'lessThanOrEqualTo'    | [1L, 2L, 4L, 5L]
      'greaterThan'          | [3L]
      'greaterThanOrEqualTo' | [2L, 3L, 5L]
   }

   def "a missing #operator bound skips only that restriction and supplied null fails early"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property('number').not().optionally()."$operator"(Input.omitted())
            .property('number').optionally()."$operator"(Optional.empty())
            .property('name').equalTo('John')
            .build()

      expect:
      query.restrictions.size() == 1
      new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager).perform(query, ResultStrategy.count()) == 4L

      when:
      DatabaseQuery.builder(DummyDatabaseEntity).property('number').optionally()."$operator"(Input.of(null))

      then:
      thrown(NullPointerException)

      when:
      DatabaseQuery.builder(DummyDatabaseEntity).property('number')."$operator"(null)

      then:
      thrown(NullPointerException)

      where:
      operator << ['lessThan', 'lessThanOrEqualTo', 'greaterThan', 'greaterThanOrEqualTo']
   }

   def "combine the ends of a range and negate one condition"() {
      when:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getNumber).greaterThan(1000L)
            .property(DummyDatabaseEntity::getNumber).not().optionally().greaterThan(Input.of(2000L))
            .property('id').optionally().lessThan((Long) null)
            .build()

      then:
      new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, ResultStrategy.all())*.id.sort() == [2L, 5L]

      when:
      DatabaseQuery.builder(DummyDatabaseEntity).property('name').lessThan(new Object())

      then:
      thrown(IllegalArgumentException)
   }

   def "should support nested property queries with then()"() {
      given:
      def dummy1 = new DummyDatabaseEntity(name: "John", flag: true, number: 1000L)
      def dummy2 = new DummyDatabaseEntity(name: "Jane", flag: false, number: 2000L)
      entityManager.persist(dummy1)
      entityManager.persist(dummy2)
      entityManager.flush()

      def superEntity1 = new SuperEntity(dummyDatabaseEntity: dummy1)
      def superEntity2 = new SuperEntity(dummyDatabaseEntity: dummy2)
      entityManager.persist(superEntity1)
      entityManager.persist(superEntity2)
      entityManager.flush()

      def nested1 = new NestedSuperEntity(superEntity: superEntity1)
      def nested2 = new NestedSuperEntity(superEntity: superEntity2)
      entityManager.persist(nested1)
      entityManager.persist(nested2)
      entityManager.flush()

      when: "Query by nested property using then()"
      def query = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getId)
            .equalTo(dummy1.id)
            .build()
      def result = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.size() == 1
      result[0].id == nested1.id
      result[0].superEntity.dummyDatabaseEntity.id == dummy1.id

      when: "A range keeps the nested path and negation"
      def limit = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getNumber)
            .not().optionally().lessThan(Input.of(2000L))
            .build()

      then:
      new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(limit, ResultStrategy.all())*.id == [nested2.id]

      when: "Query by nested property using then() and in()"
      def query2 = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getId)
            .in([dummy1.id, dummy2.id])
            .build()
      def result2 = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query2, ResultStrategy.all())

      then:
      result2.size() == 2
      result2*.id.sort() == [nested1.id, nested2.id].sort()

      when: "An absent optional comparison keeps the nested path unrestricted"
      def query3 = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getId)
            .optionally().equalTo(Optional.empty())
            .build()
      def result3 = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query3, ResultStrategy.all())

      then:
      result3.size() == 2

      when: "A present optional comparison targets the nested path"
      def query4 = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getId)
            .optionally().equalTo(Optional.of(dummy2.id))
            .build()
      def result4 = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query4, ResultStrategy.all())

      then:
      result4.size() == 1
      result4[0].id == nested2.id
      result4[0].superEntity.dummyDatabaseEntity.id == dummy2.id
   }

   def "should filter by nested property using then() and equalTo"() {
      given:
      def dummy1 = new DummyDatabaseEntity(name: "John", flag: true, number: 1000L)
      def dummy2 = new DummyDatabaseEntity(name: "Jane", flag: false, number: 2000L)
      entityManager.persist(dummy1)
      entityManager.persist(dummy2)
      entityManager.flush()

      def superEntity1 = new SuperEntity(dummyDatabaseEntity: dummy1)
      def superEntity2 = new SuperEntity(dummyDatabaseEntity: dummy2)
      entityManager.persist(superEntity1)
      entityManager.persist(superEntity2)
      entityManager.flush()

      def nested1 = new NestedSuperEntity(superEntity: superEntity1)
      def nested2 = new NestedSuperEntity(superEntity: superEntity2)
      entityManager.persist(nested1)
      entityManager.persist(nested2)
      entityManager.flush()

      when:
      def query = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getId)
            .equalTo(dummy1.id)
            .build()
      def result = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.size() == 1
      result[0].id == nested1.id
      result[0].superEntity.dummyDatabaseEntity.id == dummy1.id
   }

   def "should filter by nested property using then() and in()"() {
      given:
      def dummy1 = new DummyDatabaseEntity(name: "John", flag: true, number: 1000L)
      def dummy2 = new DummyDatabaseEntity(name: "Jane", flag: false, number: 2000L)
      entityManager.persist(dummy1)
      entityManager.persist(dummy2)
      entityManager.flush()

      def superEntity1 = new SuperEntity(dummyDatabaseEntity: dummy1)
      def superEntity2 = new SuperEntity(dummyDatabaseEntity: dummy2)
      entityManager.persist(superEntity1)
      entityManager.persist(superEntity2)
      entityManager.flush()

      def nested1 = new NestedSuperEntity(superEntity: superEntity1)
      def nested2 = new NestedSuperEntity(superEntity: superEntity2)
      entityManager.persist(nested1)
      entityManager.persist(nested2)
      entityManager.flush()

      when:
      def query = DatabaseQuery.builder(NestedSuperEntity)
            .property(NestedSuperEntity::getSuperEntity)
            .then(SuperEntity::getDummyDatabaseEntity)
            .then(DummyDatabaseEntity::getId)
            .in([dummy1.id, dummy2.id])
            .build()
      def result = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.size() == 2
      result*.id.sort() == [nested1.id, nested2.id].sort()
   }

   def "should filter by nested property using then(String) and equalTo"() {
      given:
      def dummy1 = new DummyDatabaseEntity(name: "John", flag: true, number: 1000L)
      def dummy2 = new DummyDatabaseEntity(name: "Jane", flag: false, number: 2000L)
      entityManager.persist(dummy1)
      entityManager.persist(dummy2)
      entityManager.flush()

      def superEntity1 = new SuperEntity(dummyDatabaseEntity: dummy1)
      def superEntity2 = new SuperEntity(dummyDatabaseEntity: dummy2)
      entityManager.persist(superEntity1)
      entityManager.persist(superEntity2)
      entityManager.flush()

      def nested1 = new NestedSuperEntity(superEntity: superEntity1)
      def nested2 = new NestedSuperEntity(superEntity: superEntity2)
      entityManager.persist(nested1)
      entityManager.persist(nested2)
      entityManager.flush()

      when:
      def query = DatabaseQuery.builder(NestedSuperEntity)
            .property("superEntity")
            .then("dummyDatabaseEntity")
            .then("id")
            .equalTo(dummy1.id)
            .build()
      def result = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.size() == 1
      result[0].id == nested1.id
      result[0].superEntity.dummyDatabaseEntity.id == dummy1.id
   }

   def "should filter by nested property using then(String) and in()"() {
      given:
      def dummy1 = new DummyDatabaseEntity(name: "John", flag: true, number: 1000L)
      def dummy2 = new DummyDatabaseEntity(name: "Jane", flag: false, number: 2000L)
      entityManager.persist(dummy1)
      entityManager.persist(dummy2)
      entityManager.flush()

      def superEntity1 = new SuperEntity(dummyDatabaseEntity: dummy1)
      def superEntity2 = new SuperEntity(dummyDatabaseEntity: dummy2)
      entityManager.persist(superEntity1)
      entityManager.persist(superEntity2)
      entityManager.flush()

      def nested1 = new NestedSuperEntity(superEntity: superEntity1)
      def nested2 = new NestedSuperEntity(superEntity: superEntity2)
      entityManager.persist(nested1)
      entityManager.persist(nested2)
      entityManager.flush()

      when:
      def query = DatabaseQuery.builder(NestedSuperEntity)
            .property("superEntity")
            .then("dummyDatabaseEntity")
            .then("id")
            .in([dummy1.id, dummy2.id])
            .build()
      def result = new DatabaseQueryPerformer<NestedSuperEntity>(entityManager)
            .perform(query, ResultStrategy.all())

      then:
      result.size() == 2
      result*.id.sort() == [nested1.id, nested2.id].sort()
   }

   def "should use custom pagination and set offset and limit on query"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .build()
      def pagination = new CustomResultStrategy(2, 2)

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, pagination)

      then:
      result == null
   }

   private static class CustomResultStrategy implements ResultStrategy<DummyDatabaseEntity, List<DummyDatabaseEntity>> {
      private final int offset
      private final int limit

      CustomResultStrategy(int offset, int limit) {
         this.offset = offset
         this.limit = limit
      }

      @Override
      List<DummyDatabaseEntity> expand(List<DummyDatabaseEntity> elements) {
         return null
      }

      @Override
      List<DummyDatabaseEntity> expandSingle(DummyDatabaseEntity element) {
         return null
      }

      @Override
      List<DummyDatabaseEntity> reduceEmpty() {
         return null
      }

      @Override
      ResultStrategyType getType() {
         return ResultStrategyType.LIST
      }

      @Override
      int getOffset() {
         return offset
      }

      @Override
      int getLimit() {
         return limit
      }

      @Override
      <R> R accept(ResultStrategyVisitor<DummyDatabaseEntity, List<DummyDatabaseEntity>, R> visitor, List<DummyDatabaseEntity> dummyDatabaseEntities) {
         return visitor.visitList(this, dummyDatabaseEntities)
      }
   }

   def "should not set offset and limit if ResultStrategy throws UnsupportedOperationException"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity)
            .property(DummyDatabaseEntity::getName).equalTo('John')
            .build()
      def strategy = new ThrowsOnOffsetLimitStrategy()

      when:
      def result = new DatabaseQueryPerformer<DummyDatabaseEntity>(entityManager)
            .perform(query, strategy)

      then:
      result == ["called"]

   }

   private static class ThrowsOnOffsetLimitStrategy implements ResultStrategy<DummyDatabaseEntity, List<String>> {
      @Override
      List<String> expand(List<DummyDatabaseEntity> elements) {
         return ["called"]
      }

      @Override
      List<String> expandSingle(DummyDatabaseEntity element) {
         return null
      }

      @Override
      List<String> reduceEmpty() {
         return null
      }

      @Override
      ResultStrategyType getType() {
         return ResultStrategyType.LIST
      }

      @Override
      int getOffset() {
         throw new UnsupportedOperationException("offset not supported")
      }

      @Override
      int getLimit() {
         throw new UnsupportedOperationException("limit not supported")
      }

      @Override
      <R> R accept(ResultStrategyVisitor<DummyDatabaseEntity, List<String>, R> visitor, List<String> dummyDatabaseEntities) {
         return visitor.visitList(this, dummyDatabaseEntities)
      }
   }

   def "freeze restriction lists and captured collections when building queries"() {
      given:
      def ids = [1L, 3L]
      def builder = DatabaseQuery.builder(DummyDatabaseEntity).property('id').in(ids)
      def query = builder.build()
      ids.clear()
      builder.property('id').equalTo(1L)
      def performer = new DatabaseQueryPerformer(entityManager)

      expect:
      performer.perform(query, ResultStrategy.all())*.id == [1L, 3L]
      performer.perform(builder.build(), ResultStrategy.all())*.id == [1L]

      when:
      query.restrictions.clear()

      then:
      thrown(UnsupportedOperationException)
   }

   def "in supports immutable lists, nulls and mixed selections"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).property('number').in(values).build()

      expect:
      new DatabaseQueryPerformer(entityManager).perform(query, ResultStrategy.all())*.id == ids

      where:
      values               | ids
      List.of(2500L)       | [3L]
      Set.of(2000L)        | [2L, 5L]
      [null]               | [6L, 7L, 8L, 9L]
      [2500L, null]        | [3L, 6L, 7L, 8L, 9L]
   }

   def "page tied sort keys consistently even with a wrong caller total"() {
      given:
      def query = DatabaseQuery.builder(DummyDatabaseEntity).property('name').equalTo('John').build()
      def performer = new DatabaseQueryPerformer(entityManager)

      expect:
      def page = performer.perform(query, ResultStrategy.paged(1, 2, 0).orderedByAsc('name'))
      page.content*.id == [5L, 6L]
      page.totalElements == 4L
      page.totalPages == 2
   }

   def "retain duplicate detection for limited strategies"() {
      when:
      new DatabaseQueryPerformer(entityManager).perform(DatabaseQuery.builder(DummyDatabaseEntity).build(), strategy)

      then:
      thrown(IllegalStateException)

      where:
      strategy << [ResultStrategy.single(), ResultStrategy.optional()]
   }
}
