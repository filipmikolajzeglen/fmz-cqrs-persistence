package com.filipmikolajzeglen.cqrs.persistence.inbox

import com.filipmikolajzeglen.cqrs.core.*
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxContext
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage
import spock.lang.Specification

class InboxContextSpec extends Specification {
   def id = UUID.randomUUID()

   def 'receiver imports only selected typed values and derives local identity from delivery'() {
      given:
      def label = ContextKey.of('label', String)
      def request = ContextKey.forAfterCommit('request', UUID)
      def count = ContextKey.of('count', Integer)
      def version = ContextKey.of('version', Long)
      def enabled = ContextKey.of('enabled', Boolean)
      def correlation = UUID.randomUUID()
      def policy = InboxContext.of(label, request, count, version, enabled)
      def metadata = [label: 'Świat', request: correlation.toString(), count: '-42', version: Long.MAX_VALUE.toString(),
                      enabled: 'false', session: 'private', 'fmz.inbox.messageId': 'fake', 'fmz.inbox.subscriberId': 'fake']
      def result = policy.restore('audit', id, metadata)

      expect:
      result.require(label) == 'Świat'
      result.require(request) == correlation
      result.require(count) == -42
      result.require(version) == Long.MAX_VALUE
      !result.require(enabled)
      result.require(InboxContext.MESSAGE_ID) == id
      result.require(InboxContext.SUBSCRIBER_ID) == 'audit'
      result.find(ContextKey.of('session', String)).empty
      policy.restore('audit', id, [:]).find(request).empty
      InboxContext.of().restore('audit', id, metadata).find(label).empty
   }

   def 'invalid values fail without leaking the value through errors for #type'() {
      when:
      InboxContext.of(ContextKey.of('testKey', type)).restore('audit', id, [testKey: value])

      then:
      def error = thrown(IllegalArgumentException)
      error.message == 'Invalid inbox value for testKey'
      error.cause == null

      where:
      type    | value
      Integer | '2147483648'
      Long    | '9223372036854775808'
      Integer | '+3'
      Long    | '01'
      UUID    | '1-1-1-1-1'
      UUID    | 'private'
      Boolean | 'TRUE'
      Boolean | 'no'
   }

   def 'invalid or ambiguous selections fail at configuration time'() {
      when:
      policy()

      then:
      thrown(IllegalArgumentException)

      where:
      policy << [
            { InboxContext.of(ContextKey.of('session', Object)) },
            { InboxContext.of(ContextKey.of('key', Integer), ContextKey.of('key', String)) },
            { InboxContext.of(InboxContext.MESSAGE_ID) },
            { InboxContext.of(InboxContext.SUBSCRIBER_ID) },
            { OutboxContext.of(InboxContext.CAUSATION_ID).withCausationId() },
            { new OutboxMessage(UUID.randomUUID(), 'topic', 'body', [label: 'ą' * 2048]) }]
   }
}
