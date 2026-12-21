package com.campus.market.enums;

import lombok.Getter;

/**
 * 违约方 —— 违约与售后处理（L1，2026-11-18）。
 *
 * <p>申报取消时由申报方在 {@code breachParty} 参数中指出（"是谁违约了"），
 * 管理员确认后按此扣减对应一方的信誉分。买家违约 = 放鸽子 / 到手刀；
 * 卖家违约 = 成交后反悔 / 货不对板。
 */
@Getter
public enum BreachParty {

    /** 违约方是买家 */
    BUYER("买家"),

    /** 违约方是卖家 */
    SELLER("卖家");

    private final String label;

    BreachParty(String label) {
        this.label = label;
    }
}
