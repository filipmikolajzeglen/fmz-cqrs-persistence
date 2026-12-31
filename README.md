# FMZ CQRS Persistence

This module provides generic persistence support for the FMZ CQRS framework using JPA/Hibernate.  
It contains abstractions and implementations for command executors and query performers, as well as builder utilities for constructing type-safe queries and batch operations.

## Features

- Generic `DatabaseCommand` and `DatabaseQuery` abstractions
- Command executors and query performers for JPA (`DatabaseCommandExecutor`, `DatabaseQueryPerformer`)
- Type-safe property and restriction builders
- Batch update support via `DatabaseSuperCommand`
- No dependency on Spring or Micronaut (integration is provided in separate modules)

## Installation

Add the dependency to your `pom.xml`:

```xml
<dependency>
  <groupId>com.filipmikolajzeglen.cqrs</groupId>
  <artifactId>fmz-cqrs-persistence</artifactId>
  <version>2.0.5-SNAPSHOT</version>
</dependency>
```

This development version uses local snapshots. Install the matching FMZ modules locally before building a consumer.

## Important for GitHub Packages

To fetch dependencies from GitHub Packages, you **must** add the following to your `pom.xml`:

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/filipmikolajzeglen</url>
  </repository>
</repositories>
```

And for **Gradle** (in your `build.gradle`):

```groovy
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/filipmikolajzeglen")
        credentials {
            username = project.findProperty("gpr.secureUser") ?: System.getenv("USERNAME_GITHUB")
            password = project.findProperty("gpr.key") ?: System.getenv("TOKEN_GITHUB")
        }
    }
}
```

Without this, Maven or Gradle will not be able to download dependencies from the GitHub repository.

## Usage

Add this module as a dependency to your project. The framework adapters register the database components automatically.

- With `fmz-cqrs-spring`, enable `@EnableCqrs` and supply an `EntityManager` or an `EntityManagerFactory`.
- With `fmz-cqrs-micronaut`, supply an `EntityManager` bean.
- For manual registration, use the executors and performers shown below.

### Example: Creating and Executing a Command

```java
// Create a new entity and persist it
EntityManager entityManager = ...; // obtain from your context
DatabaseCommandExecutor<MyEntity> executor = new DatabaseCommandExecutor<>(entityManager);

MyEntity entity = new MyEntity();
entity.setName("John");
entity.setActive(true);

// Persist the entity
DatabaseCommand<MyEntity> createCommand = DatabaseCommand.create(entity);
executor.execute(createCommand);

// Update the entity
entity.setActive(false);
DatabaseCommand<MyEntity> updateCommand = DatabaseCommand.update(entity);
executor.execute(updateCommand);

// Remove the entity
DatabaseCommand<MyEntity> removeCommand = DatabaseCommand.remove(entity);
executor.execute(removeCommand);

// Flush the persistence context
DatabaseCommand<MyEntity> flushCommand = DatabaseCommand.flush();
executor.execute(flushCommand);
```

### Example: Building and Executing a Query

```java
// Build a query for all active entities named "John"
DatabaseQuery<MyEntity> query = DatabaseQuery.<MyEntity>builder(MyEntity.class)
    .property(MyEntity::getName).equalTo("John")
    .property(MyEntity::isActive).equalTo(true)
    .build();

DatabaseQueryPerformer<MyEntity> performer = new DatabaseQueryPerformer<>(entityManager);

// Get all results
List<MyEntity> results = performer.perform(query, ResultStrategy.all());

// Get only the first result
Optional<MyEntity> first = performer.perform(query, ResultStrategy.first());

// Check if any entity matches the query
boolean exists = performer.perform(query, ResultStrategy.exist());

// Count matching entities
long count = performer.perform(query, ResultStrategy.count());
```

## Supplied and omitted arguments

Install `com.filipmikolajzeglen:fmz-values:1.0.0-SNAPSHOT` before building locally. Use `com.filipmikolajzeglen.values.Input` for filter arguments and optional columns. Resolve any `Choice` in the command or query that owns the default.

```java
Input<Boolean> active = Input.of(false);
Input<List<Long>> ids = Input.omitted();
Input<List<PropertyBuilder.Getter<MyEntity, ?>>> columns = Input.of(List.of(MyEntity::getName));
var query = DatabaseQuery.builder(MyEntity.class)
    .optionally().columns(columns)
    .property(MyEntity::getId).optionally().in(ids)
    .property(MyEntity::isActive).optionally().equalTo(active)
    .build();
```

| Input argument | `equalTo` | `in` | `columns` |
| --- | --- | --- | --- |
| `Input.omitted()` | Skip filter | Skip filter | Keep current selection |
| `Input.of(null)` | `IS NULL`, or `IS NOT NULL` after `not()` | Reject | Reject |
| `Input.of(List.of())` | — | Match no rows | Keep current selection |
| Concrete value | Compare, including false | Filter by the IDs | Select those columns |

A missing restriction alone never authorizes a bulk update. See [query tests](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseProjectionSpec.groovy).

## Domain values in one column

Declare a concrete `com.filipmikolajzeglen.values.jpa.ValueConverter<Minutes, Integer>` with a no-argument constructor calling `super(Minutes::value, Minutes::new)`. Annotate the converter with `@Converter` and the field with `@Convert(converter = MinutesConverter.class)`. The JPA provider handles conversion when binding the parameter and reading the column.

```java
var query = DatabaseQuery.builder(ExampleEntity.class)
      .select(ExampleEntity::getMinutes)
      .property(ExampleEntity::getMinutes).equalTo(new Minutes(15))
      .build();
```

Use the Java attribute type in the predicate. The partial result still exposes `Minutes`. Unselected properties remain unset, so never save that instance. For a generated `Long` ID with a public `ExampleEntityId` wrapper, unwrap the ID at the query boundary. The example project tests parameter binding, projection, counting and invalid stored data against PostgreSQL.

## Select only the columns you need

```java
public final class ServiceQuery extends AutonomousQuery<Service> {
    private final boolean active;

    private ServiceQuery(boolean active) {
        this.active = active;
    }

    public static ServiceQuery of(boolean active) {
        return new ServiceQuery(active);
    }

    @Override
    protected <R> R perform(AutonomousQueryContext context, ResultStrategy<Service, R> resultStrategy) {
        var query = DatabaseQuery.builder(Service.class)
            .select(Service::getLabel, Service::getMinutes)
            .property(Service::isActive).equalTo(active)
            .orderBy(Service::getLabel, Order.Direction.ASC)
            .build();

        return context.perform(query, resultStrategy);
    }
}

List<Service> rows = dispatcher.perform(ServiceQuery.of(true), ResultStrategy.all());
```

With `select`, the SQL result contains only `label` and `minutes`. The database can still filter on
`active` and use the identifier for stable ordering. `DatabaseQueryPerformer` creates a fresh unmanaged
`Service` for each row, even when the persistence context already contains the same ID. Other fields
retain their constructor or Java defaults. **Use these objects only for reading.** Never persist, merge
or update them. For an API response, expose a DTO so unset fields cannot leak as nulls or misleading zeroes.

- Omit `select` or call `selectAll()` to request normal entities. A second `select` replaces the first.
- Use `.select(getters)` for a required, nonempty collection of getter references.
- Use `.optionally().columns(columns)` for a `Input`, a nullable collection or an `Optional` containing a collection.
  A missing value or empty collection keeps the current selection unchanged. A fresh builder loads the full
  entity. `.select(columns)` also accepts an `Optional` with the same behavior.
- Pass getter references or mapped attribute names. Use direct JPA basic attributes and a no-argument
  constructor. Field access and property access with a setter are supported. Relationships, embedded
  paths, unknown names, duplicates and explicitly empty selections are rejected.
- Express client ordering on the strategy. A query may declare secondary keys with
  `.orderBy(Service::getLabel, Order.Direction.ASC)` or its alias `withFallbackOrderBy`. The performer appends missing
  fallback keys after the requested ordering, then any remaining identifier attributes. A repeated
  key keeps its first direction. SQL applies the complete ordering before limiting rows.
- `paged` fetches one page and a count. `sliced` fetches one extra row to compute `hasNext`.
  `count` and `exist` skip row materialization.

Use a public query DTO and a `QueryAssembler` from
[fmz-assemblers](https://github.com/filipmikolajzeglen/fmz-assemblers) for a DTO response.
The assembler turns the DTO request into `ServiceQuery.of(request.isActive())`. Its result assembler
maps selected rows to DTOs. The caller still uses `dispatcher.perform(query, strategy)`.

The optional `.into(RecordType.class)` and `.asTuple()` terminals use `DatabaseProjectionQueryPerformer`
for direct constructor and tuple queries. A regular `.select(...).build()` only needs `DatabaseQueryPerformer`.

[DatabaseProjectionSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseProjectionSpec.groovy)
checks the SQL select list, statement count and JPA persistence context on PostgreSQL.

### Example: Batch Update with DatabaseSuperCommand

```java
// Set all inactive users named "John" to active
DatabaseSuperCommand<MyEntity> superCommand = DatabaseSuperCommand
    .update(MyEntity.class)
    .set(MyEntity::setActive, true)
    .where(
        DatabaseQuery.<MyEntity>builder(MyEntity.class)
            .property(MyEntity::getName).equalTo("John")
            .property(MyEntity::isActive).equalTo(false)
            .build()
    );

superCommand.execute(entityManager);
```

## Migrating to 2.0.5

- Use `where(DatabaseQuery)` with a nonempty filter for the same entity. Other query types are rejected at compile time.
  A missing filter, a missing predicate or an empty assignment list fails before SQL.
  To deliberately update an entire table use `DatabaseSuperCommand.update(MyEntity.class).set("active", false).allRows()`.
- Include required ownership restrictions independently of optional search fields. A custom predicate can still
  match every row. The library cannot infer authorization or tenant boundaries.
- Execute bulk commands through the registered `DatabaseSuperCommandExecutor` inside a write transaction.
  Criteria updates bypass managed instances and per-entity version checks. Flush pending changes first and
  clear or refresh affected instances before re-reading them in the same persistence context.
- `in(List.of())` and `inIfPresent(Optional.of(List.of()))` match zero rows. An empty `Optional` skips the filter.
  A `null` element inside a collection includes SQL NULL. Use `isNull()` for scalar SQL NULL.
- Use `.property(...).optionally().equalTo(value)` or `.property(...).optionally().in(values)` for nullable
  arguments or `Optional` values. Present arguments apply the comparison, including `false` and empty IN lists.
  The optional step applies only to the next comparison and preserves any preceding `not()` or `then(...)`.
- Built queries snapshot their restriction lists and IN collections. Keep values captured by custom predicates immutable.

```java
DatabaseQuery<MyEntity> scoped = DatabaseQuery.builder(MyEntity.class)
    .property(MyEntity::getOwnerId).equalTo(ownerId)
    .property(MyEntity::getId).in(allowedIds)
    .property(MyEntity::getName).optionally().equalTo(name)
    .build();

int changed = dispatcher.execute(DatabaseSuperCommand.update(MyEntity.class)
    .set(MyEntity::setActive, true).where(scoped));
```

## Sorting Support in Result Strategies

Some result strategy types support sorting of results. These implement the `OrderedResultStrategy` interface, which allows you to specify the order of returned elements by one or more properties.

The performer appends mapped identifier attributes in ascending order to break ties unless explicitly ordered.
Map public sort keys to allowed entity attributes before dispatch. `paged(page, size)` loads one page and counts
matches separately. `totalElements` is a `long`. An unrepresentable `int` page count fails explicitly.
`sliced(offset, limit)` reads one extra row to determine `hasNext` without counting.

### Supported ResultStrategy Types

Sorting is available for the following result strategy types:
- `ResultStrategy.all()` (`ListResultStrategy`)
- `ResultStrategy.first()` (`FirstResultStrategy`)
- `ResultStrategy.paged(...)` (`PagedResultStrategy`)
- `ResultStrategy.sliced(...)` (`SliceResultStrategy`)

### Defining Sorting

To specify sorting, use the `orderedByAsc(property)` or `orderedByDesc(property)` methods on the result strategy instance. You can chain multiple calls to set sorting by several fields (in priority order).

#### Example usage:

```java
// Sort ascending by the "name" field
List<MyEntity> entities = performer.perform(
    query,
    ResultStrategy.<MyEntity>all().orderedByAsc("name")
);

// Sort descending by "createdAt", then ascending by "name"
PagedResult<MyEntity> page = performer.perform(
    query,
    ResultStrategy.<MyEntity>paged(0, 10)
        .orderedByDesc("createdAt")
        .orderedByAsc("name")
);
```

### Retrieving Sorting Information

You can retrieve the list of declared sort orders using the `getOrders()` method:

```java
OrderedResultStrategy<MyEntity, ?> resultStrategy = ResultStrategy.<MyEntity>all()
    .orderedByAsc("name")
    .orderedByDesc("createdAt");

List<Order> orders = resultStrategy.getOrders();
for (Order order : orders) {
    System.out.println(order.getProperty() + " " + order.getDirection());
}
```

## Integration

For **Spring** integration, see the `fmz-cqrs-spring` module, which provides configuration and bean registration.

For **Micronaut** integration, see the `fmz-cqrs-micronaut` module, which provides analogous configuration and bean registration for Micronaut DI.

## Mentorship

- Paweł 'nivertius' Płazieński — [https://source.perfectable.org/](https://source.perfectable.org/)
