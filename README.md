# FMZ CQRS Persistence

**English** · [Polski](README.pl.md)

Use `DatabaseQuery` for reads, `DatabaseCommand` for individual changes and `DatabaseSuperCommand` for bulk updates. The module uses JPA 3.2 and is tested with Hibernate and PostgreSQL 16. The simplest client uses an injected `Dispatcher`.

```java
var query = DatabaseQuery.builder(MyEntity.class)
      .property(MyEntity::isActive).equalTo(true)
      .orderBy(MyEntity::getName, Order.Direction.ASC)
      .build();

var results = dispatcher.perform(query, ResultStrategy.all());
```


## Installation

```xml
<dependency>
  <groupId>com.filipmikolajzeglen.cqrs</groupId>
  <artifactId>fmz-cqrs-persistence</artifactId>
  <version>2.0.5-SNAPSHOT</version>
</dependency>
```

Use Java 21 and `com.filipmikolajzeglen:fmz-parent:2.0.4`. For local snapshots install the matching dependencies with `mvn clean install` first. If you use GitHub Packages, configure credentials outside the repository. Set the repository URL to the owner and repository hosting the package. The following examples configure Maven and Gradle.

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/filipmikolajzeglen/fmz-cqrs-persistence</url>
  </repository>
</repositories>
```

```groovy
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/filipmikolajzeglen/fmz-cqrs-persistence")
        credentials {
            username = project.findProperty("gpr.secureUser") ?: System.getenv("USERNAME_GITHUB")
            password = project.findProperty("gpr.key") ?: System.getenv("TOKEN_GITHUB")
        }
    }
}
```

Install `fmz-values:1.0.0-SNAPSHOT` and `fmz-cqrs-core:2.0.5-SNAPSHOT` first. Start Docker for `mvn clean install`. [Spring](https://github.com/filipmikolajzeglen/fmz-cqrs-spring) uses `@EnableCqrs` with an `EntityManager` or `EntityManagerFactory`. [Micronaut](https://github.com/filipmikolajzeglen/fmz-cqrs-micronaut) needs an `EntityManager` bean. Both discover the database executors and performers. For manual integration, supply a transaction-bound entity manager and manage the write transaction yourself.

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

## Check JPA transactions at startup

For applications writing through the Spring or Micronaut JPA integration, enable the startup check in `application.properties`.

```properties
fmz.cqrs.jpa.require-transactions=true
```

`JpaTransactionCheck` invokes the managed command transaction interceptor once and checks `EntityManager.isJoinedToTransaction()` inside the transaction. The probe issues no business command or data modification. Startup fails if the interceptor is missing, the framework cannot select a transaction manager or the JPA context does not join that transaction.

The check is off by default and requires the FMZ JPA integration. A standalone `DispatcherRegistry` does not run it. Independently of this setting, dispatching a `DatabaseCommand` or `DatabaseSuperCommand` from a query raises `CommandInQueryException`.

## Transactional outbox

Use the outbox when a notification must survive a restart. Install [fmz/outbox.sql](src/main/resources/fmz/outbox.sql) through your schema migration tool in the same database and schema as the business data. The worker uses resource-local JPA transactions and native SQL tested on PostgreSQL 16 and H2 2.3. It does not create tables.

### Write in the business transaction

```java
import com.filipmikolajzeglen.cqrs.persistence.outbox.EnqueueMessageCommand;

// Inside a command or its executor
var saved = context.execute(DatabaseCommand.create(entity));
var messageId = context.execute(EnqueueMessageCommand.of(
      "example-entity.created.v1", saved.getId().toString()));
```

Spring and Micronaut register `EnqueueMessageCommandExecutor` with their FMZ JPA module. Enqueue before returning from the business command. Enqueuing in `afterCommit` would leave a gap between the two commits. An assembler failure, rollback or failed commit discards both writes. The returned UUID identifies the message, not a delivery confirmation. For a caller-assigned ID use `new EnqueueMessageCommand(new OutboxMessage(id, topic, payload))`. A duplicate primary key fails the insert.

### Durable execution metadata

**Upgrading an existing table** requires [outbox-add-metadata.sql](src/main/resources/fmz/outbox-add-metadata.sql) before starting the new producers or workers. The migration adds the nullable `metadata_json` text column and can run twice. Existing rows and messages from older producers have `NULL`, which reads as an empty map. Fresh installs use the updated [outbox.sql](src/main/resources/fmz/outbox.sql). Upgrade workers before enabling export so older senders cannot discard the new fields.

Configure one [OutboxContext](src/main/java/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxContext.java) bean on the producer in Spring or Micronaut. No bean means no export. This policy applies to every topic on that producer. An `afterCommit` key needs explicit selection here too. Use only technical data intended for all those destinations. Keep sessions, tokens and permissions local and business facts in the event contract.

In plain Java, register the executor with the dispatcher. The example uses an existing JPA transaction, a UUID `requestId` and a serialized `payload`. The executor now obtains the current scope through `DelegatingCommandExecutor`, so call it through the dispatcher.

```java
static final ContextKey<UUID> CORRELATION_ID = ContextKey.of("correlationId", UUID.class);
```

```java
var policy = OutboxContext.of(CORRELATION_ID);
var executor = new EnqueueMessageCommandExecutor(entityManager, policy);
var dispatcher = new DispatcherRegistry(List.of(executor), List.of());
var execution = ExecutionContext.empty().with(CORRELATION_ID, requestId);
var id = dispatcher.withContext(execution)
      .execute(EnqueueMessageCommand.of("example-entity.created.v1", payload));
```

- Both `EnqueueMessageCommand` and `EventPublishCommand` take a snapshot at enqueue time. The same SQL insert writes the ID, topic, payload and selected values. Missing keys are omitted. An empty selection produces SQL `NULL`. A caller-supplied envelope for enqueue must have empty metadata.
- Key names must be unique and match `[A-Za-z][A-Za-z0-9._-]{0,63}`. Supported types are `String`, `UUID`, `Boolean`, `Integer` and `Long`. Values use their text representation in a flat JSON object, for example `{"correlationId":"ca42ad99-cf22-45d2-9920-a2a8da093352"}`. The encoded object is limited to 4096 UTF-8 bytes including escaping. An invalid policy fails at configuration time. A type conflict or oversized snapshot fails before insertion.
- `OutboxSender` receives the same immutable `message.metadata()` map on every attempt, including after a restart. Read it directly from the envelope. The worker does not install it as a thread context. A malformed stored object follows the normal retry limits without blocking the next row. Use `message.id()` for deduplication. Different messages can share one correlation ID.
- `KafkaOutboxSender` sends stored metadata in the optional `fmz-metadata` header. Custom transports must preserve the envelope. [InboxContext](#incoming-execution-context) controls which values enter the receiving scope.

See [OutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxSpec.groovy) and [OutboxMetadataSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxMetadataSpec.groovy).

### Deliver and retry

Provide one `com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender` bean. Route by `message.topic()`, send the text payload and pass `message.id()` as the idempotency key. Return only after acknowledgement and throw on failure. Enable polling on the instances that deliver messages. Producers can leave the worker disabled.

```properties
fmz.cqrs.outbox.enabled=true
fmz.cqrs.outbox.poll-interval-ms=1000
fmz.cqrs.outbox.batch-size=50
fmz.cqrs.outbox.lease-ms=60000
fmz.cqrs.outbox.initial-retry-ms=1000
fmz.cqrs.outbox.max-retry-ms=300000
fmz.cqrs.outbox.max-attempts=0
```

Polling is off by default. The other values above are the defaults. Each poll attempts up to one batch, one row at a time. A short transaction claims a due row with `FOR UPDATE SKIP LOCKED`. Sending runs outside the transaction. Only the current lease owner can record success or failure. After a crash another worker can reclaim the row once `available_at` has passed. Set the sender timeout below the lease duration.

Delivery is **at least once**. A crash after sending and before recording `sent_at` or a slow sender can cause duplicates. Deduplicate by message ID at the receiver. Concurrent workers and retries do not guarantee global ordering. Keep payloads small and avoid secrets.

Retries double the delay up to the cap. `max-attempts=0` retries indefinitely. A positive limit includes the first attempt. On failure at the limit the row gets `failed_at` and stops retrying. Monitor pending age, `attempts`, `last_error_type` and `failed_at`. After fixing the cause, requeue a failed row using its existing ID and a bound parameter.

```sql
UPDATE fmz_outbox
SET failed_at = NULL, last_error_type = NULL, attempts = 0, available_at = CURRENT_TIMESTAMP
WHERE id = ? AND failed_at IS NOT NULL AND sent_at IS NULL AND lease_token IS NULL
```

Sent rows are retained. Apply a retention policy to rows with `sent_at` set. See [OutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxSpec.groovy) and the [application example](https://github.com/filipmikolajzeglen/fmz-cqrs-example).

## Transactional Inbox

Use [inbox.sql](src/main/resources/fmz/inbox.sql) on the receiving side. Keep the primary key `(subscriber_id, message_id)` as the only unique constraint. Use PostgreSQL (tested on 16) or H2 2.3 in PostgreSQL mode (`;MODE=PostgreSQL`). The executor uses `INSERT ... ON CONFLICT DO NOTHING`. Other dialects require an equivalent atomic insert.

The simplest case takes a stable producer UUID and a local command. In this example the payload is a decimal ID. Pass a command directly or supply a factory to skip decoding duplicates.

```java
import com.filipmikolajzeglen.cqrs.persistence.inbox.*;

var command = ProcessInboxMessageCommand.of("creation-log", message,
      () -> new LogCreationCommand(Long.parseLong(message.payload())));
InboxResult result = dispatcher.execute(command);
```

- `PROCESSED` means the insert won and the local command ran through the dispatcher. Use the same JPA transaction and datasource for the receipt, the handler's writes and any outgoing Outbox rows. Let failures escape the transaction.
- `DUPLICATE` skips the factory and command. On PostgreSQL at read committed, a competing insert waits for the other transaction. If that transaction rolls back, the waiting consumer can process the message. Retry transaction errors at the delivery boundary.
- Acknowledge either result **only after the owning transaction commits**. If an outer transaction exists, returning from a nested `execute` is too early. External effects need an Outbox or their own idempotency key.
- Keep the same subscriber ID (1–200 characters) across replicas and restarts. Different subscribers may process the same UUID. Never reuse an ID for different messages, even across topics. Keep receipts through the entire replay and redelivery window. Removing them allows reprocessing.

See [PostgreSQL concurrency tests](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/inbox/InboxSpec.groovy).

### Incoming execution context

The [InboxContext](src/main/java/com/filipmikolajzeglen/cqrs/persistence/inbox/InboxContext.java) policy belongs to the receiver. In Spring and Micronaut register it as a bean. In plain Java pass the same policy to both receiving executors and register them with the dispatcher. Use `ContextKey` from Core and `InboxContext` and `OutboxContext` from the persistence `inbox` and `outbox` packages.

```java
static final ContextKey<UUID> CORRELATION_ID = ContextKey.forAfterCommit("correlationId", UUID.class);
```

```java
var incoming = InboxContext.of(CORRELATION_ID, InboxContext.CAUSATION_ID);
var outgoing = OutboxContext.of(CORRELATION_ID).withCausationId();

var receive = new EventReceiveCommandExecutor(codec, subscriptions, incoming);
var process = new ProcessInboxMessageCommandExecutor(entityManager, incoming);
var enqueue = new EnqueueMessageCommandExecutor(entityManager, outgoing);
```

Each `EventReceiveCommand` and `ProcessInboxMessageCommand` starts with a fresh context before the first interceptor. This includes deliveries with no metadata. The UUID-only overload imports no application values. Pass the whole `OutboxMessage` to keep its metadata. Inside the handler, `contexts` is the injected `ExecutionContextProvider`.

```java
var execution = contexts.current();
UUID messageId = execution.require(InboxContext.MESSAGE_ID);
String subscriber = execution.require(InboxContext.SUBSCRIBER_ID);
Optional<UUID> correlation = execution.find(CORRELATION_ID);
Optional<UUID> cause = execution.find(InboxContext.CAUSATION_ID);
```

- The envelope supplies the message UUID and the local route supplies the subscriber ID. Metadata cannot override them. The default policy imports no application keys. Missing or unlisted keys stay absent. Never use incoming metadata as proof of identity or permissions.
- The receiver accepts `String`, lowercase canonical UUIDs, `true` or `false`, and canonical decimal `Integer` or `Long` text within range. A malformed selected value fails before the Inbox insert. The producer's and receiver's `afterCommit` choices are independent.
- Scope covers routing, the receipt, lazy decoding, the subscriber factory, local commands and nested queries. A duplicate skips payload decoding and the factory. Success, duplicate and failure all restore the previous context. Each new delivery on the same thread starts independently.
- For a chain A → B → C, explicitly import and export `CORRELATION_ID`. With `withCausationId()`, B points to A's message UUID and C points to B's. A root publish has no derived cause. Do not select `causationId` for copying when deriving it. Deduplication always uses subscriber and message ID.

See [InboxContextSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/inbox/InboxContextSpec.groovy).

### Typed events

Define the contract, publish inside a command, register the subscription as a bean, then dispatch the received envelope on the consumer. `LogCreationCommand` is application code.

```java
import com.filipmikolajzeglen.cqrs.core.event.*;
import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommand;

@EventTopic("example.created.v1")
public record ExampleEntityCreatedEvent(long id) implements Event {}
```

```java
UUID messageId = context.execute(EventPublishCommand.of(new ExampleEntityCreatedEvent(id)));

var subscription = EventSubscription.of("creation-log", ExampleEntityCreatedEvent.class,
      event -> new LogCreationCommand(event.id()));

var result = dispatcher.execute(EventReceiveCommand.of("creation-log", message));
```

`EventPublishCommand` serializes the payload into the existing Outbox. `EventReceiveCommand` looks up the subscriber and topic before passing a lazy command factory to the Inbox. The local subscription selects the class to decode. Duplicate routes fail at registration. An unknown route, invalid payload or command failure prevents successful acknowledgement. Resolve poison messages with a retry or dead-letter policy in the transport.

Spring and Micronaut register these executors with JPA and an [EventCodec](src/main/java/com/filipmikolajzeglen/cqrs/persistence/event/EventCodec.java). In plain Java, register `EnqueueMessageCommandExecutor`, `ProcessInboxMessageCommandExecutor`, `EventPublishCommandExecutor` and `EventReceiveCommandExecutor` in the same dispatcher. Supply the codec and subscriptions and wrap execution in a transaction.

### Kafka

`fmz-message-id` is required. `fmz-metadata` is optional and appears once for a nonempty map. It carries a flat JSON object of unique string fields, limited to 4096 UTF-8 bytes. The adapter rejects duplicate headers, null values, malformed UTF-8, invalid names and invalid JSON before dispatch. Older records without this header still work. Review the export policy before upgrading producers because already queued metadata will also travel to Kafka.

The Kafka adapter is optional. Add the client to the application, register the sender as an `OutboxSender` bean, and let the application own the producer and consumer. Use String serializers and deserializers. For a synchronous consumer loop with no outer transaction, one poll can be handled as follows.

```xml
<dependency>
  <groupId>org.apache.kafka</groupId>
  <artifactId>kafka-clients</artifactId>
  <version>4.1.2</version>
</dependency>
```

```java
import java.time.Duration;

import com.filipmikolajzeglen.cqrs.persistence.kafka.*;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender;

OutboxSender sender = new KafkaOutboxSender(producer);
```

```java
var records = consumer.poll(Duration.ofSeconds(1));
for (var record : records) {
   dispatcher.execute(KafkaInbox.receive("creation-log", record));
}
if (!records.isEmpty()) {
   consumer.commitSync();
}
```

- Set `acks=all`. The sender waits for the send future. Keep the producer's blocking and delivery timeouts within the Outbox lease. The default key is the UUID. A second constructor accepts a key function for partitioning. The UTF-8 header `fmz-message-id` always carries the UUID, independently of the key and offset.
- Disable auto-commit (`enable.auto.commit=false`). On failure stop the loop and restart from committed offsets, or explicitly seek back before polling again. Never commit past a failed record. A crash between database commit and offset commit can replay the batch safely.
- For raw messages `KafkaInbox.message(record)` returns the envelope. Missing, invalid or multiple ID headers fail before dispatch. [KafkaDeliverySpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/kafka/KafkaDeliverySpec.groovy) runs Kafka 4.1.2 and PostgreSQL in Docker and verifies two offsets with one business effect.

See the [producer](https://kafka.apache.org/41/javadoc/org/apache/kafka/clients/producer/KafkaProducer.html) and [consumer](https://kafka.apache.org/41/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html) APIs.

## Filters and optional arguments

Pass `com.filipmikolajzeglen.values.Input` through DTOs and resolve `Choice` where the default is defined. The optional step applies to the next comparison only, preserving preceding `not()` and `then(...)`. It also accepts nullable arguments and `Optional`.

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

| Input | `equalTo` | `in` | `columns` |
| --- | --- | --- | --- |
| `Input.omitted()` | Skip | Skip | Keep selection |
| `Input.of(null)` | `IS NULL`, negated `IS NOT NULL` | Reject | Reject |
| `Input.of(List.of())` | — | No matches | Keep selection |
| Value | Compare, including false | Filter by the collection | Select fields |

An empty `Optional` skips the comparison. A supplied empty collection in `in` matches nothing, including `inIfPresent(Optional.of(List.of()))`. A null element in a collection includes SQL NULL. Use `isNull()` for a scalar. Built queries copy restrictions and IN collections. Keep data captured by custom predicates immutable.

### Range comparisons

Use `lessThan` (`<`), `lessThanOrEqualTo` (`<=`), `greaterThan` (`>`) or `greaterThanOrEqualTo` (`>=`). Combine two bounds on one property for a range. This video catalog query selects videos longer than 5 minutes and at most 12 minutes long.

```java
Input<VideoDuration> maxDuration = Input.of(new VideoDuration(12));
var query = DatabaseQuery.builder(Video.class)
      .property(Video::getDuration).greaterThan(new VideoDuration(5))
      .property(Video::getDuration).optionally().lessThanOrEqualTo(maxDuration)
      .build();
```

Use a bound of the property's type that implements `Comparable`, such as a number, a date or a value object mapped with a JPA converter. The database compares the stored column values. The same `not()` and `then(...)` paths work as for `equalTo`.

- A plain comparison requires a bound. With `optionally()`, `Input.omitted()`, `Optional.empty()` and a nullable variable holding `null` skip just that bound.
- An explicit `Input.of(null)` fails before SQL execution. Use `isNull()` for a column containing `NULL`. Range predicates, including negated ones, exclude such rows.

## Domain values and projections

For one column extend `ValueConverter<ExampleMinutes, Integer>` with a public no-arg constructor calling `super(ExampleMinutes::value, ExampleMinutes::new)`. Add `@Converter` to that class and `@Convert(converter = ExampleMinutesConverter.class)` to the field. Filter on the Java attribute type. A selected attribute remains a VO. Unwrap public ID wrappers if JPA generates a `Long`.

```java
var query = DatabaseQuery.builder(ExampleEntity.class)
      .select(ExampleEntity::getMinutes)
      .property(ExampleEntity::getMinutes).equalTo(new ExampleMinutes(15))
      .build();
```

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

- Without `select` or after `selectAll()`, JPA returns full entities. A second `select` replaces the previous selection. `select(getters)` requires at least one field. With `optionally().columns(columns)`, omission and empty collections preserve the current selection. `select(Optional)` follows the same rule.
- `DatabaseQueryPerformer` populates only selected basic fields in a fresh unmanaged instance. Other fields retain constructor defaults. Use a no-argument constructor and JPA field access or setters. Unknown fields, associations, nested paths and duplicate fields are rejected. **Never persist or merge partial entities.**
- Filtering and sorting on other fields remains possible. With `all()` the SQL above selects only `label` and `minutes`. For DTOs use [QueryAssembler](https://github.com/filipmikolajzeglen/fmz-assemblers). Direct `into(Record.class)` and `asTuple()` use `DatabaseProjectionQueryPerformer`. See [PostgreSQL examples](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseProjectionSpec.groovy).

## Bulk updates and migration to 2.0.5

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

int changed = dispatcher.execute(superCommand);
```

```java
DatabaseQuery<MyEntity> scoped = DatabaseQuery.builder(MyEntity.class)
    .property(MyEntity::getOwnerId).equalTo(ownerId)
    .property(MyEntity::getId).in(allowedIds)
    .property(MyEntity::getName).optionally().equalTo(name)
    .build();

int changed = dispatcher.execute(DatabaseSuperCommand.update(MyEntity.class)
    .set(MyEntity::setActive, true).where(scoped));
```

Use `where(DatabaseQuery)` with restrictions for the same entity. Missing predicates, empty assignments and missing filters fail before SQL. Use `allRows()` only to authorize a table-wide update. Always supply ownership restrictions independently of optional fields. A custom predicate can match every row.

Run `DatabaseSuperCommandExecutor` in a write transaction. Criteria updates bypass managed instances and per-entity version checks. Flush pending changes first, then clear or refresh affected instances before reading them again.

## Ordering and pagination

`all`, `first`, `paged`, `sliced` and `cursor` accept ordering. Allow only known client keys. Client order comes first, then query defaults from `orderBy` or `withFallbackOrderBy`, then remaining ID fields in ascending order. The first direction wins for duplicate keys. SQL orders rows before limiting them.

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

```java
OrderedResultStrategy<MyEntity, ?> resultStrategy = ResultStrategy.<MyEntity>all()
    .orderedByAsc("name")
    .orderedByDesc("createdAt");

List<Order> orders = resultStrategy.getOrders();
for (Order order : orders) {
    System.out.println(order.getProperty() + " " + order.getDirection());
}
```

`paged(page, size)` fetches the page and a separate count. Total elements use `long`. A page count exceeding `int` fails explicitly. `sliced(offset, limit)` reads an extra row without counting. `count` and `exist` skip row materialization.

## Bidirectional keyset pagination


```java
CursorResult<MyEntity> first = dispatcher.perform(query, ResultStrategy.cursor(20));
if (first.hasNext()) {
    var second = dispatcher.perform(query, ResultStrategy.cursor(20, first.getNextCursor()));
    if (second.hasPrevious()) {
        var back = dispatcher.perform(query, ResultStrategy.cursor(20, second.getPreviousCursor()));
    }
}
```



The token carries the direction. Use the same query, filters and ordering for every call. The previous token starts **before the first visible row** and the next token starts **after the last visible row**. Both pages use the original display order. A missing neighbour has a null token. Check `hasPrevious()` and `hasNext()` before continuing. Start with `cursor(limit)`. The two-argument form rejects blank or null tokens. A different limit selects the nearest rows in that direction.

`CursorResult` has immutable content, a limit and two optional directions. It has no total count or page index. Every call reads current data. Changing sort keys between calls may move a row across a boundary.

Each call runs one bounded statement with up to `limit + 1` rows and no `OFFSET` or `COUNT`. For backward reads, JPA reverses comparisons, sort directions and null ordering. It removes the extra row and restores display order before assembly. ASC places nulls last and DESC first. A continuation uses an `EXISTS` subquery in the same statement to check the opposite side with current filters, even after deleting the boundary row. Keep restriction builders repeatable. Empty results have neither token. Align indexes with filters and ordering.

SQL also selects missing ordering keys. Partial entities, tuples and DTOs expose only the requested fields. Use basic attributes, including each basic part of an `@IdClass`. Embedded IDs, associations and collections are unsupported. Keys include strings, numbers, booleans, enums, UUIDs and common `java.time` types. For a VO, use explicit `@Convert` on the field or getter with a stateless, public no-argument converter directly extending `ValueConverter<V, C>` with a supported scalar column type.

**Tokens contain readable sort values, including hidden fields.** The format is unsigned, unpadded URL-safe Base64 up to 16,384 characters. The performer verifies entity and effective ordering. Authorization and filters must be applied on every request. Cap external limits and protect the token when confidentiality or integrity is required. [PostgreSQL regression tests](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseCursorSpec.groovy)


## Mentorship

Paweł 'nivertius' Płazieński — [Perfectable](https://source.perfectable.org/)
