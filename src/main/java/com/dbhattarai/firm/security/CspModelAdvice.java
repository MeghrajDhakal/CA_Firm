package com.dbhattarai.firm.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Exposes the per-request CSP nonce to Thymeleaf templates.
 */
@ControllerAdvice
public class CspModelAdvice {

    @ModelAttribute("cspNonce")
    public String cspNonce(HttpServletRequest request) {
        Object attr = request.getAttribute(CspNonceFilter.CSP_NONCE_ATTR);
        return attr != null ? attr.toString() : "";
    }
}
