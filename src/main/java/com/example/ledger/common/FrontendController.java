package com.example.ledger.common;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@ConditionalOnProperty(name = "app.frontend.enabled", havingValue = "true")
public class FrontendController {
    @GetMapping({"/", "/home", "/assets", "/dashboard"})
    public String index() {
        return "forward:/index.html";
    }
}
