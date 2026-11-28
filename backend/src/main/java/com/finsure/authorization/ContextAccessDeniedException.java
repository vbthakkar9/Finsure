package com.finsure.authorization;

import com.finsure.common.exception.BusinessException;
import lombok.Getter;
import org.springframework.http.HttpStatus;

import java.util.UUID;

/**
 * The requested organization/company/store is unknown or not accessible to the user.
 * Both cases produce the same response so the existence of other tenants' data is not revealed.
 */
@Getter
public class ContextAccessDeniedException extends BusinessException {

    private final ScopeType scope;
    private final UUID scopeId;

    public ContextAccessDeniedException(ScopeType scope, UUID scopeId) {
        super(HttpStatus.FORBIDDEN, "CONTEXT_ACCESS_DENIED", "You do not have access to the requested " + scope.name().toLowerCase());
        this.scope = scope;
        this.scopeId = scopeId;
    }
}
