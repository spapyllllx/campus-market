package com.campus.market.config;

import com.campus.market.common.Result;
import com.campus.market.common.ResultCode;
import com.campus.market.enums.UserRole;
import com.campus.market.security.JwtAuthenticationFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.io.IOException;
import java.util.List;

/**
 * Spring Security 配置 —— P2 认证鉴权体系的入口。
 *
 * <p><b>放行路径是整个阶段最大的风险点</b>（任务书已登记：配置错会导致接口"全放行"或"全拦截"）。
 * 因此这里只放行一个最小白名单，其余一律 {@code anyRequest().authenticated()}，
 * 并且白名单写成常量数组以便一眼核对。新增公开接口时必须显式加进这里，
 * 否则会静默变成"必须登录"——这是有意设计的"默认拒绝"。
 *
 * <p>路径说明：本项目 context-path = {@code /api}，
 * Spring Security 匹配的是去掉 context-path 之后的 servlet 路径，
 * 所以这里写 {@code /auth/login} 而不是 {@code /api/auth/login}。
 *
 * <p>三个关键开关：
 * <ul>
 *   <li><b>关闭 CSRF</b>：令牌放在请求头而非 Cookie，且无 Session，CSRF 无从发起；
 *       不关的话所有 POST/PUT/DELETE 会被 403 拦掉，是这个阶段最常见的"接口全挂"原因。</li>
 *   <li><b>STATELESS</b>：禁用 Session，保证服务无状态、可水平扩展。</li>
 *   <li><b>自定义 401/403 处理器</b>：Spring Security 默认会把未认证请求重定向到登录页，
 *       前后端分离下前端只会收到一段 HTML。这里改成返回统一 {@link Result} 结构。</li>
 * </ul>
 *
 * <p>注意：BCrypt 的 {@code PasswordEncoder} 不在这里声明，而在 {@code PasswordEncoderConfig}。
 * 放本类会导致 SecurityConfig → 过滤器 → UserService → PasswordEncoder → SecurityConfig 的循环依赖。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    /**
     * 无需登录即可访问的路径白名单。
     * 只包含：健康检查、注册、登录。其余一律需令牌。
     */
    public static final String[] WHITELIST = {
            "/health",
            "/auth/register",
            "/auth/login"
    };

    /**
     * 按方法放行的公开只读接口（P3 起引入）：
     * 公开分类树 —— 游客浏览市场、按分类筛选都需要它。
     * 注意只放行 GET：写操作在 {@code /admin/categories}，受管理员角色保护。
     * 用方法级放行而不是塞进 {@link #WHITELIST}（那会连 POST/DELETE 一起放），
     * 保持"默认拒绝"原则。
     */
    public static final String[] PUBLIC_GET = {
            "/categories/tree"
    };

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ObjectMapper objectMapper;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // 前后端分离 + JWT 无 Cookie/Session，CSRF 无攻击面，关闭后 POST/PUT/DELETE 才不会被拦
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                // 无状态：不创建也不使用 HttpSession
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // 跨域预检请求直接放行，否则 OPTIONS 会被 401 拦掉导致浏览器报 CORS 错误
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(WHITELIST).permitAll()
                        // P3：公开只读接口按方法放行（游客浏览市场需要公开分类树）
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET).permitAll()
                        // 管理员接口统一前缀。hasRole 会自动补 ROLE_ 前缀
                        .requestMatchers("/admin/**").hasRole(UserRole.ADMIN.name())
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonEntryPoint(ResultCode.UNAUTHORIZED))
                        .accessDeniedHandler(jsonAccessDeniedHandler(ResultCode.FORBIDDEN)))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * 跨域配置：开发期 Vite(5173) 直连后端时需要。
     * 走 Vite 代理时是同源，本配置不会生效，属于兜底。
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("http://localhost:5173", "http://127.0.0.1:5173"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    // ---------- 统一结构的 401 / 403 ----------

    private AuthenticationEntryPoint jsonEntryPoint(ResultCode resultCode) {
        return (request, response, ex) ->
                writeJson(response, resultCode.getCode(), resultCode.getMessage());
    }

    private AccessDeniedHandler jsonAccessDeniedHandler(ResultCode resultCode) {
        return (request, response, ex) ->
                writeJson(response, resultCode.getCode(), resultCode.getMessage());
    }

    /**
     * HTTP 状态码与业务码一致（401/403），响应体仍是 {@link Result}。
     * 这样 curl 能直接看到 401，前端也能用 code 判断，两边都不用猜。
     */
    private void writeJson(HttpServletResponse response, int code, String message) throws IOException {
        response.setStatus(code);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), Result.fail(code, message));
    }
}
