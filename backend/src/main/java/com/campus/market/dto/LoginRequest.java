package com.campus.market.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 登录请求。
 *
 * <p>登录失败一律返回"用户名或密码错误"，不区分"账号不存在"和"密码错误"——
 * 区分了就等于给了攻击者一个免费的账号枚举接口。
 */
@Data
public class LoginRequest {

    @NotBlank(message = "用户名不能为空")
    private String username;

    @NotBlank(message = "密码不能为空")
    private String password;
}
