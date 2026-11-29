package com.dbhattarai.firm.publicsite.controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the public institutional landing page via Thymeleaf SSR.
 */
@Controller
public class LandingController {

    private static final String PAGE_TITLE =
            "D Bhattarai & Co | Chartered Accountants (Guwahati & Naharlagun)";

    @GetMapping({"/", "/static"})
    public String landing(Model model) {
        model.addAttribute("title", PAGE_TITLE);
        return "index";
    }
}
