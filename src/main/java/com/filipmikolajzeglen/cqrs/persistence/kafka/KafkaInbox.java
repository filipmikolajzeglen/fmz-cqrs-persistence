package com.filipmikolajzeglen.cqrs.persistence.kafka;

import java.util.UUID;

import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommand;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;
import org.apache.kafka.clients.consumer.ConsumerRecord;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Parse a stable ID from the producer. Consumer offsets and keys may change on redelivery. */
public final class KafkaInbox
{
   public static final String MESSAGE_ID = "fmz-message-id";

   private KafkaInbox() {}

   public static EventReceiveCommand receive(String subscriberId, ConsumerRecord<String, String> record)
   {
      return EventReceiveCommand.of(subscriberId, message(record));
   }

   public static OutboxMessage message(ConsumerRecord<String, String> record)
   {
      var headers = record.headers().headers(MESSAGE_ID).iterator();
      if (!headers.hasNext())
      {
         throw new IllegalArgumentException("Missing " + MESSAGE_ID);
      }
      var value = headers.next().value();
      if (value == null || headers.hasNext())
      {
         throw new IllegalArgumentException("Expected one non-null " + MESSAGE_ID);
      }
      var text = new String(value, UTF_8);
      var id = UUID.fromString(text);
      if (!id.toString().equalsIgnoreCase(text))
      {
         throw new IllegalArgumentException("Invalid " + MESSAGE_ID);
      }
      return new OutboxMessage(id, record.topic(), record.value());
   }
}
