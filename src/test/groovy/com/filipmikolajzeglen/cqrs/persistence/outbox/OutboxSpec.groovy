package com.filipmikolajzeglen.cqrs.persistence.outbox

import com.filipmikolajzeglen.cqrs.persistence.DBSpecification

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class OutboxSpec extends DBSpecification {
   def settings = new OutboxSettings(50, 60000, 30000, 60000, 2, 10)
   def delivered = []
   def command = EnqueueMessageCommand.of('created.v1', '{"id":7}')

   @Override
   protected String sqlInitData() {
      getClass().getResource('/fmz/outbox.sql').text
   }

   @Override
   protected Map<String, Object> additionalProperties() {
      java.sql.DriverManager.getConnection(container.jdbcUrl, container.username, container.password).withCloseable { conn ->
         conn.createStatement().withCloseable { it.execute('truncate table fmz_outbox') }
      }
      [:]
   }

   private UUID enqueue(EnqueueMessageCommand request) {
      new EnqueueMessageCommandExecutor(entityManager).execute(request)
   }

   private OutboxWorker worker(Closure send) {
      new OutboxWorker(entityManagerFactory, send as OutboxSender, settings)
   }

   private void expire() {
      entityTransaction.begin()
      entityManager.createNativeQuery("update fmz_outbox set available_at = current_timestamp - interval '1' second").executeUpdate()
      entityTransaction.commit()
   }

   def 'no delivery before commit, on rollback or without an active transaction'() {
      given:
      def relay = worker { delivered << it }
      enqueue(command)

      expect:
      relay.dispatchPending() == 0

      when:
      entityTransaction.rollback()
      enqueue(command)

      then:
      thrown(IllegalStateException)
      relay.dispatchPending() == 0
      delivered.empty

      cleanup:
      relay?.close()
   }

   def 'retry state and stable ID survive worker replacement, success stops redelivery'() {
      given:
      def first = worker { delivered << it; throw new IOException('private payload') }
      def second = worker { delivered << it }
      def id = enqueue(command)
      entityTransaction.commit()

      when:
      def count = first.dispatchPending()
      first.close()

      then:
      count == 1
      second.dispatchPending() == 0
      entityManager.createNativeQuery('select attempts, last_error_type, available_at > current_timestamp from fmz_outbox')
            .singleResult.toList() == [1, 'java.io.IOException', true]

      when:
      expire()

      then:
      second.dispatchPending() == 1
      second.dispatchPending() == 0
      delivered == [command.message, command.message]
      delivered*.id == [id, id]
      entityManager.createNativeQuery('select attempts from fmz_outbox where sent_at is not null and lease_token is null and last_error_type is null').singleResult == 2

      cleanup:
      first?.close()
      second?.close()
   }

   def 'a failing message does not block the rest and reaches the configured attempt limit'() {
      given:
      def relay = worker { message ->
         if (message.id() == command.message.id()) throw new IOException('offline')
         delivered << message
      }
      def other = EnqueueMessageCommand.of('created.v1', 'next')
      enqueue(command)
      enqueue(other)
      entityTransaction.commit()

      expect:
      relay.dispatchPending() == 2
      delivered == [other.message]

      when:
      expire()
      def retries = relay.dispatchPending()
      expire()

      then:
      retries == 1
      relay.dispatchPending() == 0
      entityManager.createNativeQuery('select attempts from fmz_outbox where failed_at is not null and sent_at is null').singleResult == 2

      cleanup:
      relay?.close()
   }

   def 'a worker skips a locked row and later delivers it after the lock is released'() {
      given:
      def relay = worker { delivered << it }
      enqueue(command)
      entityTransaction.commit()
      entityTransaction.begin()
      entityManager.createNativeQuery('select id from fmz_outbox for update').singleResult

      expect:
      relay.dispatchPending() == 0

      when:
      entityTransaction.commit()

      then:
      relay.dispatchPending() == 1
      delivered == [command.message]

      cleanup:
      relay?.close()
   }

   def 'another worker cannot claim a message while its sender is running outside the transaction'() {
      given:
      enqueue(command)
      entityTransaction.commit()
      def started = new CountDownLatch(1)
      def release = new CountDownLatch(1)
      def pool = Executors.newSingleThreadExecutor()
      def first = worker {
         started.countDown()
         assert release.await(10, TimeUnit.SECONDS)
      }
      def second = worker { delivered << it }

      when:
      def task = pool.submit({ first.dispatchPending() } as java.util.concurrent.Callable)
      assert started.await(10, TimeUnit.SECONDS)
      def competing = second.dispatchPending()
      def leased = entityManager.createNativeQuery('select count(*) from fmz_outbox where lease_token is not null').singleResult
      release.countDown()

      then:
      competing == 0 && leased == 1
      task.get(10, TimeUnit.SECONDS) == 1
      delivered.empty
      second.dispatchPending() == 0

      cleanup:
      release.countDown()
      pool.shutdownNow()
      first?.close()
      second?.close()
   }

   def 'a crashed worker loses its expired lease and cannot overwrite the next attempt'() {
      given:
      enqueue(command)
      entityTransaction.commit()
      def store = new OutboxStore(entityManagerFactory)
      def stale = store.claim(60000)

      when:
      expire()
      def owner = store.claim(60000)

      then:
      stale.token() != owner.token()
      owner.message() == stale.message()
      owner.attempt() == 2
      !store.sent(stale)
      !store.failed(stale, new IOException(), settings)
      store.sent(owner)
      store.claim(60000) == null
   }
}
