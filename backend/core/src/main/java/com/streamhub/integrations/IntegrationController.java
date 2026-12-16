package com.streamhub.integrations;


import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


@RestController
@RequestMapping("/api/integrations")
public class IntegrationController {
    public record SaveRequest(String baseUrl, String username, String secret, Boolean enabled) {}

    private final IntegrationService service;
    private final List<ServiceCheck> checks;

    public IntegrationController(IntegrationService service, List<ServiceCheck> checks) {
        this.service = service;
        this.checks = checks;
    }

    @GetMapping
    public List<IntegrationService.View> list() { return service.list(); }

    @PutMapping("/{svc}")
    public List<IntegrationService.View> save(@PathVariable String svc, @RequestBody SaveRequest req) {
        service.save(Svc.valueOf(svc.toUpperCase()), req.baseUrl(), req.username(), req.secret(),
            req.enabled() == null || req.enabled());
        return service.list();
    }

    @PostMapping("/{svc}/test")
    public Map<String, Object> test(@PathVariable String svc) {
        Svc s = Svc.valueOf(svc.toUpperCase());
        try {
            String detail = checks.stream().filter((c) -> c.handles(s)).findFirst()
                .orElseThrow(() -> new IllegalStateException(s.label() + ": este módulo não está instalado")).check(s);
            return Map.of("ok", true, "message", detail);
        } catch (Exception e) {
            return Map.of("ok", false, "message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }
}
