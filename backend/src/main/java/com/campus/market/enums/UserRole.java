package com.campus.market.enums;

import lombok.Getter;

/**
 * 用户角色枚举。
 *
 * <p>注意：商品审核 Agent 不是角色，它是后端的一个服务模块，
 * 不拥有任何账号，也不出现在 role 字段中（见总指令第二、二十五条）。
 */
@Getter
public enum UserRole {

    USER("普通用户"),
    ADMIN("管理员");

    private final String label;

    UserRole(String label) {
        this.label = label;
    }
}
