package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.util.function.Function;

/** Poll and retry delays are in milliseconds. Zero maxAttempts means unlimited retries. */
public record OutboxSettings(long pollIntervalMs, long leaseMs, long initialRetryMs, long maxRetryMs,
      int maxAttempts, int batchSize)
{
   public static final String PREFIX = "fmz.cqrs.outbox.";
   public static final String ENABLED = PREFIX + "enabled";
   public static final OutboxSettings DEFAULT = new OutboxSettings(1000, 60000, 1000, 300000, 0, 50);

   public OutboxSettings
   {
      if (pollIntervalMs <= 0 || leaseMs <= 0 || initialRetryMs <= 0 || maxRetryMs < initialRetryMs
            || maxAttempts < 0 || batchSize <= 0)
      {
         throw new IllegalArgumentException("Invalid outbox settings: use positive intervals and batch size, "
               + "max-retry-ms >= initial-retry-ms and max-attempts >= 0");
      }
   }

   public static OutboxSettings from(Function<String, String> property)
   {
      return new OutboxSettings(
            number(property, "poll-interval-ms", DEFAULT.pollIntervalMs),
            number(property, "lease-ms", DEFAULT.leaseMs),
            number(property, "initial-retry-ms", DEFAULT.initialRetryMs),
            number(property, "max-retry-ms", DEFAULT.maxRetryMs),
            Math.toIntExact(number(property, "max-attempts", DEFAULT.maxAttempts)),
            Math.toIntExact(number(property, "batch-size", DEFAULT.batchSize)));
   }

   private static long number(Function<String, String> property, String key, long fallback)
   {
      String value = property.apply(PREFIX + key);
      return value == null ? fallback : Long.parseLong(value);
   }

   long retryDelay(int attempt)
   {
      long delay = initialRetryMs;
      for (int i = 1; i < attempt && delay < maxRetryMs; i++)
      {
         delay = delay > maxRetryMs / 2 ? maxRetryMs : delay * 2;
      }
      return delay;
   }
}
