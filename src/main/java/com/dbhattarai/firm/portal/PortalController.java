package com.dbhattarai.firm.portal;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * MVC view controller for internal portal login, dashboard, and mandatory password rotation.
 */
@Controller
public class PortalController {

    private final UserService userService;
    private final UserRepository userRepository;

    public PortalController(UserService userService, UserRepository userRepository) {
        this.userService = userService;
        this.userRepository = userRepository;
    }

    @GetMapping("/portal/login")
    public String login() {
        return "portal/login";
    }

    @GetMapping({"/portal", "/portal/"})
    public String dashboard() {
        return "portal/dashboard";
    }

    @GetMapping("/portal/change-password")
    public String changePasswordPage(Authentication authentication, Model model) {
        if (authentication == null) {
            return "redirect:/portal/login";
        }
        User user = userRepository.findByUsernameIgnoreCase(authentication.getName()).orElse(null);
        model.addAttribute("username", authentication.getName());
        model.addAttribute("forced", user != null && user.isMustChangePassword());
        return "portal/change-password";
    }

    @PostMapping("/portal/change-password")
    public String submitChangePassword(
            @RequestParam("currentPassword") String currentPassword,
            @RequestParam("newPassword") String newPassword,
            @RequestParam(value = "confirmPassword", required = false) String confirmPassword,
            Authentication authentication,
            HttpServletRequest request,
            Model model) {
        if (authentication == null) {
            return "redirect:/portal/login";
        }
        try {
            if (confirmPassword != null && !confirmPassword.equals(newPassword)) {
                throw new IllegalArgumentException("New password and confirmation do not match");
            }
            String nextUrl = userService.changeOwnPassword(
                    new ChangeOwnPasswordRequest(currentPassword, newPassword),
                    authentication,
                    request);
            return "redirect:" + nextUrl;
        } catch (IllegalArgumentException ex) {
            User user = userRepository.findByUsernameIgnoreCase(authentication.getName()).orElse(null);
            model.addAttribute("username", authentication.getName());
            model.addAttribute("forced", user != null && user.isMustChangePassword());
            model.addAttribute("error", ex.getMessage());
            return "portal/change-password";
        }
    }
}
