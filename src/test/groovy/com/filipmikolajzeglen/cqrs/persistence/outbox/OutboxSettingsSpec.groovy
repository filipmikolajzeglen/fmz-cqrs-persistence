package com.filipmikolajzeglen.cqrs.persistence.outbox

import spock.lang.Specification

class OutboxSettingsSpec extends Specification {
   def 'retry delays grow exponentially, are capped and cannot overflow'() {
      expect:
      def options = new OutboxSettings(100, 1000, 25, 150, 0, 5)
      (1..5).collect { options.retryDelay(it) } == [25L, 50L, 100L, 150L, 150L]
      options.retryDelay(Integer.MAX_VALUE) == 150
      OutboxSettings.DEFAULT.maxAttempts() == 0
      OutboxSettings.from({ null }) == OutboxSettings.DEFAULT
   }

   def 'reject invalid outbox setting #name'() {
      when:
      OutboxSettings.from({ key -> key == 'fmz.cqrs.outbox.' + name ? value : null })

      then:
      thrown(IllegalArgumentException)

      where:
      name               | value
      'poll-interval-ms' | '0'
      'lease-ms'         | '-1'
      'initial-retry-ms' | '0'
      'max-retry-ms'     | '500'
      'max-attempts'     | '-2'
      'batch-size'       | '0'
   }
}
