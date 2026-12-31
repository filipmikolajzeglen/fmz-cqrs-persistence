package com.filipmikolajzeglen.cqrs.persistence.outbox

import com.filipmikolajzeglen.cqrs.core.ContextKey
import com.filipmikolajzeglen.cqrs.core.ExecutionContext
import spock.lang.Specification

class OutboxMetadataSpec extends Specification {
   def 'only selected and present keys are exported independently of the afterCommit policy'() {
      given:
      def label = ContextKey.of('label', String)
      def request = ContextKey.forAfterCommit('request', UUID)
      def size = ContextKey.of('size', Integer)
      def sequence = ContextKey.of('sequence', Long)
      def active = ContextKey.of('active', Boolean)
      def id = UUID.randomUUID()
      def value = 'Łódź "A" 🟢\n\\'
      def context = ExecutionContext.empty().with(label, value).with(request, id)
            .with(size, 3).with(sequence, Long.MAX_VALUE).with(active, false)
            .with(ContextKey.forAfterCommit('private', String), 'never saved')
      def policy = OutboxContext.of(label, request, size, sequence, active, ContextKey.of('missing', String))

      expect:
      OutboxMetadata.encode(OutboxContext.of().capture(context)) == null
      OutboxMetadata.encode(policy.capture(ExecutionContext.empty())) == null
      OutboxMetadata.decode(null) == [:]
      OutboxMetadata.decode(OutboxMetadata.encode(policy.capture(context))) == [
            label: value, request: id.toString(), size: '3', sequence: Long.MAX_VALUE.toString(), active: 'false']
   }

   def 'invalid export policy is rejected at configuration time'() {
      when:
      OutboxContext.of(*keys)

      then:
      thrown(IllegalArgumentException)

      where:
      keys << [
            [ContextKey.of('not a name', String)],
            [ContextKey.of('x' * 65, String)],
            [ContextKey.of('session', Object)],
            [ContextKey.of('id', String), ContextKey.of('id', UUID)]]
   }

   def 'malformed metadata cannot be silently reinterpreted or logged by the codec'() {
      when:
      OutboxMetadata.decode(json)

      then:
      def failure = thrown(IllegalArgumentException)
      !failure.message.contains('private')

      where:
      json << ['', 'null', '[]', '{"x":null}', '{"private":5}', '{"x":[]}', '{"x":{}}',
               '{"x":"private","x":"b"}', '{"x":"private"} {}', '{"x":"private"', '{"bad name":"a"}',
               '{"x":"' + 'ą' * 2045 + '"}']
   }

   def 'the size limit counts encoded UTF-8 bytes including quotes and escapes'() {
      expect:
      OutboxMetadata.encode([x: 'ą' * 2044]).getBytes('UTF-8').length == 4096

      when:
      OutboxMetadata.encode([x: value])

      then:
      thrown(IllegalArgumentException)

      where:
      value << ['ą' * 2045, '"' * 2045, 'a' * 4097, String.valueOf((char) 0xD800)]
   }

   def 'delivery metadata is immutable and cannot be supplied by an enqueue caller'() {
      given:
      def source = [key: 'value']
      def message = new OutboxMessage(UUID.randomUUID(), 'topic', 'body', source)
      source.clear()

      expect:
      message.metadata() == [key: 'value']

      when:
      message.metadata().clear()

      then:
      thrown(UnsupportedOperationException)

      when:
      new EnqueueMessageCommand(message)

      then:
      thrown(IllegalArgumentException)
   }
}
