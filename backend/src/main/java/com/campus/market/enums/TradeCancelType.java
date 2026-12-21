package com.campus.market.enums;

import lombok.Getter;

/**
 * 交易取消类型 —— 违约与售后处理（L1，2026-11-18）。
 *
 * <p>{@code MUTUAL} 是历史数据的默认口径（建列时 DEFAULT 'MUTUAL'，不回填）；
 * {@code BREACH} 表示「违约取消」：任一方在取消时携带 {@code breachParty} 申报违约，
 * 记录违约方，但**扣分必须等管理员确认**（POST /admin/transactions/{id}/breach）后才发生。
 */
@Getter
public enum TradeCancelType {

    /** 协商取消（默认；不算违约、不扣分） */
    MUTUAL("协商取消"),

    /** 违约取消（已记录违约方；扣分由管理员确认后触发） */
    BREACH("违约取消");

    private final String label;

    TradeCancelType(String label) {
        this.label = label;
    }
}
