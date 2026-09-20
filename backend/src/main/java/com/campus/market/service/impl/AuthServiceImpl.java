package com.campus.market.service.impl;

import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.LoginRequest;
import com.campus.market.dto.LoginResponse;
import com.campus.market.dto.UserVO;
import com.campus.market.entity.User;
import com.campus.market.enums.UserStatus;
import com.campus.market.security.JwtTokenProvider;
import com.campus.market.security.LoginUser;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.AuthService;
import com.campus.market.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 认证服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    /** 账号不存在与密码错误返回同一句提示，避免成为账号枚举接口 */
    private static final String BAD_CREDENTIALS = "用户名或密码错误";

    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;

    @Override
    public LoginResponse login(LoginRequest request) {
        User user = userService.getByUsername(request.getUsername());
        if (user == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, BAD_CREDENTIALS);
        }
        if (user.getStatus() == UserStatus.DISABLED) {
            throw new BusinessException(ResultCode.FORBIDDEN, "账号已被禁用，请联系管理员");
        }
        // BCrypt 匹配：每次都会重新计算哈希，天然抗彩虹表
        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, BAD_CREDENTIALS);
        }

        LoginUser loginUser = LoginUser.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .role(user.getRole())
                .status(user.getStatus())
                .build();

        String token = jwtTokenProvider.generateToken(loginUser);
        log.info("[auth] 用户登录成功 userId={}, role={}", user.getId(), user.getRole());

        return LoginResponse.builder()
                .token(token)
                .tokenType("Bearer")
                .expiresIn(jwtTokenProvider.getExpirationMillis() / 1000)
                .user(userService.getUserProfile(user.getId()))
                .build();
    }

    @Override
    public UserVO getCurrentUser() {
        return userService.getUserProfile(SecurityUtils.getCurrentUserId());
    }

    @Override
    public void logout() {
        Long userId = SecurityUtils.getCurrentUserId();
        log.info("[auth] 用户退出登录 userId={}", userId);
    }
}
