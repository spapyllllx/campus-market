package com.campus.market.enums;

import lombok.Getter;

/**
 * 交易支付状态枚举 —— 2026-11-18 迭代十（模拟支付）。
 *
 * <p><b>与 TradeStatus 正交</b>：交易状态机不变（PENDING → TRADING → COMPLETED），
 * 支付是挂在交易上的独立维度 —— TRADING 阶段买家可付款（UNPAID → PAID），
 * 已付款的交易被取消时模拟退款（PAID → REFUNDED）。
 *
 * <p><b>收货前置</b>：买家「确认收货」要求已支付（PAID）——先付款后收货的电商习惯；
 * 未支付的 TRADING 交易，买家看到的是「模拟支付」按钮而不是「确认收货」。
 */
@Getter
public enum TradePayStatus {

    UNPAID("未支付"),
    PAID("已支付"),
    REFUNDED("已退款");

    private final String label;

    TradePayStatus(String label) {
        this.label = label;
    }

    /** 是否处于已付款（REFUNDED 表示钱已退回，不算仍持有付款） */
    public boolean isPaid() {
        return this == PAID;
    }
}
