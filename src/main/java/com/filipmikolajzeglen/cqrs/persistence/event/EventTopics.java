package com.filipmikolajzeglen.cqrs.persistence.event;

import com.filipmikolajzeglen.cqrs.core.event.Event;
import com.filipmikolajzeglen.cqrs.core.event.EventTopic;

final class EventTopics
{
   private EventTopics() {}

   static String of(Class<? extends Event> type)
   {
      var topic = type.getAnnotation(EventTopic.class);
      if (topic == null || topic.value().isBlank() || topic.value().length() > 200)
      {
         throw new IllegalArgumentException("Expected @EventTopic with 1 to 200 non-blank characters on " + type.getName());
      }
      return topic.value();
   }
}
