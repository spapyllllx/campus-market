package com.campus.market.enums;

import lombok.Getter;

/**
 * 交易状态枚举。
 *
 * <p>流转（P11 落地）：
 * <pre>
 * PENDING ──卖家确认──▶ ACCEPTED ──▶ TRADING ──▶ COMPLETED
 *    │                    │             │
 *    └────────────────────┴─────────────┴──▶ CANCELLED
 * </pre>
 */
@Getter
public enum TradeStatus {

    PENDING("待确认"),
    ACCEPTED("已接受"),
    TRADING("交易中"),
    COMPLETED("已完成"),
    CANCELLED("已取消");

    private final String label;

    TradeStatus(String label) {
        this.label = label;
    }

    /** 是否已进入终态（终态不可再流转） */
    public boolean isFinished() {
        return this == COMPLETED || this == CANCELLED;
    }

    /** 是否占用商品（同一商品同时只能有一笔进行中交易） */
    public boolean isActive() {
        return this == PENDING || this == ACCEPTED || this == TRADING;
    }
}
