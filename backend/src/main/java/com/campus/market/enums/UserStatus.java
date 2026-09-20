package com.campus.market.enums;

import lombok.Getter;

/**
 * 用户账号状态枚举（管理员禁用/启用账号，P9 后台使用）。
 */
@Getter
public enum UserStatus {

    ACTIVE("正常"),
    DISABLED("已禁用");

    private final String label;

    UserStatus(String label) {
        this.label = label;
    }
}
