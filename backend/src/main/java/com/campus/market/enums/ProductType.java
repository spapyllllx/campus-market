package com.campus.market.enums;

import lombok.Getter;

/**
 * 商品类型枚举 —— 求购/需求广场（2026-11-19 新增）。
 *
 * <p>与 {@code product.product_type}（{@code ENUM('SALE','WANT')}）、
 * {@code docs/接口契约.md} §4.5、{@code frontend/src/constants/enums.js} 的
 * {@code PRODUCT_TYPE} 一一对应，四处必须同步修改。
 *
 * <p><b>为什么用"类型"而不是新建一张 want 表</b>：求购帖与出售帖字段完全同构
 * （标题 / 描述 / 分类 / 价格 / 成色 / 交易方式 / 图片），差异只有两处 ——
 * ① 价格的语义（售价 vs 期望价）；② 交易里"谁发起、谁确认"。
 * 为它单开表会让审核、搜索、收藏、会话、交易五条链路各写两份，长期必然漂移。
 *
 * <p><b>交易角色语义（重要，字段名不改）</b>：
 * <pre>
 *   SALE：buyer_id = 买家（发起会话的一方）   seller_id = 卖家（商品发布者）
 *   WANT：buyer_id = 供货方（发起会话的一方） seller_id = 需求方（求购帖发布者）
 * </pre>
 * 也就是说求购场景下"发起会话的一方"依然落在 {@code buyer_id}，只是语义变成供货方；
 * 付款与确认收货则由<b>需求方</b>完成（谁收货谁付款）。见 {@code TradeServiceImpl}。
 */
@Getter
public enum ProductType {

    /** 出售：价格 = 售价，发布者 = 卖家 */
    SALE("出售"),

    /** 求购需求：价格 = 期望价/预算，发布者 = 需求方 */
    WANT("求购");

    private final String label;

    ProductType(String label) {
        this.label = label;
    }

    /**
     * 价格在该类型下的语义（"售价" / "期望价"）。
     *
     * <p>由后端下发而不是前端按类型拼文案：与「状态一律成对返回枚举与中文」同一条纪律
     * （总指令第二十七条），文案只在一个地方维护。
     */
    public String priceLabel() {
        return this == WANT ? "期望价" : "售价";
    }

    /** {@code trade.buyer_id} 一侧的角色名：出售=买家，求购=供货方 */
    public String buyerRoleLabel() {
        return this == WANT ? "供货方" : "买家";
    }

    /** {@code trade.seller_id} 一侧的角色名：出售=卖家，求购=需求方 */
    public String sellerRoleLabel() {
        return this == WANT ? "需求方" : "卖家";
    }

    /** 宽松解析（null / 空 → SALE）。非法值交给 Spring 的类型转换直接 400，不在这里静默兜底 */
    public static ProductType defaultIfNull(ProductType type) {
        return type == null ? SALE : type;
    }
}
