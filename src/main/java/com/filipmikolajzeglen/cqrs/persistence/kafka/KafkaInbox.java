package com.filipmikolajzeglen.cqrs.persistence.kafka;

import java.util.UUID;

import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommand;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMetadata;
import org.apache.kafka.clients.consumer.ConsumerRecord;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Parse a stable ID from the producer. Consumer offsets and keys may change on redelivery. */
public final class KafkaInbox
{
   public static final String MESSAGE_ID = "fmz-message-id";
   public static final String METADATA = "fmz-metadata";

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
      if (value.length != 36)
      {
         throw new IllegalArgumentException("Invalid " + MESSAGE_ID);
      }
      var text = new String(value, UTF_8);
      UUID id;
      try
      {
         id = UUID.fromString(text);
      }
      catch (IllegalArgumentException failure)
      {
         throw new IllegalArgumentException("Invalid " + MESSAGE_ID);
      }
      if (!id.toString().equalsIgnoreCase(text))
      {
         throw new IllegalArgumentException("Invalid " + MESSAGE_ID);
      }
      var metadata = record.headers().headers(METADATA).iterator();
      if (!metadata.hasNext())
      {
         return new OutboxMessage(id, record.topic(), record.value());
      }
      byte[] bytes = metadata.next().value();
      if (metadata.hasNext())
      {
         throw new IllegalArgumentException("Duplicate " + METADATA);
      }
      return new OutboxMessage(id, record.topic(), record.value(), OutboxMetadata.fromHeader(bytes));
   }
}
