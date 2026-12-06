package com.finsure.platform;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.platform.PlatformEmailService.EmailRow;
import com.finsure.platform.PlatformEmailService.EmailStatus;
import com.finsure.platform.PlatformEmailService.TestResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Platform console: outgoing email status, resend, cancel and a test email. Platform administrators only. */
@Tag(name = "Platform: email")
@RestController
@RequestMapping("/api/v1/platform/emails")
@RequiredArgsConstructor
public class PlatformEmailController {

    private final PlatformEmailService emailService;

    public record TestEmailRequest(@NotBlank @Email @Size(max = 320) String to) {
    }

    @GetMapping("/status")
    public ApiResponse<EmailStatus> status() {
        return ApiResponse.ok(emailService.status());
    }

    @GetMapping
    public ApiResponse<PageResponse<EmailRow>> list(@RequestParam(required = false) String status,
                                                    @RequestParam(required = false) String q,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(emailService.list(status, q, page, size));
    }

    @PostMapping("/{id}/resend")
    public ApiResponse<EmailRow> resend(@PathVariable UUID id) {
        return ApiResponse.ok(emailService.resend(id));
    }

    @PostMapping("/{id}/cancel")
    public ApiResponse<EmailRow> cancel(@PathVariable UUID id) {
        return ApiResponse.ok(emailService.cancel(id));
    }

    @PostMapping("/test")
    public ApiResponse<TestResult> test(@Valid @RequestBody TestEmailRequest request) {
        return ApiResponse.ok(emailService.sendTest(request.to().trim()));
    }
}
