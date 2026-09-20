package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.UserRole;
import com.campus.market.enums.UserStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户实体 —— 表 user。
 *
 * <p>信誉分刻意不放在本表：user_credit 是信誉分的唯一权威来源，
 * 两处冗余会导致「评价后信誉更新」出现双写不一致（总指令第四十三条）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("user")
public class User extends BaseEntity {

    /** 登录账号，唯一 */
    private String username;

    /** BCrypt 哈希，禁止明文落库 */
    private String password;

    private String nickname;

    /** 角色：USER / ADMIN */
    private UserRole role;

    private String avatar;

    /** 手机号：不对外公开展示（总指令第二十六条） */
    private String phone;

    private String email;

    private String college;

    /** 学号，唯一，可空 */
    private String studentNo;

    private String bio;

    /** 账号状态：ACTIVE / DISABLED */
    private UserStatus status;

    /** 逻辑删除：0-正常 1-已删除 */
    @TableLogic
    private Integer deleted;
}
