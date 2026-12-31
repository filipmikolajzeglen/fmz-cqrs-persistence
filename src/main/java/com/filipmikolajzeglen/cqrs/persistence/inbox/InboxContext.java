package com.filipmikolajzeglen.cqrs.persistence.inbox;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.filipmikolajzeglen.cqrs.core.ContextKey;
import com.filipmikolajzeglen.cqrs.core.ExecutionContext;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMetadata;

/** Local import policy. A delivery never inherits the thread's previous context. */
public final class InboxContext
{
   public static final ContextKey<UUID> MESSAGE_ID = ContextKey.of("fmz.inbox.messageId", UUID.class);
   public static final ContextKey<String> SUBSCRIBER_ID = ContextKey.of("fmz.inbox.subscriberId", String.class);
   public static final ContextKey<UUID> CAUSATION_ID = ContextKey.of("causationId", UUID.class);

   private final List<ContextKey<?>> keys;

   private InboxContext(ContextKey<?>[] keys)
   {
      this.keys = OutboxMetadata.keys(keys);
      for (var key : this.keys)
      {
         if (key.name().equals(MESSAGE_ID.name()) || key.name().equals(SUBSCRIBER_ID.name()))
         {
            throw new IllegalArgumentException("Inbox identity comes from the delivery, not metadata");
         }
      }
   }

   /** Import only listed keys. Missing and unknown attributes are ignored. */
   public static InboxContext of(ContextKey<?>... keys)
   {
      return new InboxContext(keys);
   }

   /** A fresh snapshot, even for an envelope without application metadata. */
   public ExecutionContext restore(String subscriberId, OutboxMessage message)
   {
      return restore(subscriberId, message.id(), message.metadata());
   }

   ExecutionContext restore(String subscriberId, UUID messageId, Map<String, String> metadata)
   {
      var execution = ExecutionContext.empty().with(MESSAGE_ID, messageId).with(SUBSCRIBER_ID, subscriberId);
      for (var key : keys)
      {
         var value = metadata.get(key.name());
         if (value != null)
         {
            execution = restoreValue(execution, key, value);
         }
      }
      return execution;
   }

   private static <T> ExecutionContext restoreValue(ExecutionContext execution, ContextKey<T> key, String text)
   {
      Object value;
      try
      {
         Class<T> type = key.type();
         if (type == UUID.class)
         {
            value = UUID.fromString(text);
         }
         else if (type == Integer.class)
         {
            value = Integer.valueOf(text);
         }
         else if (type == Long.class)
         {
            value = Long.valueOf(text);
         }
         else if (type == Boolean.class)
         {
            value = Boolean.valueOf(text);
         }
         else
         {
            value = text;
         }
      }
      catch (IllegalArgumentException failure)
      {
         throw invalid(key);
      }
      // Reject permissive conversions such as "1-1-1-1-1", "+1" or arbitrary text read as false.
      if (!value.toString().equals(text))
      {
         throw invalid(key);
      }
      return execution.with(key, key.type().cast(value));
   }

   private static IllegalArgumentException invalid(ContextKey<?> key)
   {
      return new IllegalArgumentException("Invalid inbox value for " + key.name());
   }
}
