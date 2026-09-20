package com.campus.market.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * JWT 配置 —— 对应 application.yml 的 {@code campus.jwt} 节点。
 *
 * <p><b>为什么密钥要走配置而不是写死在代码里（P2 已登记风险项）：</b>
 * 密钥硬编码会随源码一起进 Git，任何人拿到仓库都能伪造令牌直接变成管理员。
 * 这里给的是「本地开发默认值」，启动时若仍是默认值会打印 WARN；
 * 正式演示/部署前用环境变量 {@code JWT_SECRET} 覆盖即可，代码一行都不用改。
 */
@Data
@Component
@ConfigurationProperties(prefix = "campus.jwt")
public class JwtProperties {

    /** 签名密钥。HMAC 要求 ≥ 32 字节（256 bit），不足时 JwtTokenProvider 启动即失败 */
    private String secret = "campus-market-local-dev-secret-please-change-me-32bytes";

    /** 令牌有效期（小时） */
    private long expirationHours = 24;

    /** 承载令牌的请求头名 */
    private String header = "Authorization";

    /** 令牌前缀，后端解析时按此前缀截取。注意结尾空格 */
    private String prefix = "Bearer ";
}
