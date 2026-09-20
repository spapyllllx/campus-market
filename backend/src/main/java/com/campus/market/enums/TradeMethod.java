package com.campus.market.enums;

import lombok.Getter;

/**
 * 交易方式枚举（发布商品必填，P4 使用）。
 */
@Getter
public enum TradeMethod {

    FACE_TO_FACE("校内面交"),
    CAMPUS_DELIVERY("校园配送"),
    EXPRESS("快递寄送");

    private final String label;

    TradeMethod(String label) {
        this.label = label;
    }
}
