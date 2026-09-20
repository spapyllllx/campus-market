package com.campus.market.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改个人资料请求。
 *
 * <p>可改字段与 {@code user} 表一一对应，但<b>不含 username / role / status</b>：
 * <ul>
 *   <li>username 是登录账号，改它会影响已签发令牌与所有外键语义，P2 不开放；</li>
 *   <li>role / status 是权限字段，只能由管理员通过后台接口改，否则等于自我提权。</li>
 * </ul>
 * 学号带唯一约束，改成他人学号会被数据库唯一索引挡住，Service 层转成 409 返回。
 */
@Data
public class UserProfileUpdateRequest {

    @NotBlank(message = "昵称不能为空")
    @Size(max = 50, message = "昵称不能超过 50 个字符")
    private String nickname;

    @Size(max = 255, message = "头像地址过长")
    private String avatar;

    @Size(max = 100, message = "学院名称过长")
    private String college;

    @Size(max = 50, message = "学号过长")
    private String studentNo;

    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号格式不正确")
    private String phone;

    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱过长")
    private String email;

    @Size(max = 255, message = "个人简介不能超过 255 个字符")
    private String bio;
}
