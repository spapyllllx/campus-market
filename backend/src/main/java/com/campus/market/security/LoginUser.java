package com.campus.market.security;

import com.campus.market.enums.UserRole;
import com.campus.market.enums.UserStatus;
import lombok.Builder;
import lombok.Data;
import org.springframework.security.core.AuthenticatedPrincipal;

import java.io.Serializable;

/**
 * 登录主体 —— JWT 解析后放入 SecurityContext 的"当前用户"。
 *
 * <p>实现 {@link AuthenticatedPrincipal} 是为了让 Spring Security 的
 * {@code Authentication#getName()} 直接返回 username（否则会退化成 toString()，
 * 日志里会出现一串对象哈希，排查问题时非常难看）。
 *
 * <p>注意：本对象<b>不是</b> {@code UserDetails}。本项目不走
 * DaoAuthenticationProvider / 表单登录，过滤器链里直接由 JWT 构造认证，
 * 没有必要为了凑接口去实现七个 UserDetails 方法。
 */
@Data
@Builder
public class LoginUser implements AuthenticatedPrincipal, Serializable {

    private static final long serialVersionUID = 1L;

    /** 用户ID —— 资源归属校验的唯一依据 */
    private Long userId;

    private String username;

    private String nickname;

    private UserRole role;

    private UserStatus status;

    @Override
    public String getName() {
        return username;
    }

    /** 管理员快捷判断，避免业务代码散落字符串比较 */
    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }
}
