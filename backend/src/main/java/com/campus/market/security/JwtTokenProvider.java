package com.campus.market.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发与解析 —— 认证体系里唯一接触令牌加解密的地方。
 *
 * <p>刻意只暴露三个能力（签发 / 取用户ID / 校验），
 * 不把 Claims 散给业务层，避免各处自行解释令牌内容。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtTokenProvider {

    /**
     * HMAC 签名要求密钥 ≥ 32 字节（256 bit），不足时本类启动即失败（快速失败优于运行期报错）。
     * 具体用 HS256/384/512 由 jjwt 按密钥长度自动选择，不需要手工指定。
     */
    private static final int MIN_SECRET_BYTES = 32;

    /** 与 application.yml 中默认值保持一致，用于识别"还在用开发默认密钥" */
    private static final String DEFAULT_SECRET_HINT = "campus-market-local-dev-secret";

    private final JwtProperties jwtProperties;

    private SecretKey secretKey;

    @PostConstruct
    public void init() {
        byte[] keyBytes = jwtProperties.getSecret().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT 密钥过短：HS256 要求至少 " + MIN_SECRET_BYTES + " 字节，当前只有 " + keyBytes.length + " 字节。"
                    + "请通过环境变量 JWT_SECRET 或 campus.jwt.secret 配置更长的密钥。");
        }
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);

        if (jwtProperties.getSecret().contains(DEFAULT_SECRET_HINT)) {
            log.warn("[security] 当前仍在使用的 JWT 是开发默认密钥，任何拿到源码的人都能伪造管理员令牌；"
                    + "正式演示/部署前请用环境变量 JWT_SECRET 覆盖。");
        }
    }

    /** 令牌有效期（毫秒），供登录接口回传给前端 */
    public long getExpirationMillis() {
        return jwtProperties.getExpirationHours() * 60 * 60 * 1000L;
    }

    /** 请求头名，供过滤器取令牌用 */
    public String getHeaderName() {
        return jwtProperties.getHeader();
    }

    /** 令牌前缀（"Bearer "），供过滤器截取用 */
    public String getPrefix() {
        return jwtProperties.getPrefix();
    }

    /**
     * 签发令牌。载荷只放"定位用户"和"判定角色"必需的最小信息，
     * 不塞手机号/邮箱等隐私字段（令牌只是 Base64 编码，不是加密）。
     */
    public String generateToken(LoginUser loginUser) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + getExpirationMillis());

        return Jwts.builder()
                .subject(String.valueOf(loginUser.getUserId()))
                .claim("username", loginUser.getUsername())
                .claim("role", loginUser.getRole() == null ? null : loginUser.getRole().name())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(secretKey)
                .compact();
    }

    /**
     * 校验令牌是否可用（签名正确且未过期）。
     * 任何异常都吞掉并返回 false —— 令牌无效属于"未认证"，由过滤器放行给 401 处理器，
     * 不能在过滤器里抛异常，否则会变成 HTTP 500，掩盖真实的"没登录"语义。
     */
    public boolean validate(String token) {
        try {
            parseClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("[security] 令牌校验失败：{}", e.getMessage());
            return false;
        }
    }

    /** 从令牌中取用户ID。调用前必须先 {@link #validate(String)} */
    public Long getUserIdFromToken(String token) {
        return Long.parseLong(parseClaims(token).getSubject());
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
