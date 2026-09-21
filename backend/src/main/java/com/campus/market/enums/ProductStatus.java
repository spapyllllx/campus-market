package com.campus.market.enums;

import lombok.Getter;

/**
 * 商品状态枚举。
 *
 * <p>与 docs/接口契约.md 第 4.1 节、frontend/src/constants/enums.js 的 PRODUCT_STATUS 一一对应，
 * 三处必须同步修改。
 *
 * <p>合法流转（P7 落地）：
 * <pre>
 * DRAFT ──提交──▶ PENDING_REVIEW ──▶ AI_REVIEWING ─┬─▶ APPROVED ──▶ ON_SALE ──▶ TRADING ──▶ SOLD
 *                                                  ├─▶ REJECTED                              ▲
 *                                                  └─▶ MANUAL_REVIEW ─(人工通过)──────────────┘
 * ON_SALE / TRADING ──▶ OFF_SHELF（用户或管理员下架）
 * </pre>
 *
 * <p>说明：APPROVED 是「审核通过、等待上架」的瞬时态，后端在同一事务内紧接着置为 ON_SALE；
 * 只有 ON_SALE / TRADING 会出现在公开商品列表。
 */
@Getter
public enum ProductStatus {

    DRAFT("草稿"),
    PENDING_REVIEW("待审核"),
    AI_REVIEWING("AI审核中"),
    APPROVED("审核通过"),
    REJECTED("审核拒绝"),
    MANUAL_REVIEW("人工复核中"),
    ON_SALE("在售"),
    TRADING("交易中"),
    SOLD("已售出"),
    OFF_SHELF("已下架");

    private final String label;

    ProductStatus(String label) {
        this.label = label;
    }

    /** 是否可被普通用户在公开市场看到 */
    public boolean isPubliclyVisible() {
        return this == ON_SALE || this == TRADING;
    }

    /** 是否处于审核链路中（未出结果） */
    public boolean isUnderAudit() {
        return this == PENDING_REVIEW || this == AI_REVIEWING || this == MANUAL_REVIEW;
    }

    /** 是否允许发起新交易 */
    public boolean isTradable() {
        return this == ON_SALE;
    }

    /**
     * 是否允许卖家编辑（P4 定稿）。
     *
     * <p>锁死 {@code TRADING / SOLD}：交易记录与评价必须可追溯，
     * 交易中或已售出的商品被改动会让历史数据失真（总指令第四十三条）。
     */
    public boolean isEditable() {
        return this != TRADING && this != SOLD;
    }

    /**
     * 是否允许卖家删除（P4 定稿，逻辑删除）。
     *
     * <p>与 {@link #isEditable()} 的差异：<b>在售（ON_SALE）不允许直接删除</b>，
     * 必须先走「下架」（{@code ON_SALE → OFF_SHELF}）再删除。
     * 这样"商品突然从市场消失"总有一次明确的下架动作留痕，
     * 而不是被删除悄悄带走。审核链路中的商品（待审核/AI审核中/人工复核）允许删除，
     * 等价于"发布者撤回申请"。
     */
    public boolean isDeletable() {
        return this != ON_SALE && this != TRADING && this != SOLD;
    }
}
