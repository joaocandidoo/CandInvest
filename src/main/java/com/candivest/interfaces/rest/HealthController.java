package com.candivest.interfaces.rest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class HealthController {

    private final boolean zeBridgeEnabled;

    public HealthController(@Value("${candivest.ze-bridge.token:}") String zeBridgeToken) {
        this.zeBridgeEnabled = zeBridgeToken != null && !zeBridgeToken.isBlank();
    }

    @GetMapping({"/health", "/api/health"})
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "candivest");
        body.put("version", "1.0.0");
        body.put("timestamp", Instant.now().toString());
        body.put("zeBridgeEnabled", zeBridgeEnabled);
        return ResponseEntity.ok(body);
    }
}
