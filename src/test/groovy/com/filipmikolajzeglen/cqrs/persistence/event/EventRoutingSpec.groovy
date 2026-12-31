package com.filipmikolajzeglen.cqrs.persistence.event

import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry
import com.filipmikolajzeglen.cqrs.core.event.*
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage
import spock.lang.Specification

class EventRoutingSpec extends Specification {
   @EventTopic('created.v1')
   static class CreatedEvent implements Event {}

   static class UnnamedEvent implements Event {}

   def codec = Mock(EventCodec)
   def subscription = EventSubscription.of('audit', CreatedEvent, { throw new AssertionError('unexpected mapping') })

   def 'two beans for the same topic and subscriber are ambiguous'() {
      when:
      new EventReceiveCommandExecutor(codec, [subscription, subscription])

      then:
      def error = thrown(IllegalArgumentException)
      error.message.contains('audit')
      error.message.contains('created.v1')
   }

   def 'an unknown subscriber or topic cannot select a payload class or reserve an inbox key'() {
      given:
      def dispatcher = new DispatcherRegistry([new EventReceiveCommandExecutor(codec, [subscription])], [])

      when:
      dispatcher.execute(EventReceiveCommand.of(subscriber, new OutboxMessage(UUID.randomUUID(), topic, '{}')))

      then:
      thrown(IllegalArgumentException)
      0 * codec._

      where:
      subscriber | topic
      'other'    | 'created.v1'
      'audit'    | 'created.v2'
   }

   def 'an explicit versioned topic is required to publish an event'() {
      given:
      def dispatcher = new DispatcherRegistry([new EventPublishCommandExecutor(codec)], [])

      when:
      dispatcher.execute(EventPublishCommand.of(new UnnamedEvent()))

      then:
      thrown(IllegalArgumentException)
      0 * codec._
   }

   def 'a serialization error prevents the enqueue command'() {
      given:
      def dispatcher = new DispatcherRegistry([new EventPublishCommandExecutor(codec)], [])

      when:
      dispatcher.execute(EventPublishCommand.of(new CreatedEvent()))

      then:
      1 * codec.encode(_) >> { throw new IOException('encoding failed') }
      thrown(UncheckedIOException)
   }
}
