package com.finsure.invitation;

import com.finsure.common.api.ApiResponse;
import com.finsure.invitation.dto.InvitationDtos.AcceptInvitationRequest;
import com.finsure.invitation.dto.InvitationDtos.CreateInvitationRequest;
import com.finsure.invitation.dto.InvitationDtos.InvitationDto;
import com.finsure.invitation.dto.InvitationDtos.InvitationPreview;
import com.finsure.invitation.dto.InvitationDtos.TokenRequest;
import com.finsure.security.authentication.dto.AuthDtos.MeResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Invitations of the selected organization (USER_MANAGE, checked in {@link InvitationService}).
 * {@code preview} and {@code accept} are public: the single-use token is the credential.
 */
@Tag(name = "Invitations")
@RestController
@RequestMapping("/api/v1/invitations")
@RequiredArgsConstructor
public class InvitationController {

    private final InvitationService invitationService;

    @Operation(summary = "Invitations of the organization (USER_MANAGE)")
    @GetMapping
    public ApiResponse<List<InvitationDto>> list(@RequestParam(required = false) String status) {
        return ApiResponse.ok(invitationService.list(status));
    }

    @Operation(summary = "Invite a person by email with an initial role (USER_MANAGE; counts against the user limit)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InvitationDto> create(@Valid @RequestBody CreateInvitationRequest request) {
        return ApiResponse.ok(invitationService.create(request));
    }

    @Operation(summary = "Send a new link (the previous link stops working)")
    @PostMapping("/{invitationId}/resend")
    public ApiResponse<InvitationDto> resend(@PathVariable UUID invitationId) {
        return ApiResponse.ok(invitationService.resend(invitationId));
    }

    @DeleteMapping("/{invitationId}")
    public ApiResponse<Void> cancel(@PathVariable UUID invitationId) {
        invitationService.cancel(invitationId);
        return ApiResponse.ok();
    }

    @Operation(summary = "Public: details of a valid invitation token")
    @PostMapping("/preview")
    public ApiResponse<InvitationPreview> preview(@Valid @RequestBody TokenRequest request) {
        return ApiResponse.ok(invitationService.preview(request.token()));
    }

    @Operation(summary = "Public: accept an invitation (new account or existing account password) and log in")
    @PostMapping("/accept")
    public ApiResponse<MeResponse> accept(@Valid @RequestBody AcceptInvitationRequest request, HttpServletRequest httpRequest) {
        return ApiResponse.ok(invitationService.accept(request, httpRequest));
    }
}
