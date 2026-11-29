package com.finsure.security.authentication;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import com.finsure.security.authentication.dto.AuthDtos.ForgotPasswordRequest;
import com.finsure.security.authentication.dto.AuthDtos.LoginRequest;
import com.finsure.security.authentication.dto.AuthDtos.MeResponse;
import com.finsure.security.authentication.dto.AuthDtos.ResetPasswordRequest;
import com.finsure.security.authentication.dto.AuthDtos.SessionStatusResponse;
import com.finsure.security.principal.FinsurePrincipal;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.security.session.SessionInfo;
import com.finsure.security.session.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final SessionService sessionService;
    private final AccountSetupService accountSetupService;

    @Operation(summary = "Log in. Creates a server-side session and sets the session cookie.")
    @PostMapping("/login")
    public ApiResponse<MeResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return ApiResponse.ok(authService.login(request, httpRequest));
    }

    @Operation(summary = "Account setup link: whose account it is (token in the body)")
    @PostMapping("/account-setup/preview")
    public ApiResponse<AccountSetupService.SetupPreview> accountSetupPreview(@Valid @RequestBody AccountSetupPreviewRequest request) {
        return ApiResponse.ok(accountSetupService.preview(request.token()));
    }

    @Operation(summary = "Choose the password of an account created by a platform administrator, then sign in")
    @PostMapping("/account-setup/complete")
    public ApiResponse<MeResponse> accountSetupComplete(@Valid @RequestBody AccountSetupRequest request,
                                                        HttpServletRequest httpRequest) {
        var user = accountSetupService.complete(request.token(), request.fullName(), request.password());
        // The account was activated in its own committed transaction; the session starts afterwards.
        authService.startSession(user, httpRequest, ClientInfo.from(httpRequest));
        return ApiResponse.ok(authService.me(user.getId()));
    }

    public record AccountSetupPreviewRequest(@NotBlank @Size(max = 200) String token) {
    }

    public record AccountSetupRequest(@NotBlank @Size(max = 200) String token, @Size(max = 150) String fullName,
                                      @NotBlank @Size(max = 128) String password) {
    }

    @Operation(summary = "Log out and invalidate the current session")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request) {
        authService.logout(request, principal());
        return ApiResponse.ok();
    }

    @Operation(summary = "Current user and organization memberships")
    @GetMapping("/me")
    public ApiResponse<MeResponse> me() {
        return ApiResponse.ok(authService.me(SecurityUtils.currentUserId()));
    }

    @Operation(summary = "Current session status and expiry")
    @GetMapping("/session")
    public ApiResponse<SessionStatusResponse> session(HttpServletRequest request) {
        return ApiResponse.ok(authService.sessionStatus(request, principal()));
    }

    @Operation(summary = "Request a password reset link (always returns success)")
    @PostMapping("/forgot-password")
    public ApiResponse<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        passwordResetService.requestReset(request.email());
        return ApiResponse.ok();
    }

    @Operation(summary = "Set a new password using a reset token. Ends all existing sessions.")
    @PostMapping("/reset-password")
    public ApiResponse<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        passwordResetService.resetPassword(request.token(), request.newPassword());
        return ApiResponse.ok();
    }

    @Operation(summary = "Active sessions of the current user")
    @GetMapping("/sessions")
    public ApiResponse<List<SessionInfo>> mySessions() {
        FinsurePrincipal p = principal();
        return ApiResponse.ok(sessionService.listForUser(p.userId(), p.sessionId()));
    }

    @Operation(summary = "End one of the current user's other sessions")
    @DeleteMapping("/sessions/{handle}")
    public ApiResponse<Void> revokeMySession(@PathVariable String handle) {
        FinsurePrincipal p = principal();
        if (!sessionService.revoke(p.userId(), handle)) {
            throw BusinessException.notFound("Session");
        }
        return ApiResponse.ok();
    }

    private static FinsurePrincipal principal() {
        return SecurityUtils.currentPrincipal()
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required"));
    }
}
