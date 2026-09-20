package com.campus.market.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 密码加密器 —— 刻意独立成配置类，不放进 {@link SecurityConfig}。
 *
 * <p>原因（P2 实测踩坑）：如果把 {@code PasswordEncoder} 声明在 SecurityConfig 里，
 * 会形成循环依赖 ——
 * SecurityConfig → JwtAuthenticationFilter → UserServiceImpl → PasswordEncoder → SecurityConfig，
 * 启动时直接报 "Is there an unresolvable circular reference" 且整个应用起不来。
 * 密码加密器本质上与过滤链无关，单独成类也更符合它的职责。
 *
 * <p>BCrypt 强度取默认值 10：每次编码都会生成随机盐，
 * 因此同一明文两次加密结果不同，天然抗彩虹表。
 */
@Configuration
public class PasswordEncoderConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
