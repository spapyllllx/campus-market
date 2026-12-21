package com.campus.market.enums;

import lombok.Getter;

/**
 * 举报原因类型 —— 举报功能（2026-11-18）。
 *
 * <p>枚举名与 DB 列 {@code report.reason_type} 的 ENUM 值一一对应；
 * 中文名只用于前端展示（前端也可以直接用后端下发的 {@code reasonTypeLabel}，避免两处维护）。
 */
@Getter
public enum ReportReasonType {

    /** 商品信息与实际不符（图文不符、夸大描述、冒充全新等） */
    FAKE_INFO("虚假信息"),

    /** 违禁品 / 校园不允许交易的物品 */
    PROHIBITED("违禁品"),

    /** 价格欺诈（虚标原价、恶意抬价、诱导私下加价） */
    PRICE_FRAUD("价格欺诈"),

    /** 骚扰辱骂（描述或沟通中含辱骂、人身攻击） */
    HARASSMENT("骚扰辱骂"),

    /** 其他（需在补充说明里写清楚） */
    OTHER("其他");

    private final String label;

    ReportReasonType(String label) {
        this.label = label;
    }
}
