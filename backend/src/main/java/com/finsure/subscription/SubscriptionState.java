package com.finsure.subscription;

/** ACTIVE = a period is in force; ENDED = the last period has ended (read-only); NONE = never subscribed. */
public enum SubscriptionState {
    ACTIVE, ENDED, NONE
}
