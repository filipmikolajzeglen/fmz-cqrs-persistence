package com.filipmikolajzeglen.cqrs.persistence.outbox;

import java.lang.System.Logger;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManagerFactory;

/** Polls the committed outbox. Sending holds neither a row lock nor an open JPA transaction. */
public final class OutboxWorker implements AutoCloseable
{
   private static final Logger LOG = System.getLogger(OutboxWorker.class.getName());

   private final OutboxStore store;
   private final OutboxSender sender;
   private final OutboxSettings settings;
   private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
         Thread.ofPlatform().daemon().name("fmz-outbox").factory());
   private boolean started;

   public OutboxWorker(EntityManagerFactory factory, OutboxSender sender, OutboxSettings settings)
   {
      this.store = new OutboxStore(factory);
      this.sender = Objects.requireNonNull(sender, "sender");
      this.settings = Objects.requireNonNull(settings, "settings");
   }

   public synchronized void start()
   {
      if (scheduler.isShutdown())
      {
         throw new IllegalStateException("Outbox worker is closed");
      }
      if (!started)
      {
         store.verifySchema();
         scheduler.scheduleWithFixedDelay(this::poll, 0, settings.pollIntervalMs(), TimeUnit.MILLISECONDS);
         started = true;
      }
   }

   private void poll()
   {
      try
      {
         dispatchPending();
      }
      catch (RuntimeException failure)
      {
         // A failed poll must not cancel subsequent executions of the scheduled task.
         LOG.log(Logger.Level.ERROR, "Outbox poll failed. The next poll will retry.", failure);
      }
   }

   /** Attempt up to one batch and return the number of messages claimed, including failed attempts. */
   public int dispatchPending()
   {
      int count = 0;
      while (count < settings.batchSize() && !scheduler.isShutdown() && !Thread.currentThread().isInterrupted())
      {
         var claim = store.claim(settings.leaseMs());
         if (claim == null)
         {
            break;
         }
         count++;
         deliver(claim);
      }
      return count;
   }

   private void deliver(OutboxStore.Claim claim)
   {
      try
      {
         sender.send(claim.message());
      }
      catch (InterruptedException interrupted)
      {
         // Leave the lease to expire. An interrupted attempt may already have reached the recipient.
         Thread.currentThread().interrupt();
         return;
      }
      catch (Exception failure)
      {
         if (store.failed(claim, failure, settings))
         {
            LOG.log(Logger.Level.WARNING, "Outbox message {0}, attempt {1} failed ({2})",
                  claim.message().id(), claim.attempt(), failure.getClass().getName());
         }
         return;
      }

      // An acknowledgement failure is not a transport failure. Recovery uses the same message ID.
      if (!store.sent(claim))
      {
         LOG.log(Logger.Level.WARNING, "Outbox lease lost for message {0}", claim.message().id());
      }
   }

   @Override
   public void close()
   {
      scheduler.shutdown();
      try
      {
         if (!scheduler.awaitTermination(5, TimeUnit.SECONDS))
         {
            scheduler.shutdownNow();
         }
      }
      catch (InterruptedException interrupted)
      {
         scheduler.shutdownNow();
         Thread.currentThread().interrupt();
      }
   }
}
