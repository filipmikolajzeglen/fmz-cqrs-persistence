package com.filipmikolajzeglen.cqrs.persistence.kafka;

import java.util.Objects;
import java.util.function.Function;

import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMetadata;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;

import static java.nio.charset.StandardCharsets.UTF_8;

/** The application owns the producer, its delivery timeout, acknowledgements and lifecycle. */
public final class KafkaOutboxSender implements OutboxSender
{
   private final Producer<String, String> producer;
   private final Function<OutboxMessage, String> key;

   public KafkaOutboxSender(Producer<String, String> producer)
   {
      this(producer, message -> message.id().toString());
   }

   public KafkaOutboxSender(Producer<String, String> producer, Function<OutboxMessage, String> key)
   {
      this.producer = Objects.requireNonNull(producer, "producer");
      this.key = Objects.requireNonNull(key, "key");
   }

   @Override
   public void send(OutboxMessage message) throws Exception
   {
      var record = new ProducerRecord<>(message.topic(), key.apply(message), message.payload());
      record.headers().add(KafkaInbox.MESSAGE_ID, message.id().toString().getBytes(UTF_8));
      byte[] metadata = OutboxMetadata.toHeader(message.metadata());
      if (metadata != null)
      {
         record.headers().add(KafkaInbox.METADATA, metadata);
      }
      try
      {
         producer.send(record).get();
      }
      catch (InterruptedException e)
      {
         Thread.currentThread().interrupt();
         throw e;
      }
   }
}
