package com.filipmikolajzeglen.cqrs.persistence.inbox

import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry
import com.filipmikolajzeglen.cqrs.persistence.DBSpecification
import com.filipmikolajzeglen.cqrs.persistence.outbox.EnqueueMessageCommand
import com.filipmikolajzeglen.cqrs.persistence.outbox.EnqueueMessageCommandExecutor
import spock.util.concurrent.PollingConditions

import java.sql.DriverManager
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import static com.filipmikolajzeglen.cqrs.persistence.inbox.InboxResult.*

class InboxSpec extends DBSpecification {
   def id = UUID.randomUUID()

   @Override
   protected String sqlInitData() {
      getClass().getResource('/fmz/inbox.sql').text + getClass().getResource('/fmz/outbox.sql').text
   }

   private static DispatcherRegistry dispatcher(em) {
      new DispatcherRegistry([new ProcessInboxMessageCommandExecutor(em), new EnqueueMessageCommandExecutor(em)], [])
   }

   private ProcessInboxMessageCommand receive(String subscriber = 'orders') {
      ProcessInboxMessageCommand.of(subscriber, id, EnqueueMessageCommand.of('receipt.v1', id.toString()))
   }

   private int countEffects() {
      entityManager.createNativeQuery('select count(*) from fmz_outbox where payload = ?1')
            .setParameter(1, id.toString()).singleResult as int
   }

   def 'two independent subscribers process an ID once each and duplicates skip the factory'() {
      given:
      def handler = dispatcher(entityManager)
      def duplicate = ProcessInboxMessageCommand.of('orders', id, { throw new AssertionError('duplicate mapped') })

      expect:
      handler.execute(receive()) == PROCESSED
      handler.execute(duplicate) == DUPLICATE
      handler.execute(receive('billing')) == PROCESSED
      countEffects() == 2

      when:
      entityTransaction.commit()
      entityTransaction.begin()

      then:
      handler.execute(duplicate) == DUPLICATE
      countEffects() == 2
   }

   def 'a competing transaction waits for the winner to #outcome before deciding'() {
      given:
      def pool = Executors.newSingleThreadExecutor()
      def pid = new CompletableFuture<Integer>()
      def conditions = new PollingConditions(timeout: 10, delay: 0.05)
      assert dispatcher(entityManager).execute(receive()) == PROCESSED

      when:
      def pending = pool.submit({
         entityManagerFactory.createEntityManager().withCloseable { em ->
            em.transaction.begin()
            try {
               pid.complete(em.createNativeQuery('select pg_backend_pid()').singleResult as Integer)
               def result = dispatcher(em).execute(receive())
               em.transaction.commit()
               return result
            } finally {
               if (em.transaction.active) em.transaction.rollback()
            }
         }
      } as Callable)
      def other = pid.get(10, TimeUnit.SECONDS)
      DriverManager.getConnection(container.jdbcUrl, container.username, container.password).withCloseable { conn ->
         conn.prepareStatement("select count(*) from pg_stat_activity where pid = ? and wait_event_type = 'Lock'").withCloseable { stmt ->
            stmt.setInt(1, other)
            conditions.eventually {
               stmt.executeQuery().withCloseable { rs -> assert rs.next() && rs.getInt(1) == 1 }
            }
         }
      }
      if (outcome == 'commit') entityTransaction.commit()
      else entityTransaction.rollback()

      then:
      pending.get(10, TimeUnit.SECONDS) == expected
      countEffects() == 1

      cleanup:
      if (entityTransaction.active) entityTransaction.rollback()
      pool?.shutdownNow()
      pool?.awaitTermination(10, TimeUnit.SECONDS)

      where:
      outcome    | expected
      'commit'   | DUPLICATE
      'rollback' | PROCESSED
   }

   def 'missing transaction fails before command construction'() {
      given:
      entityTransaction.rollback()

      when:
      dispatcher(entityManager).execute(ProcessInboxMessageCommand.of('orders', id, { throw new AssertionError() }))

      then:
      thrown(IllegalStateException)
   }

   def 'invalid subscriber IDs are rejected'() {
      when:
      receive(name)

      then:
      thrown(IllegalArgumentException)

      where:
      name << [null, ' ', 'x' * 201]
   }
}
