package com.campus.market.enums;

import lombok.Getter;

/**
 * 商品成色枚举（发布商品必填，P4 使用）。
 */
@Getter
public enum ProductCondition {

    BRAND_NEW("全新"),
    LIKE_NEW("几乎全新"),
    LIGHTLY_USED("轻微使用痕迹"),
    WELL_USED("明显使用痕迹"),
    HEAVILY_USED("重度使用");

    private final String label;

    ProductCondition(String label) {
        this.label = label;
    }
}
