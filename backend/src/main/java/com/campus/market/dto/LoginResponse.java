package com.campus.market.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 登录响应。
 *
 * <p>关于退出登录：JWT 是无状态的，服务端不维护令牌黑名单，
 * 因此"退出"实际是前端丢弃本地令牌（后端 {@code /auth/logout} 只是语义接口 + 审计日志）。
 * 这是 JWT 的标准取舍：换取服务端无状态；若将来要求"退出即失效"，
 * 最小改动是加一个带 TTL 的令牌黑名单，或把有效期缩短。
 */
@Data
@Builder
public class LoginResponse {

    /** 令牌本身 */
    private String token;

    /** 固定为 "Bearer"，前端拼请求头时直接用，避免各处硬编码 */
    private String tokenType;

    /** 有效期（秒），前端可用于倒计时 */
    private long expiresIn;

    /** 登录用户资料 */
    private UserVO user;
}
