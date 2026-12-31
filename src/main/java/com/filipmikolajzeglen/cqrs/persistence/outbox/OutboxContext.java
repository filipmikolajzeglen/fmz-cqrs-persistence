package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.filipmikolajzeglen.cqrs.core.ContextKey;
import com.filipmikolajzeglen.cqrs.core.ExecutionContext;

/** Explicit export policy shared by raw messages and typed events. Independent of afterCommit. */
public final class OutboxContext
{
   private static final Set<Class<?>> TYPES = Set.of(String.class, UUID.class, Boolean.class, Integer.class, Long.class);
   private final List<ContextKey<?>> keys;

   private OutboxContext(ContextKey<?>[] keys)
   {
      this.keys = List.of(keys);
      var names = new HashSet<String>();
      for (var key : this.keys)
      {
         OutboxMetadata.checkName(key.name());
         if (!names.add(key.name()) || !TYPES.contains(key.type()))
         {
            throw new IllegalArgumentException("Duplicate or unsupported outbox context key " + key.name());
         }
      }
   }

   /** No keys means no export. Absent values are omitted at enqueue time. */
   public static OutboxContext of(ContextKey<?>... keys)
   {
      return new OutboxContext(keys);
   }

   Map<String, String> capture(ExecutionContext context)
   {
      var values = new LinkedHashMap<String, String>();
      for (var key : keys)
      {
         context.find(key).ifPresent(value -> values.put(key.name(), value.toString()));
      }
      return values;
   }
}
