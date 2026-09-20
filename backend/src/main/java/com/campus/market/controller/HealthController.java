package com.campus.market.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 健康检查接口，用于验证工程骨架是否正常启动，以及前后端是否可联通。
 */
@RestController
public class HealthController {

    /**
     * GET /api/health
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "UP");
        data.put("service", "campus-market-backend");
        data.put("timestamp", LocalDateTime.now().toString());
        return data;
    }
}
