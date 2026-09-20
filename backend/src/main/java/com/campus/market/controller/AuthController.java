package com.campus.market.controller;

import com.campus.market.common.Result;
import com.campus.market.dto.LoginRequest;
import com.campus.market.dto.LoginResponse;
import com.campus.market.dto.RegisterRequest;
import com.campus.market.dto.UserVO;
import com.campus.market.service.AuthService;
import com.campus.market.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口 —— 注册 / 登录 / 当前用户 / 退出。
 *
 * <p>本控制器整体在 SecurityConfig 白名单中的只有 register 与 login；
 * me / logout 必须带令牌（这也正是"未带 token 访问受保护接口返回 401"的验证点）。
 *
 * <p>{@code /auth/me} 与 {@code /users/me} 的差异：
 * 前者是"令牌是否还有效"的认证视角接口（前端启动时用来恢复登录态），
 * 后者是用户资料模块的本人资料接口。P2 两者返回同一份 UserVO，
 * 后续 /users/me 会随个人中心扩展带上更多统计字段。
 */
@Slf4j
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final UserService userService;

    /**
     * 注册。返回新用户ID。
     *
     * <p>注册成功后不自动登录：一是让"注册→登录"这段链路在演示里看得清，
     * 二是自动登录意味着注册接口也要签发令牌，权限面更大。
     */
    @PostMapping("/register")
    public Result<Long> register(@Valid @RequestBody RegisterRequest request) {
        return Result.ok("注册成功", userService.register(request));
    }

    /** 登录，返回令牌与用户资料 */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok("登录成功", authService.login(request));
    }

    /** 当前登录用户（令牌有效性自检 + 前端恢复登录态） */
    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.ok(authService.getCurrentUser());
    }

    /** 退出登录：服务端仅记审计日志，令牌失效由前端丢弃本地令牌完成 */
    @PostMapping("/logout")
    public Result<Void> logout() {
        authService.logout();
        return Result.ok("已退出登录", null);
    }
}
