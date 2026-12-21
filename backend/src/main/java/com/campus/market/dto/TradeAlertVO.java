package com.campus.market.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 交易下架提醒 VO（2026-11-20 迭代十五，接口契约 §8.10.11）。
 *
 * <p>口径：当前用户<b>参与中</b>（{@code PENDING / ACCEPTED / TRADING}）的交易，
 * 其商品当前处于 {@code OFF_SHELF} —— 无论下架来自卖家自主、管理员违规下架还是举报成立。
 * 提醒交给前端弹窗：用户可能在任何页面，所以它必须是轻量列表（不是分页的 {@link TradeVO}）。
 *
 * <p><b>为什么用"当前状态对账"而不是"下架事件表"：</b>不新增表、不新增事件写入点
 * （下架有三个入口：卖家 changeStatus、管理员下架、举报成立，逐个埋点必然漂移）；
 * 只要交易还活着而商品已下架，对账查询天然命中，三个入口自动全覆盖。
 * 前端以 tradeId 做已弹去重，交易取消/完成后查询不再返回，弹窗自然收敛。
 */
@Data
public class TradeAlertVO {

    /** 交易 ID（前端以此做"已提醒"去重键） */
    private Long id;

    /** 交易编号（对外展示） */
    private String tradeNo;

    private Long productId;

    /** 商品标题 */
    private String productTitle;

    /** 商品主图 URL（可为空） */
    private String productCover;

    /** 商品类型中文：出售 / 求购 */
    private String productTypeLabel;

    /** 我在这笔交易中的角色名（出售=买家/卖家；求购=供货方/需求方，后端推导） */
    private String myRoleLabel;

    /** 交易状态枚举名 */
    private String tradeStatus;

    /** 交易状态中文 */
    private String tradeStatusLabel;

    /** 交易创建时间 */
    private LocalDateTime createTime;
}
