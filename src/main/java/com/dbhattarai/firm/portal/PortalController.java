package com.dbhattarai.firm.portal;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * MVC view controller for the internal staff portal pages.
 */
@Controller
public class PortalController {

    @GetMapping("/portal/login")
    public String login() {
        return "portal/login";
    }

    @GetMapping({"/portal", "/portal/"})
    public String dashboard() {
        return "portal/dashboard";
    }
}
