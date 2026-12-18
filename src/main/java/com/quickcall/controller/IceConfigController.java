package com.quickcall.controller;

import com.quickcall.service.TurnCredentialService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class IceConfigController {
    private final TurnCredentialService turnCredentialService;

    public IceConfigController(TurnCredentialService turnCredentialService) {
        this.turnCredentialService = turnCredentialService;
    }

    @GetMapping("/ice-config")
    public TurnCredentialService.IceConfig get() {
        return turnCredentialService.getIceConfig();
    }
}
