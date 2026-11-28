package com.finsure.security.session;

/**
 * Names of the only attributes Finsure stores in a server-side session. They hold identity
 * and session metadata only. Permissions and business context are never stored here.
 */
public final class SessionAttributes {

    public static final String USER_ID = "FINSURE_USER_ID";
    public static final String LOGIN_AT = "FINSURE_LOGIN_AT";
    public static final String CLIENT_IP = "FINSURE_CLIENT_IP";
    public static final String USER_AGENT = "FINSURE_USER_AGENT";

    private SessionAttributes() {
    }
}
