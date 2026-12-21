package com.campus.market.enums;

import lombok.Getter;

/**
 * 商品状态枚举。
 *
 * <p>与 docs/接口契约.md 第 4.1 节、frontend/src/constants/enums.js 的 PRODUCT_STATUS 一一对应，
 * 三处必须同步修改。
 *
 * <p>合法流转（P7 落地审核链路；P11 补上交易链路 `ON_SALE ⇄ TRADING → SOLD`）：
 * <pre>
 * DRAFT ──提交──▶ PENDING_REVIEW ──▶ AI_REVIEWING ─┬─▶ APPROVED ──▶ ON_SALE ──▶ TRADING ──▶ SOLD
 *                                                  ├─▶ REJECTED
 *                                                  └─▶ MANUAL_REVIEW ─(人工通过)─▶ ON_SALE
 *
 * 另两条「横切」流转（与上图的审核链路正交）：
 *   ON_SALE / TRADING ──▶ OFF_SHELF（用户或管理员下架）
 *   TRADING ──▶ ON_SALE（P11：交易取消，商品重新回到在售）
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

    /**
     * 是否可被普通用户在公开市场看到。
     *
     * <p><b>2026-11-18 收紧（迭代十一「确认即占用」，决策记录见 docs/项目纪要.md）</b>：只剩 {@code ON_SALE}。
     * 此前 {@code TRADING} 也公开（让广场能看到"交易中"角标），实测暴露两个问题：
     * ① 对普通买家毫无价值——本来就不能对交易中的商品发起交易；② 泄露卖家"已成交"动态。
     * 现在交易中商品**仅该商品进行中交易的买卖双方（+管理员）可见**，
     * 参与方豁免由 {@code TradeService#isParticipantOfActiveTrade} 统一裁决
     * （详情 / 发起会话 / 收藏三处守卫同一口径）。
     * 另注：卖家确认交易前交易处于 {@code PENDING}，商品**仍是 ON_SALE 并保持公开**，
     * 便于多买家继续沟通比价；只有 accept 才把它推进 {@code TRADING} 并同时收窄可见性。
     */
    public boolean isPubliclyVisible() {
        return this == ON_SALE;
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

    /**
     * <b>合法流转判定（P7 落地）—— 全系统唯一的"状态机真值表"。</b>
     *
     * <p>为什么需要它（总指令第二十八条、第四十三条 + P7 执行纪律第 5 条）：
     * 改变 {@code product.status} 的路径不止一条（卖家自主流转、审核链路、P9 人工复核），
     * 如果各自写一份 if，迟早会出现"某条路能直接把商品置成 ON_SALE"。
     * 把真值表收口到一个静态方法里，任何新增的写状态路径都必须先过这里。
     *
     * <p>真值表（与类注释的状态机图、{@code docs/接口契约.md} §4.1 一一对应）：
     * <pre>
     * DRAFT          → PENDING_REVIEW                                  提交
     * PENDING_REVIEW → AI_REVIEWING | REJECTED | MANUAL_REVIEW         审核链路启动 / 直接出结论
     * AI_REVIEWING   → APPROVED | REJECTED | MANUAL_REVIEW             三种审核结论
     * APPROVED       → ON_SALE | REJECTED                              同事务上架 / 复核改判
     * MANUAL_REVIEW  → APPROVED | REJECTED | PENDING_REVIEW            P9 人工结论 / 卖家编辑重审
     * REJECTED       → PENDING_REVIEW                                  卖家编辑后重审
     * ON_SALE        → OFF_SHELF | TRADING | PENDING_REVIEW            下架 / 进入交易 / 编辑重审
     * OFF_SHELF      → PENDING_REVIEW                                  重新申请上架 / 编辑重审
     * TRADING        → SOLD | OFF_SHELF                                交易完成 / 交易中下架
     * SOLD           → （终态，无出边）
     * </pre>
     *
     * <p><b>注意它不替代更窄的规则</b>：{@code PUT /products/{id}/status} 只允许卖家自主的两条
     * （{@code ON_SALE → OFF_SHELF}、{@code OFF_SHELF → PENDING_REVIEW}），
     * 这里判"合法"只是必要条件、不是充分条件 —— 卖家侧仍要再过一遍自己的窄规则。
     * 反过来，本方法就是"审核链路能写哪些状态"的充分依据。
     *
     * <p>同一状态、任一 null 一律返回 {@code false}（"没变化"不是一次流转）。
     */
    public static boolean isLegalTransition(ProductStatus from, ProductStatus to) {
        if (from == null || to == null || from == to) {
            return false;
        }
        return switch (from) {
            case DRAFT -> to == PENDING_REVIEW;
            case PENDING_REVIEW -> to == AI_REVIEWING || to == REJECTED || to == MANUAL_REVIEW;
            case AI_REVIEWING -> to == APPROVED || to == REJECTED || to == MANUAL_REVIEW;
            case APPROVED -> to == ON_SALE || to == REJECTED;
            case MANUAL_REVIEW -> to == APPROVED || to == REJECTED || to == PENDING_REVIEW;
            case REJECTED -> to == PENDING_REVIEW;
            case ON_SALE -> to == OFF_SHELF || to == TRADING || to == PENDING_REVIEW;
            case OFF_SHELF -> to == PENDING_REVIEW;
            case TRADING -> to == SOLD || to == OFF_SHELF || to == ON_SALE;
            case SOLD -> false;
        };
    }
}
