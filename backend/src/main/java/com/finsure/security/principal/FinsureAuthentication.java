package com.finsure.security.principal;

import org.springframework.security.authentication.AbstractAuthenticationToken;

import java.util.List;

/**
 * Authentication placed in the SecurityContext by the session filter. It deliberately has
 * no granted authorities, because permission checks go through CommonAuthorizationService against the DB.
 */
public class FinsureAuthentication extends AbstractAuthenticationToken {

    private final FinsurePrincipal principal;

    public FinsureAuthentication(FinsurePrincipal principal) {
        super(List.of());
        this.principal = principal;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public FinsurePrincipal getPrincipal() {
        return principal;
    }
}
