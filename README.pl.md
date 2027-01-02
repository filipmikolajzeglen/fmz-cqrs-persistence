# FMZ CQRS Persistence

[English](README.md) · **Polski**

Do odczytu służy `DatabaseQuery`, do pojedynczej zmiany `DatabaseCommand`, a do aktualizacji zbiorczej `DatabaseSuperCommand`. Moduł korzysta z JPA 3.2. Testy obejmują Hibernate i PostgreSQL 16. W aplikacji najprościej skorzystać ze wstrzykniętego `Dispatcher`.

```java
var query = DatabaseQuery.builder(MyEntity.class)
      .property(MyEntity::isActive).equalTo(true)
      .orderBy(MyEntity::getName, Order.Direction.ASC)
      .build();

var results = dispatcher.perform(query, ResultStrategy.all());
```

## Instalacja

```xml
<dependency>
  <groupId>com.filipmikolajzeglen.cqrs</groupId>
  <artifactId>fmz-cqrs-persistence</artifactId>
  <version>2.0.5-SNAPSHOT</version>
</dependency>
```

Użyj Javy 21 i `com.filipmikolajzeglen:fmz-parent:2.0.4`. Przy lokalnych wersjach SNAPSHOT zainstaluj najpierw zależności przez `mvn clean install`. Jeśli korzystasz z GitHub Packages, skonfiguruj dane dostępowe poza projektem. W adresie wskaż właściciela i repozytorium publikujące pakiet. Poniższe przykłady pokazują konfigurację Mavena i Gradle.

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

Najpierw zainstaluj `fmz-values:1.0.0-SNAPSHOT` i `fmz-cqrs-core:2.0.5-SNAPSHOT`. Uruchom Docker przed `mvn clean install`. [Spring](https://github.com/filipmikolajzeglen/fmz-cqrs-spring) używa `@EnableCqrs` z `EntityManager` lub `EntityManagerFactory`. [Micronaut](https://github.com/filipmikolajzeglen/fmz-cqrs-micronaut) potrzebuje beana `EntityManager`. Oba adaptery rejestrują executory i performery bazodanowe. Przy integracji ręcznej przekaż menedżera encji powiązanego z transakcją i samodzielnie zapewnij transakcję zapisu.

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

## Kontrola transakcji JPA przy starcie

Jeśli aplikacja zapisuje dane przez integrację JPA ze Springiem lub Micronautem, włącz kontrolę przy starcie w `application.properties`.

```properties
fmz.cqrs.jpa.require-transactions=true
```

`JpaTransactionCheck` wywołuje raz zarządzany przez kontener interceptor transakcyjny komend. Wewnątrz transakcji sprawdza `EntityManager.isJoinedToTransaction()`. Próba nie wykonuje komendy biznesowej ani nie modyfikuje danych. Start aplikacji kończy się błędem, gdy brakuje interceptora, framework nie może wybrać menedżera transakcji lub kontekst JPA nie dołącza do transakcji.

Kontrola jest domyślnie wyłączona i wymaga integracji JPA w FMZ. Sam `DispatcherRegistry` jej nie uruchamia. Niezależnie od tego ustawienia próba uruchomienia `DatabaseCommand` lub `DatabaseSuperCommand` z zapytania przez dispatcher powoduje `CommandInQueryException`.

## Transactional Outbox

Jeżeli powiadomienie ma przetrwać restart, zapisz je w tabeli outbox. Wykonaj [fmz/outbox.sql](src/main/resources/fmz/outbox.sql) w ramach migracji w tej samej bazie i schemacie co dane biznesowe. Proces wysyłający używa lokalnych transakcji JPA (`RESOURCE_LOCAL`) i natywnego SQL sprawdzonego na PostgreSQL 16 i H2 2.3. Nie tworzy tabel.

### Zapis w transakcji biznesowej

```java
import com.filipmikolajzeglen.cqrs.persistence.outbox.EnqueueMessageCommand;

// Inside a command or its executor
var saved = context.execute(DatabaseCommand.create(entity));
var messageId = context.execute(EnqueueMessageCommand.of(
      "example-entity.created.v1", saved.getId().toString()));
```

Spring i Micronaut rejestrują `EnqueueMessageCommandExecutor` wraz z modułem JPA w FMZ. Zleć zapis przed powrotem z komendy biznesowej. Wywołanie go w `afterCommit` zostawiłoby lukę między dwoma zatwierdzeniami. Błąd assemblera, wycofanie lub nieudane zatwierdzenie anuluje oba zapisy. Zwrócony UUID identyfikuje wiadomość. Potwierdzenie wysyłki następuje osobno. Aby nadać własny identyfikator, użyj `new EnqueueMessageCommand(new OutboxMessage(id, topic, payload))`. Powtórzenie klucza głównego powoduje błąd zapisu.

### Trwałe metadane wykonania

**Jeśli tabela już istnieje**, wykonaj [outbox-add-metadata.sql](src/main/resources/fmz/outbox-add-metadata.sql), zanim uruchomisz nowe wersje producentów i procesów wysyłających. Migracja dodaje opcjonalną kolumnę tekstową `metadata_json` i można ją powtórzyć. Stare rekordy i wiadomości od starszych producentów zawierają `NULL`, który przy odczycie daje pustą mapę. Przy nowej instalacji wystarczy zaktualizowany [outbox.sql](src/main/resources/fmz/outbox.sql). Zaktualizuj procesy wysyłające przed włączeniem eksportu, aby wcześniejsze wersje nie pominęły nowych pól.

W Springu i Micronaucie zarejestruj po stronie producenta jeden bean [OutboxContext](src/main/java/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxContext.java). Domyślnie lista eksportu jest pusta. Obejmuje wszystkie tematy tego producenta. Klucze `afterCommit` również trzeba wybrać jawnie. Wybieraj tylko dane techniczne przeznaczone dla wszystkich tych odbiorców. Sesje, tokeny i uprawnienia pozostaw lokalnie, a fakty biznesowe umieść w kontrakcie zdarzenia.

W czystej Javie zarejestruj executor w dispatcherze. Przykład zakłada aktywną transakcję JPA, identyfikator `requestId` typu UUID oraz gotowy tekst `payload`. Executor pobiera teraz bieżący zakres przez `DelegatingCommandExecutor`, dlatego wywołuj go przez dispatcher.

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

- Zarówno `EnqueueMessageCommand`, jak i `EventPublishCommand` zapamiętują wartości z chwili dodania wiadomości do kolejki. Jeden `INSERT` zapisuje identyfikator, temat, treść i wybrane metadane. Brakujące klucze są pomijane. Pusty zestaw daje SQL `NULL`. Koperta przekazana przy tworzeniu komendy musi mieć puste metadane.
- Nazwy kluczy muszą być unikalne i pasować do `[A-Za-z][A-Za-z0-9._-]{0,63}`. Obsługiwane typy to `String`, `UUID`, `Boolean`, `Integer` i `Long`. Wartości zapisujemy jako tekst w płaskim obiekcie JSON, np. `{"correlationId":"ca42ad99-cf22-45d2-9920-a2a8da093352"}`. Limit całego obiektu po zakodowaniu wynosi 4096 bajtów UTF-8. Błędna deklaracja kluczy przerywa konfigurację. Konflikt typów lub przekroczenie limitu powoduje błąd przed zapisem.
- `OutboxSender` otrzymuje tę samą niezmienną mapę `message.metadata()` przy każdej próbie, również po restarcie. Odczytuj ją z koperty. Proces wysyłający nie ustawia jej jako kontekstu wątku. Błędny JSON w bazie podlega regułom ponowień i nie blokuje następnego rekordu. Do deduplikacji używaj `message.id()`. Wiele wiadomości może mieć tę samą korelację.
- `KafkaOutboxSender` przekazuje zapisane metadane w opcjonalnym nagłówku `fmz-metadata`. Własny transport powinien zachować kopertę. [InboxContext](#kontekst-odebranej-wiadomości) określa, które wartości trafią do kontekstu odbiorcy.

Zobacz [OutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxSpec.groovy) i [OutboxMetadataSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxMetadataSpec.groovy).

### Wysyłka i ponawianie

Zarejestruj jeden bean `com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender`. Wybierz odbiorcę według `message.topic()`, wyślij tekstową treść i przekaż `message.id()` jako klucz idempotencji. Zakończ metodę dopiero po potwierdzeniu odbioru. Przy błędzie zgłoś wyjątek. Włącz odpytywanie bazy na instancjach wysyłających wiadomości. Instancje, które tylko zapisują wiadomości, mogą pozostawić wysyłkę wyłączoną.

```properties
fmz.cqrs.outbox.enabled=true
fmz.cqrs.outbox.poll-interval-ms=1000
fmz.cqrs.outbox.batch-size=50
fmz.cqrs.outbox.lease-ms=60000
fmz.cqrs.outbox.initial-retry-ms=1000
fmz.cqrs.outbox.max-retry-ms=300000
fmz.cqrs.outbox.max-attempts=0
```

Odpytywanie jest domyślnie wyłączone. Pozostałe wartości powyżej to ustawienia domyślne. W jednym cyklu proces obsługuje maksymalnie jedną partię, po jednej wiadomości. Krótka transakcja rezerwuje gotowy rekord przez `FOR UPDATE SKIP LOCKED`. Wysyłka odbywa się poza transakcją. Tylko właściciel bieżącej rezerwacji może zapisać sukces lub błąd. Po awarii inna instancja może przejąć rekord po upływie `available_at`. Ustaw limit czasu wysyłki krótszy niż okres rezerwacji.

Model dostarczenia to **co najmniej raz**. Awaria po wysyłce przed zapisem `sent_at` lub zbyt wolna wysyłka mogą spowodować duplikat. Odbiorca powinien rozpoznawać powtórzenia po ID wiadomości. Równoległe instancje i ponowienia nie zapewniają globalnej kolejności. Zapisuj niewielkie wiadomości bez sekretów.

Po błędzie odstęp między próbami podwaja się do ustawionego maksimum. `max-attempts=0` oznacza ponawianie bez limitu. Dodatni limit obejmuje pierwszą próbę. Po błędzie przy osiągniętym limicie proces ustawia `failed_at` i wstrzymuje wysyłkę tego rekordu. Monitoruj wiek oczekujących wiadomości, `attempts`, `last_error_type` i `failed_at`. Po usunięciu przyczyny można wznowić wysyłkę, przekazując dotychczasowe ID jako parametr.

```sql
UPDATE fmz_outbox
SET failed_at = NULL, last_error_type = NULL, attempts = 0, available_at = CURRENT_TIMESTAMP
WHERE id = ? AND failed_at IS NOT NULL AND sent_at IS NULL AND lease_token IS NULL
```

Wysłane rekordy pozostają w bazie. Ustal okres przechowywania rekordów z ustawionym `sent_at`. Zobacz [OutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/outbox/OutboxSpec.groovy) i [przykład aplikacji](https://github.com/filipmikolajzeglen/fmz-cqrs-example).

## Transactional Inbox

Po stronie odbiorcy wykonaj [inbox.sql](src/main/resources/fmz/inbox.sql). Klucz główny `(subscriber_id, message_id)` powinien być jedynym ograniczeniem unikalności. Użyj PostgreSQL (testy na wersji 16) lub H2 2.3 w trybie PostgreSQL (`;MODE=PostgreSQL`). Executor wykonuje `INSERT ... ON CONFLICT DO NOTHING`. Inne dialekty wymagają odpowiednika tej atomowej operacji.

W najprostszym przypadku wystarczą stały UUID od nadawcy i lokalna komenda. Tu treścią wiadomości jest liczbowy identyfikator. Możesz przekazać gotową komendę lub fabrykę, by pominąć dekodowanie duplikatów.

```java
import com.filipmikolajzeglen.cqrs.persistence.inbox.*;

var command = ProcessInboxMessageCommand.of("creation-log", message,
      () -> new LogCreationCommand(Long.parseLong(message.payload())));
InboxResult result = dispatcher.execute(command);
```

- `PROCESSED` oznacza, że udało się dodać wpis, a dispatcher wykonał lokalną komendę. Zapis odbioru, zmiany biznesowe i ewentualne wpisy Outbox muszą korzystać z jednej transakcji JPA i tego samego źródła danych. Pozwól, by wyjątek przerwał transakcję.
- `DUPLICATE` pomija fabrykę i komendę. W PostgreSQL z izolacją read committed konkurencyjny zapis czeka na zakończenie pierwszej transakcji. Po jej wycofaniu drugi odbiorca może przetworzyć wiadomość. Błędy transakcji obsłuż przez ponowienie odbioru.
- Oba wyniki potwierdź brokerowi **dopiero po zatwierdzeniu całej transakcji**. Gdy istnieje transakcja zewnętrzna, powrót z zagnieżdżonego `execute` jest zbyt wczesny. Operacje zewnętrzne wymagają Outboxa lub własnego klucza idempotencji.
- Zachowaj ten sam identyfikator odbiorcy (1–200 znaków) we wszystkich replikach i po restarcie. Różni odbiorcy mogą obsłużyć ten sam UUID. Każda nowa wiadomość wymaga nowego UUID, również pomiędzy tematami. Przechowuj wpisy przez cały okres możliwych ponowień i odtwarzania historii. Usunięcie wpisu umożliwia ponowne przetworzenie.

Zobacz [testy współbieżności w PostgreSQL](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/inbox/InboxSpec.groovy).

### Kontekst odebranej wiadomości

Odbiorca określa własne reguły [InboxContext](src/main/java/com/filipmikolajzeglen/cqrs/persistence/inbox/InboxContext.java). W Springu i Micronaucie zarejestruj bean. W czystej Javie przekaż tę samą konfigurację obu executorom odbioru i zarejestruj je w dispatcherze. `ContextKey` pochodzi z Core, a `InboxContext` i `OutboxContext` z pakietów `inbox` i `outbox` w Persistence.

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

Każda komenda `EventReceiveCommand` i `ProcessInboxMessageCommand` otrzymuje własny kontekst przed pierwszym interceptorem. Dotyczy to również wiadomości bez metadanych. Wariant z samym UUID pomija atrybuty aplikacji. Aby je zachować, przekaż całą kopertę `OutboxMessage`. W kodzie odbiorcy `contexts` oznacza wstrzyknięty `ExecutionContextProvider`.

```java
var execution = contexts.current();
UUID messageId = execution.require(InboxContext.MESSAGE_ID);
String subscriber = execution.require(InboxContext.SUBSCRIBER_ID);
Optional<UUID> correlation = execution.find(CORRELATION_ID);
Optional<UUID> cause = execution.find(InboxContext.CAUSATION_ID);
```

- UUID wiadomości pochodzi z koperty, a identyfikator odbiorcy z lokalnej konfiguracji. Metadane nie mogą ich nadpisać. Domyślna lista importu jest pusta. Brakujące i niewybrane klucze pozostają nieobecne. Metadane nadawcy nie potwierdzają tożsamości ani uprawnień.
- Odbiorca obsługuje `String`, UUID w kanonicznym zapisie małymi literami, `true` lub `false` oraz kanoniczny zapis dziesiętny w zakresie `Integer` lub `Long`. Nieprawidłowa wartość wybranego klucza powoduje błąd przed zapisem w Inboxie. Nadawca i odbiorca niezależnie ustalają zasady `afterCommit`.
- Zakres obejmuje wybór subskrypcji, zapis odbioru, leniwe dekodowanie, fabrykę subskrybenta, komendy i zagnieżdżone zapytania. Duplikat pomija dekodowanie treści i wywołanie fabryki. Po sukcesie, duplikacie i wyjątku wraca poprzedni kontekst. Kolejna dostawa na tym samym wątku zaczyna od własnych danych.
- Dla łańcucha A → B → C włącz import i eksport `CORRELATION_ID`. Z `withCausationId()` wiadomość B wskazuje UUID wiadomości A, a C wskazuje UUID wiadomości B. Pierwsza publikacja poza odbiorem nie ma wyliczonej przyczyny. Przy wyliczaniu nie wybieraj `causationId` do kopiowania. Kluczem deduplikacji pozostają identyfikatory odbiorcy i wiadomości.

Zobacz [InboxContextSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/inbox/InboxContextSpec.groovy).

### Typowane zdarzenia

Zdefiniuj kontrakt, zleć publikację w komendzie, zarejestruj subskrypcję jako bean i przekaż odebraną wiadomość do dispatchera odbiorcy. Komendę `LogCreationCommand` dostarcza aplikacja.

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

`EventPublishCommand` serializuje zdarzenie i zapisuje je w istniejącym Outboksie. `EventReceiveCommand` wyszukuje odbiorcę i temat, po czym przekazuje do Inboxa fabrykę uruchamianą po udanym zapisie. Klasa do dekodowania pochodzi z lokalnej subskrypcji. Podwójna rejestracja tego samego powiązania kończy się błędem. Nieznana subskrypcja, błędna treść lub wyjątek komendy nie pozwalają potwierdzić odbioru. W warstwie transportu ustal zasady ponowień i odkładania wiadomości, których nie da się przetworzyć.

Spring i Micronaut rejestrują executory z JPA i [EventCodec](src/main/java/com/filipmikolajzeglen/cqrs/persistence/event/EventCodec.java). W czystej Javie zarejestruj `EnqueueMessageCommandExecutor`, `ProcessInboxMessageCommandExecutor`, `EventPublishCommandExecutor` i `EventReceiveCommandExecutor` w jednym dispatcherze. Przekaż kodek i subskrypcje, a wykonanie obejmij transakcją.

### Kafka

`fmz-message-id` jest wymagany. Opcjonalny `fmz-metadata` występuje raz dla niepustej mapy. Zawiera płaski obiekt JSON z unikalnymi polami tekstowymi o łącznym rozmiarze do 4096 bajtów UTF-8. Adapter odrzuca powtórzone nagłówki FMZ, wartości `null`, błędny UTF-8, niepoprawne nazwy i błędny JSON przed wywołaniem dispatchera. Starsze rekordy bez tego nagłówka nadal działają. Przed aktualizacją nadawcy sprawdź reguły eksportu, bo do Kafki trafią także metadane wiadomości już oczekujących w Outboxie.

Adapter Kafki jest opcjonalny. Dodaj klienta do aplikacji i zarejestruj nadawcę jako bean `OutboxSender`. Aplikacja zarządza cyklem życia producenta i konsumenta. Użyj serializacji i deserializacji typu String. Tak może wyglądać obsługa jednej partii w synchronicznej pętli konsumenta bez transakcji zewnętrznej.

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

- Ustaw `acks=all`. Nadawca czeka na wynik wysyłki. Dobierz limity czasu blokowania i dostarczenia tak, aby mieściły się w czasie rezerwacji wpisu Outbox. Domyślny klucz to UUID. Drugi konstruktor przyjmuje funkcję wyboru klucza partycjonowania. Nagłówek `fmz-message-id` zawsze przenosi UUID w UTF-8, niezależnie od klucza i offsetu.
- Wyłącz automatyczne zatwierdzanie (`enable.auto.commit=false`). Po błędzie przerwij pętlę i wznów od zatwierdzonych offsetów albo przed kolejnym odczytem jawnie cofnij pozycję konsumenta. Nie zatwierdzaj pozycji za błędnym rekordem. Po awarii między zatwierdzeniem bazy i offsetu można bezpiecznie powtórzyć partię.
- Dla zwykłych wiadomości `KafkaInbox.message(record)` zwraca kopertę. Brak, błędna wartość lub powtórzenie nagłówka ID powoduje błąd przed uruchomieniem komendy. [KafkaDeliverySpec](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/kafka/KafkaDeliverySpec.groovy) uruchamia Kafkę 4.1.2 i PostgreSQL w Dockerze i sprawdza jeden efekt biznesowy dla dwóch offsetów.

Zobacz API [producenta](https://kafka.apache.org/41/javadoc/org/apache/kafka/clients/producer/KafkaProducer.html) i [konsumenta](https://kafka.apache.org/41/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html).

## Filtry i argumenty opcjonalne

Przekazuj `com.filipmikolajzeglen.values.Input` przez DTO. `Choice` rozstrzygaj w miejscu, które zna regułę domyślną. Krok opcjonalny dotyczy tylko następnego porównania, z zachowaniem wcześniejszego `not()` i `then(...)`. Przyjmuje również argumenty dopuszczające `null` oraz `Optional`.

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

| Argument | `equalTo` | `in` | `columns` |
| --- | --- | --- | --- |
| `Input.omitted()` | Pomiń | Pomiń | Zachowaj wybór |
| `Input.of(null)` | `IS NULL`, po negacji `IS NOT NULL` | Błąd | Błąd |
| `Input.of(List.of())` | — | Brak dopasowań | Zachowaj wybór |
| Wartość | Porównaj, również `false` | Filtruj według kolekcji | Wybierz pola |

Pusty `Optional` pomija porównanie. Podana pusta kolekcja w `in` nie pasuje do żadnego wiersza, również w `inIfPresent(Optional.of(List.of()))`. Element `null` w kolekcji obejmuje SQL NULL. Dla pojedynczego pola użyj `isNull()`. Gotowe zapytanie kopiuje listę ograniczeń i kolekcje IN. Dane przechwytywane przez własne predykaty powinny być niemodyfikowalne.

### Porównania zakresowe

Użyj `lessThan` (`<`), `lessThanOrEqualTo` (`<=`), `greaterThan` (`>`) lub `greaterThanOrEqualTo` (`>=`). Dwie granice na tej samej właściwości tworzą przedział. W katalogu wideo poniższe zapytanie wybiera filmy dłuższe niż 5 minut i trwające najwyżej 12 minut.

```java
Input<VideoDuration> maxDuration = Input.of(new VideoDuration(12));
var query = DatabaseQuery.builder(Video.class)
      .property(Video::getDuration).greaterThan(new VideoDuration(5))
      .property(Video::getDuration).optionally().lessThanOrEqualTo(maxDuration)
      .build();
```

Podaj granicę typu właściwości implementującego `Comparable`, np. liczbę, datę lub obiekt wartości z konwerterem JPA. Porównanie wykonuje baza na podstawie wartości w kolumnie. `not()` i ścieżki z `then(...)` działają jak przy `equalTo`.

- Bez `optionally()` granica jest wymagana. Dla opcjonalnego porównania `Input.omitted()`, `Optional.empty()` i zmienna o wartości `null` pomijają daną granicę.
- Jawne `Input.of(null)` powoduje błąd przed wysłaniem SQL. Dla kolumny z `NULL` użyj `isNull()`. Porównania zakresowe, także po negacji, pomijają takie wiersze.

## Wartości domenowe i projekcje

Dla jednej kolumny rozszerz `ValueConverter<ExampleMinutes, Integer>`. W publicznym konstruktorze bez argumentów wywołaj `super(ExampleMinutes::value, ExampleMinutes::new)`. Oznacz klasę przez `@Converter`, a pole przez `@Convert(converter = ExampleMinutesConverter.class)`. Filtruj po typie atrybutu z Javy. Pobrana wartość zachowuje typ VO. Jeśli JPA generuje `Long`, rozpakuj publiczny identyfikator przy tworzeniu filtra.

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

- Bez `select` lub po `selectAll()` JPA zwraca pełne encje. Kolejne `select` zastępuje wybór. `select(getters)` wymaga przynajmniej jednego pola. Przy `optionally().columns(columns)` pominięcie i pusta kolekcja zachowują aktualny wybór. To samo dotyczy `select(Optional)`.
- `DatabaseQueryPerformer` wypełnia wybrane pola podstawowe w nowej, niezarządzanej instancji. Pozostałe zachowują wartości domyślne konstruktora. Potrzebny jest konstruktor bezargumentowy i dostęp do pól JPA lub settery. Nieznane pola, relacje, zagnieżdżone ścieżki i duplikaty są odrzucane. **Częściowych encji nie zapisuj ani nie przekazuj do merge.**
- Filtrowanie i sortowanie może używać innych pól. Dla `all()` powyższy SQL pobiera tylko `label` i `minutes`. Do DTO użyj [QueryAssembler](https://github.com/filipmikolajzeglen/fmz-assemblers). Bezpośrednie `into(Record.class)` i `asTuple()` obsługuje `DatabaseProjectionQueryPerformer`. Zobacz [przykłady PostgreSQL](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseProjectionSpec.groovy).

## Aktualizacje zbiorcze i migracja do 2.0.5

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

Użyj `where(DatabaseQuery)` z ograniczeniami dla tej samej encji. Brak predykatu, przypisań lub filtrów powoduje błąd przed SQL. `allRows()` jawnie zezwala na aktualizację całej tabeli. Ograniczenia właściciela przekaż niezależnie od opcjonalnych filtrów. Własny predykat może pasować do wszystkich wierszy.

Uruchamiaj `DatabaseSuperCommandExecutor` w transakcji zapisu. Aktualizacja zbiorcza pomija zarządzane instancje i sprawdzanie wersji poszczególnych encji. Najpierw wykonaj `flush` bieżących zmian. Po aktualizacji wyczyść kontekst lub odśwież zmienione encje przed ponownym odczytem.

## Sortowanie i stronicowanie

`all`, `first`, `paged`, `sliced` i `cursor` obsługują sortowanie. Zezwalaj tylko na znane klucze klienta. Najpierw obowiązuje kolejność klienta, potem `orderBy` lub `withFallbackOrderBy` zapytania, a na końcu pozostałe pola ID rosnąco. Przy powtórzeniu klucza wygrywa pierwszy kierunek. SQL sortuje wiersze przed ograniczeniem wyniku.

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

`paged(page, size)` pobiera stronę i oddzielnie liczy wyniki. Liczba elementów ma typ `long`. Przekroczenie zakresu `int` dla liczby stron powoduje błąd. `sliced(offset, limit)` odczytuje dodatkowy wiersz bez zliczania. `count` i `exist` pomijają tworzenie obiektów wynikowych.

## Paginacja kursorowa w obu kierunkach


```java
CursorResult<MyEntity> first = dispatcher.perform(query, ResultStrategy.cursor(20));
if (first.hasNext()) {
    var second = dispatcher.perform(query, ResultStrategy.cursor(20, first.getNextCursor()));
    if (second.hasPrevious()) {
        var back = dispatcher.perform(query, ResultStrategy.cursor(20, second.getPreviousCursor()));
    }
}
```


Token zawiera kierunek. Przy każdym wywołaniu zachowaj zapytanie, filtry i sortowanie. Poprzedni kursor wskazuje zakres **przed pierwszym widocznym wierszem**, a następny **za ostatnim widocznym wierszem**. Obie strony zachowują kolejność prezentacji. Brak sąsiedniej strony oznacza `null`. Sprawdzaj `hasPrevious()` oraz `hasNext()`. Zacznij od `cursor(limit)`. Wersja dwuargumentowa odrzuca `null` i pusty token. Po zmianie limitu otrzymasz najbliższe wiersze z wybranej strony granicy.

`CursorResult` zawiera niemodyfikowalną listę, limit i dwa opcjonalne kierunki. Nie podaje liczby wszystkich wyników ani numeru strony. Każde wywołanie czyta aktualne dane. Zmiana kluczy sortowania może przesunąć rekord na inną stronę.


Jedno wywołanie wykonuje jedno polecenie SQL z limitem `limit + 1`, bez `OFFSET` i `COUNT`. Przy cofaniu JPA odwraca porównania, kierunki sortowania i pozycje wartości pustych. Odrzuca dodatkowy wiersz i przywraca kolejność przed mapowaniem. Przy ASC wartości NULL są na końcu, przy DESC na początku. Dla kontynuacji podzapytanie `EXISTS` w tym samym SQL sprawdza drugą stronę z bieżącymi filtrami, także po usunięciu wiersza granicznego. Budowanie predykatów powinno dawać powtarzalny wynik. Pusta strona nie ma kursorów. Dobierz indeksy do filtrów i sortowania.

SQL pobiera także brakujące klucze sortowania. Częściowe encje, krotki i DTO udostępniają tylko wybrane pola. Używaj atrybutów podstawowych, również poszczególnych pól `@IdClass`. Osadzone ID, relacje i kolekcje nie są obsługiwane. Kluczem może być tekst, liczba, boolean, enum, UUID lub popularny typ `java.time`. Przy VO oznacz pole lub getter przez `@Convert`. Użyj publicznej, bezstanowej klasy bezpośrednio rozszerzającej `ValueConverter<V, C>` z publicznym konstruktorem bezargumentowym i obsługiwanym typem kolumny.

**Tokeny zawierają czytelne wartości kluczy, również ukrytych pól.** Format to niepodpisany Base64 bez dopełnienia, bezpieczny dla URL, do 16 384 znaków. Performer sprawdza encję i efektywne sortowanie. Każde żądanie wymaga własnej autoryzacji i zastosowania filtrów. Ogranicz rozmiar strony i zabezpiecz token w aplikacji, jeśli wymagasz poufności lub integralności. [Testy regresyjne PostgreSQL](src/test/groovy/com/filipmikolajzeglen/cqrs/persistence/database/DatabaseCursorSpec.groovy)

## Mentoring

Paweł 'nivertius' Płazieński — [Perfectable](https://source.perfectable.org/)
