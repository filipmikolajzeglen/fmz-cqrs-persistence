package com.filipmikolajzeglen.cqrs.persistence.outbox;

/** Return after delivery is acknowledged. Throw on failure. Deduplicate using message.id(). */
@FunctionalInterface
public interface OutboxSender
{
   void send(OutboxMessage message) throws Exception;
}
