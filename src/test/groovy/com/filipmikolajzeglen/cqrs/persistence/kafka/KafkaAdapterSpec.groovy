package com.filipmikolajzeglen.cqrs.persistence.kafka

import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.Producer
import org.apache.kafka.clients.producer.ProducerRecord
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

class KafkaAdapterSpec extends Specification {
   def 'the sender propagates a failed broker acknowledgement to the retry worker'() {
      given:
      def producer = Mock(Producer)
      def sender = new KafkaOutboxSender(producer)
      def message = new OutboxMessage(UUID.randomUUID(), 'topic', 'body')
      def failure = new IllegalStateException('not acknowledged')

      when:
      sender.send(message)

      then:
      1 * producer.send(_ as ProducerRecord) >> { ProducerRecord record ->
         assert record.key() == message.id().toString()
         CompletableFuture.failedFuture(failure)
      }
      def error = thrown(ExecutionException)
      error.cause.is(failure)
   }

   def 'missing, malformed and ambiguous IDs are never replaced with a generated ID'() {
      given:
      def record = new ConsumerRecord('topic', 0, 0L, UUID.randomUUID().toString(), 'body')
      values.each { record.headers().add(KafkaInbox.MESSAGE_ID, it?.getBytes('UTF-8') as byte[]) }

      when:
      KafkaInbox.message(record)

      then:
      thrown(IllegalArgumentException)

      where:
      values << [[], [null], ['bad'], ['1-1-1-1-1'], [UUID.randomUUID().toString(), UUID.randomUUID().toString()]]
   }
}
