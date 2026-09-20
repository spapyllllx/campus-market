package com.campus.market.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * JWT 配置 —— 对应 application.yml 的 {@code campus.jwt} 节点。
 *
 * <p><b>密钥一律走外部配置，代码里不留任何默认值（P2 收尾整改）：</b>
 * 密钥硬编码会随源码一起进 Git，任何人拿到仓库都能伪造令牌直接变成管理员。
 * 真实值放在 {@code docker/.env}（已被 .gitignore 忽略），
 * 由 {@code source scripts/dev-env.sh} 加载为环境变量 {@code JWT_SECRET}。
 * 缺失时由 {@code CampusMarketApplication} 的启动前置校验拦下，
 * 并在 {@code JwtTokenProvider} 里再做一次兜底检查。
 */
@Data
@Component
@ConfigurationProperties(prefix = "campus.jwt")
public class JwtProperties {

    /**
     * 签名密钥。HMAC 要求 ≥ 32 字节（256 bit），不足时 JwtTokenProvider 启动即失败。
     * 此处<b>刻意不设默认值</b>，否则默认值本身就是一次密钥泄露。
     */
    private String secret;

    /** 令牌有效期（小时） */
    private long expirationHours = 24;

    /** 承载令牌的请求头名 */
    private String header = "Authorization";

    /** 令牌前缀，后端解析时按此前缀截取。注意结尾空格 */
    private String prefix = "Bearer ";
}
