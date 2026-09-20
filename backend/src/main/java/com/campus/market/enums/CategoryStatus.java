package com.campus.market.enums;

import lombok.Getter;

/**
 * 分类启用状态枚举（P3 分类管理使用）。
 */
@Getter
public enum CategoryStatus {

    ENABLED("启用"),
    DISABLED("停用");

    private final String label;

    CategoryStatus(String label) {
        this.label = label;
    }
}
