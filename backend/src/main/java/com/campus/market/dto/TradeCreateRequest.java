package com.campus.market.dto;

import lombok.Data;

/**
 * 发起交易入参 —— P11（接口契约 §8.10.2）。
 *
 * <p><b>为什么必带 {@code conversationId}：</b>总指令第十六、十七条要求"商品 → 沟通 → 交易"
 * 是一条连贯链路，交易必须挂在**已存在的会话**上。后端从会话取买卖双方
 * （`buyer = 会话发起方`、`seller = 商品发布者`），**不接受前端传 buyerId / sellerId / price**，
 * 否则等于把"谁和谁交易、成交多少钱"交给前端伪造（AUTH-05 违规）。
 *
 * <p><b>为什么还要 {@code productId}：</b>双参数交叉校验 —— 请求里的商品必须与会话绑定的商品一致，
 * 防止前端"串号"（拿着 A 会话去交易 B 商品）。不一致直接 409。
 *
 * <p><b>没有 price 字段</b>：成交价由后端在**发起时对商品当前价做快照**（参数 E），
 * 之后卖家改价也不影响这笔交易。
 */
@Data
public class TradeCreateRequest {

    /** 会话ID（必填）：交易的上下文来源 */
    private Long conversationId;

    /** 商品ID（必填）：必须与会话绑定的商品一致（交叉校验） */
    private Long productId;

    /** 买家留言（可选，≤255 字） */
    private String remark;
}
