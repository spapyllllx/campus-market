package com.campus.market;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.List;

/**
 * 校园智能闲置物品交易与管理系统 - 后端启动类
 */
@SpringBootApplication
@MapperScan("com.campus.market.mapper")
public class CampusMarketApplication {

    /** 必须由环境提供、且一旦缺失绝不能静默兜底的敏感配置项 */
    private static final List<String> REQUIRED_SECRET_ENVS = List.of(
            "DB_PASSWORD",
            "JWT_SECRET",
            "CAMPUS_ADMIN_PASSWORD");

    public static void main(String[] args) {
        failFastOnMissingSecrets();
        SpringApplication.run(CampusMarketApplication.class, args);
    }

    /**
     * 敏感配置缺失时提前拦下，给出可执行的修复指引。
     *
     * <p><b>为什么需要这道拦截（P2 收尾实测）</b>：Spring Boot 默认
     * {@code ignoreUnresolvablePlaceholders = true}，即占位符解析不到时<b>不会报错</b>，
     * 而是把字面量原样当成配置值使用。实测后果：
     * <ul>
     *   <li>{@code DB_PASSWORD} 缺失 → 字面量 {@code "${DB_PASSWORD}"} 被当成口令发给 MySQL，
     *       报出的是平平无奇的 {@code Access denied ... (using password: YES)}，
     *       看起来完全像"口令写错了"，实际却是"环境变量没传进来"；</li>
     *   <li>{@code CAMPUS_ADMIN_PASSWORD} 缺失 → 管理员初始口令会变成字面量字符串，
     *       而该字面量就写在源码里，等于公开了一个可用口令。</li>
     * </ul>
     *
     * <p>实测对照（同一段代码，仅改环境变量）：
     * {@code DB_PASSWORD} 缺失 → {@code (using password: YES)}；
     * 设为空串 → {@code (using password: NO)}。两者措辞几乎一样，仅凭日志无法区分，
     * 因此必须在启动前显式判断。
     */
    private static void failFastOnMissingSecrets() {
        List<String> missing = REQUIRED_SECRET_ENVS.stream()
                .filter(name -> {
                    String value = System.getenv(name);
                    return value == null || value.isBlank();
                })
                .toList();
        if (missing.isEmpty()) {
            return;
        }
        System.err.printf("""
                ============================================================
                启动中止：以下必需的环境变量未取到 → %s

                这些敏感配置已不再写进 application.yml（避免随代码入库），
                真实值放在 docker/.env，由 scripts/dev-env.sh 自动加载。

                修复方式（任选其一）：
                  1) 推荐：先 source scripts/dev-env.sh 再启动
                     source scripts/dev-env.sh
                     cd backend && mvn spring-boot:run
                  2) 若 docker/.env 不存在，先按模板创建并填写：
                     cp docker/.env.example docker/.env
                ============================================================
                %n""", String.join(", ", missing));
        System.exit(1);
    }
}
