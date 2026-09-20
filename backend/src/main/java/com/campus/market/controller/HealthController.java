package com.campus.market.controller;

import com.campus.market.entity.Category;
import com.campus.market.mapper.CategoryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 健康检查接口，用于验证工程骨架是否正常启动，以及前后端是否可联通。
 *
 * <p>P1 起额外带一个数据库探针：真正执行一次 SQL（查分类数量），
 * 用来证明「后端 → MySQL」这条链路是通的，而不是只看应用起来了。
 * 数据库不可用时 status 仍为 UP，但 database.status 为 DOWN 并附带错误信息，
 * 便于一眼区分是应用挂了还是库挂了。
 */
@RestController
@RequiredArgsConstructor
public class HealthController {

    private final CategoryMapper categoryMapper;

    /**
     * GET /api/health
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> data = new HashMap<>();
        data.put("status", "UP");
        data.put("service", "campus-market-backend");
        data.put("timestamp", LocalDateTime.now().toString());
        data.put("database", probeDatabase());
        return data;
    }

    /**
     * 数据库探针：查一次分类表。任何异常都不向上抛，转成 DOWN 返回。
     */
    private Map<String, Object> probeDatabase() {
        Map<String, Object> db = new HashMap<>();
        try {
            Long count = categoryMapper.selectCount(null);
            Category first = categoryMapper.selectById(1L);
            db.put("status", "UP");
            db.put("categories", count);
            db.put("sampleCategory", first == null ? null : first.getName());
        } catch (Exception e) {
            db.put("status", "DOWN");
            db.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        return db;
    }
}
