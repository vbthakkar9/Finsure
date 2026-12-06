package com.finsure.notification.mail;

/** Delivers one email or throws. Implementations must not log secret content in production. */
public interface EmailTransport {

    void send(OutgoingEmail email) throws Exception;

    /** "smtp" or "log". */
    String name();

    /** Mail server host for the status screen (null for the log transport). */
    default String host() {
        return null;
    }
}
