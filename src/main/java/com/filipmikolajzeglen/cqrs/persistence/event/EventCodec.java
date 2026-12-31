package com.filipmikolajzeglen.cqrs.persistence.event;

import java.io.IOException;

import com.filipmikolajzeglen.cqrs.core.event.Event;

/** Decode only to a contract selected by the local subscription. */
public interface EventCodec
{
   String encode(Event event) throws IOException;

   <E extends Event> E decode(String payload, Class<E> eventType) throws IOException;
}
