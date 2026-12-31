package com.filipmikolajzeglen.cqrs.persistence.inbox;

/** Both results can be acknowledged once the enclosing transaction commits. */
public enum InboxResult
{
   PROCESSED,
   DUPLICATE
}
