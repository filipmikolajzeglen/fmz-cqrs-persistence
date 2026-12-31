package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.filipmikolajzeglen.cqrs.core.ContextKey;
import com.filipmikolajzeglen.cqrs.core.ExecutionContext;
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxContext;

/** Explicit export policy shared by raw messages and typed events. Independent of afterCommit. */
public final class OutboxContext
{
   private final List<ContextKey<?>> keys;
   private final boolean causation;

   private OutboxContext(List<ContextKey<?>> keys, boolean causation)
   {
      this.keys = keys;
      this.causation = causation;
   }

   /** Child messages identify the current delivery as their immediate cause. */
   public OutboxContext withCausationId()
   {
      if (keys.stream().anyMatch(key -> key.name().equals(InboxContext.CAUSATION_ID.name())))
      {
         throw new IllegalArgumentException("Cannot both copy and derive causationId");
      }
      return new OutboxContext(keys, true);
   }

   /** No keys means no export. Absent values are omitted at enqueue time. */
   public static OutboxContext of(ContextKey<?>... keys)
   {
      return new OutboxContext(OutboxMetadata.keys(keys), false);
   }

   Map<String, String> capture(ExecutionContext context)
   {
      var values = new LinkedHashMap<String, String>();
      for (var key : keys)
      {
         context.find(key).ifPresent(value -> values.put(key.name(), value.toString()));
      }
      if (causation)
      {
         context.find(InboxContext.MESSAGE_ID).ifPresent(id -> values.put(InboxContext.CAUSATION_ID.name(), id.toString()));
      }
      return values;
   }
}
