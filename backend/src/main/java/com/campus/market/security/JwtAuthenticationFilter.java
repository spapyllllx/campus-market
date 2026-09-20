package com.campus.market.security;

import com.campus.market.entity.User;
import com.campus.market.enums.UserRole;
import com.campus.market.enums.UserStatus;
import com.campus.market.service.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * JWT 过滤器 —— 过滤链上唯一负责"把令牌翻译成认证身份"的环节。
 *
 * <p>位置：挂在 {@code UsernamePasswordAuthenticationFilter} 之前。
 * 本项目不使用表单登录，该位置只是沿用约定，保证在任何认证机制之前先尝试 JWT。
 *
 * <p><b>为什么过滤器里要再查一次库（而不是只信令牌里的角色）：</b>
 * 令牌签发后，管理员可能已经把该账号禁用（P9）。只信令牌的话，被禁用的用户
 * 在令牌过期前仍能继续操作。查库是一次主键查询，代价极小，换来"禁用即时生效"。
 *
 * <p>令牌无效/过期时<b>不抛异常、不写响应</b>，直接放行到下一环：
 * 后续授权判定发现"没有认证身份"，会交给 SecurityConfig 里配置的 401 处理器，
 * 返回统一结构的 {@code Result(401)}。这样"没带令牌"和"令牌过期"返回一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** Spring Security 的角色前缀约定：hasRole("ADMIN") 实际匹配 "ROLE_ADMIN" */
    private static final String ROLE_PREFIX = "ROLE_";

    private final JwtTokenProvider jwtTokenProvider;
    private final UserService userService;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String token = resolveToken(request);

        if (StringUtils.hasText(token) && jwtTokenProvider.validate(token)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                Long userId = jwtTokenProvider.getUserIdFromToken(token);
                User user = userService.getById(userId);

                if (user != null && user.getStatus() == UserStatus.ACTIVE) {
                    LoginUser loginUser = LoginUser.builder()
                            .userId(user.getId())
                            .username(user.getUsername())
                            .nickname(user.getNickname())
                            .role(user.getRole() == null ? UserRole.USER : user.getRole())
                            .status(user.getStatus())
                            .build();

                    UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                            loginUser, null, List.of(new SimpleGrantedAuthority(ROLE_PREFIX + loginUser.getRole().name())));
                    authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                } else {
                    log.debug("[security] 令牌对应用户不存在或已被禁用，userId={}", userId);
                }
            } catch (Exception e) {
                // 单个请求的认证失败不能影响整个过滤链，兜住后按"未认证"处理
                log.warn("[security] 认证处理异常，按未认证放行：{}", e.getMessage());
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }

    /**
     * 从请求头提取令牌。缺失或前缀不对都返回 null（视为未携带令牌）。
     */
    private String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(jwtTokenProvider.getHeaderName());
        if (!StringUtils.hasText(header)) {
            return null;
        }
        String prefix = jwtTokenProvider.getPrefix();
        if (prefix != null && header.startsWith(prefix)) {
            return header.substring(prefix.length()).trim();
        }
        return null;
    }
}
