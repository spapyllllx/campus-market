package com.campus.market.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改密码请求。
 *
 * <p>必须校验原密码：这是防止"会话劫持后直接改密"的最后一道防线。
 * 即便令牌泄露，攻击者不知道原密码也无法把账号彻底夺走。
 */
@Data
public class PasswordUpdateRequest {

    @NotBlank(message = "原密码不能为空")
    private String oldPassword;

    @NotBlank(message = "新密码不能为空")
    @Size(min = 6, max = 20, message = "新密码长度需为 6~20 位")
    private String newPassword;
}
