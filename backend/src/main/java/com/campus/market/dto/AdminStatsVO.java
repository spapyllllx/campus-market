package com.campus.market.dto;

import lombok.Data;

/**
 * 管理员统计总览 VO —— P15（接口契约 §8.13.2）。
 *
 * <p>一次请求返回全部统计卡片数据；所有字段由后端聚合 SQL 计算，
 * 前端零聚合、零拼接（防止口径漂移）。无数据时计数为 0、平均值为 {@code null}（前端显示"—"）。
 *
 * <p>口径要点（负责人 2026-09-24 拍板，详见契约 §8.13.2）：
 * <ul>
 *   <li>待人工审核数按 {@code product.status = MANUAL_REVIEW} 计（与商品生命周期一致）；</li>
 *   <li>审核通过 / 拒绝按 {@code product_audit} 最终结果计（人工行看 final_result、
 *       未被复核的 AI 行看 audit_result），保留历史；</li>
 *   <li>信誉统计直接读 {@code user_credit} 权威值（P14 全量重算已钉死），<b>绝不重算</b>。</li>
 * </ul>
 */
@Data
public class AdminStatsVO {

    /* ---- 用户 ---- */

    /** 用户总数（含管理员，不含逻辑删除） */
    private Long userTotal;

    /* ---- 商品 ---- */

    /** 商品总数（不含逻辑删除，含出售 + 求购） */
    private Long productTotal;

    /** 在售商品数（ON_SALE，含正在求购） */
    private Long productOnSale;

    /** 待审核商品数（PENDING_REVIEW / AI_REVIEWING，审核链路中尚未出结论） */
    private Long productPendingReview;

    /** 待人工审核商品数（MANUAL_REVIEW，按商品状态计） */
    private Long productManualReview;

    // ---- 2026-11-19（spapy 要求）：商品口径按出售 / 求购拆分（迭代十四遗留项）----

    /** 出售商品总数（product_type = SALE） */
    private Long saleProductTotal;

    /** 求购需求总数（product_type = WANT） */
    private Long wantProductTotal;

    /** 在售出售商品数（SALE + ON_SALE） */
    private Long saleOnSale;

    /** 正在求购数（WANT + ON_SALE） */
    private Long wantOnSale;

    /* ---- 交易 ---- */

    /** 交易总数 */
    private Long tradeTotal;

    /** 完成交易数（COMPLETED） */
    private Long tradeCompleted;

    /* ---- 审核（product_audit 最终结论） ---- */

    /** 审核通过数量（最终结论 PASS） */
    private Long auditPassed;

    /** 审核拒绝数量（最终结论 REJECT） */
    private Long auditRejected;

    /* ---- AI 审核（只聚合 product_audit，不碰审核链路） ---- */

    /** AI 审核总量（audit_source = AI） */
    private Long aiAuditTotal;

    /** AI 自动通过（audit_result = PASS） */
    private Long aiAutoPass;

    /** AI 自动拒绝（audit_result = REJECT） */
    private Long aiAutoReject;

    /** AI 转人工（audit_result = MANUAL_REVIEW） */
    private Long aiToManual;

    /** 人工复核数量（audit_source = MANUAL，一行 = 一次人工审核动作） */
    private Long manualReviewCount;

    /* ---- 评价 ---- */

    /** 评价总数 */
    private Long reviewTotal;

    /** 平均评分（AVG(rating)，1~5，保留 2 位小数；无评价为 null） */
    private Double reviewAvgRating;

    /* ---- 信誉（直接读 user_credit 权威值） ---- */

    /** 全平台用户信誉均值（保留 2 位小数；无数据为 null） */
    private Double creditAvgScore;

    /** 信誉优秀人数（score >= 90） */
    private Long creditExcellent;

    /** 信誉良好人数（70 <= score < 90） */
    private Long creditGood;

    /** 信誉一般人数（40 <= score < 70） */
    private Long creditMedium;

    /** 信誉低分人数（score < 40） */
    private Long creditLow;
}
