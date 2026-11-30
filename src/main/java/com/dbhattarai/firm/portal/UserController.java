package com.dbhattarai.firm.portal;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for admin team management, MFA resets, and password rotation under {@code /api/portal/**}.
 */
@RestController
@RequestMapping("/api/portal")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<StaffUserDto>> listStaffUsers() {
        return ResponseEntity.ok(userService.listStaffUsers());
    }

    @PostMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<StaffUserDto> createStaffUser(@Valid @RequestBody CreateUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(userService.createStaffUser(request));
    }

    @PatchMapping("/users/{id}/enabled")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<StaffUserDto> updateUserEnabled(
            @PathVariable Long id,
            @Valid @RequestBody UpdateUserEnabledRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(userService.setUserEnabled(id, request.enabled(), authentication));
    }

    @PostMapping("/users/{id}/password")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> resetUserPassword(
            @PathVariable Long id,
            @Valid @RequestBody AdminResetPasswordRequest request) {
        userService.adminResetPassword(id, request.newPassword());
        return ResponseEntity.ok(Map.of("success", true));
    }

    @PostMapping("/users/{id}/mfa/reset")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<StaffUserDto> resetUserMfa(
            @PathVariable Long id,
            @RequestBody(required = false) MfaResetRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String verificationCode = request != null ? request.currentCode() : null;
        return ResponseEntity.ok(
                userService.resetUserMfa(id, verificationCode, authentication, httpRequest));
    }

    @PostMapping("/me/password")
    public ResponseEntity<Map<String, Object>> changeOwnPassword(
            @Valid @RequestBody ChangeOwnPasswordRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String nextUrl = userService.changeOwnPassword(request, authentication, httpRequest);
        return ResponseEntity.ok(Map.of("success", true, "nextUrl", nextUrl));
    }
}
