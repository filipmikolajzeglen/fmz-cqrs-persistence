package com.filipmikolajzeglen.cqrs.persistence.kafka

import com.filipmikolajzeglen.cqrs.core.ContextKey
import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry
import com.filipmikolajzeglen.cqrs.core.ExecutionContext
import com.filipmikolajzeglen.cqrs.core.event.*
import com.filipmikolajzeglen.cqrs.persistence.DBSpecification
import com.filipmikolajzeglen.cqrs.persistence.event.*
import com.filipmikolajzeglen.cqrs.persistence.inbox.*
import com.filipmikolajzeglen.cqrs.persistence.outbox.*
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import org.testcontainers.kafka.KafkaContainer

import java.time.Duration

class KafkaDeliverySpec extends DBSpecification {
   @EventTopic('created.v1')
   static class CreatedEvent implements Event {
      String name
   }

   @Override
   protected String sqlInitData() {
      getClass().getResource('/fmz/inbox.sql').text + getClass().getResource('/fmz/outbox.sql').text
   }

   def 'two Kafka offsets carry the same UUID and produce one committed local command'() {
      given:
      def broker = new KafkaContainer('apache/kafka-native:4.1.2')
      broker.start()
      def producer = new KafkaProducer<String, String>(['bootstrap.servers': broker.bootstrapServers,
            'acks': 'all', 'max.block.ms': 30000], new StringSerializer(), new StringSerializer())
      def consumer = new KafkaConsumer<String, String>(['bootstrap.servers': broker.bootstrapServers,
            'group.id': 'audit', 'enable.auto.commit': false, 'auto.offset.reset': 'earliest'],
            new StringDeserializer(), new StringDeserializer())
      def codec = Mock(EventCodec)
      def key = ContextKey.of('correlationId', UUID)
      def correlation = UUID.randomUUID()
      def scope = ExecutionContext.empty().with(key, correlation)
      def inbox = InboxContext.of(key, InboxContext.CAUSATION_ID)
      def outbox = OutboxContext.of(key).withCausationId()
      def delivered = []
      def subscription = EventSubscription.of('audit', CreatedEvent, { event ->
         EnqueueMessageCommand.of('logged.v1', event.name)
      })
      def dispatcher = new DispatcherRegistry([
            new EventPublishCommandExecutor(codec), new EnqueueMessageCommandExecutor(entityManager, outbox),
            new EventReceiveCommandExecutor(codec, [subscription], inbox), new ProcessInboxMessageCommandExecutor(entityManager, inbox)
      ], [])
      def sender = new KafkaOutboxSender(producer, { 'entity-1' })
      def settings = OutboxSettings.DEFAULT
      def worker = new OutboxWorker(entityManagerFactory, { message ->
         delivered << message
         sender.send(message)
      } as OutboxSender, settings)
      def followups = []
      def next = new OutboxWorker(entityManagerFactory, { followups << it } as OutboxSender, settings)
      def topic = new TopicPartition('created.v1', 0)
      def results = []
      def offsets = []

      when:
      def id = dispatcher.withContext(scope).execute(EventPublishCommand.of(new CreatedEvent(name: 'sample')))
      entityTransaction.commit()
      assert worker.dispatchPending() == 1
      sender.send(delivered.first())
      consumer.assign([topic])
      def deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()
      while (results.size() < 2 && System.nanoTime() < deadline) {
         consumer.poll(Duration.ofSeconds(1)).each { record ->
            assert record.key() == 'entity-1'
            def command = KafkaInbox.receive('audit', record)
            assert command.message.id() == id
            assert command.message.metadata() == [correlationId: correlation.toString()]
            offsets << record.offset()
            entityTransaction.begin()
            results << dispatcher.execute(command)
            entityTransaction.commit()
         }
      }
      consumer.commitSync()

      then:
      1 * codec.encode(_ as CreatedEvent) >> 'sample'
      1 * codec.decode('sample', CreatedEvent) >> {
         assert dispatcher.executionContext().require(key) == correlation
         assert dispatcher.executionContext().require(InboxContext.SUBSCRIBER_ID) == 'audit'
         new CreatedEvent(name: 'sample')
      }
      offsets == [0L, 1L]
      results == [InboxResult.PROCESSED, InboxResult.DUPLICATE]
      consumer.committed([topic] as Set)[topic].offset() == 2L
      entityManager.createNativeQuery("select payload from fmz_outbox where topic = 'logged.v1'").singleResult == 'sample'

      next.dispatchPending() == 1
      followups.first().metadata() == [correlationId: correlation.toString(), causationId: id.toString()]
      followups.first().id() != id
      dispatcher.executionContext().find(key).empty

      when:
      def child = followups.first()
      entityTransaction.begin()
      def result = dispatcher.execute(ProcessInboxMessageCommand.of('another-subscriber', child, {
         assert dispatcher.executionContext().require(InboxContext.CAUSATION_ID) == id
         assert dispatcher.executionContext().require(InboxContext.MESSAGE_ID) == child.id()
         EnqueueMessageCommand.of('grandchild.v1', 'next')
      }))
      entityTransaction.commit()

      then:
      result == InboxResult.PROCESSED
      next.dispatchPending() == 1
      followups.last().metadata() == [correlationId: correlation.toString(), causationId: child.id().toString()]
      dispatcher.executionContext().find(InboxContext.MESSAGE_ID).empty

      cleanup:
      next?.close()
      worker?.close()
      consumer?.close()
      producer?.close()
      broker?.stop()
   }
}
