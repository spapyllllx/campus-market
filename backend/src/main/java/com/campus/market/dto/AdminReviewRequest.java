package com.campus.market.dto;

import lombok.Data;

/**
 * 人工复核动作入参 —— P9（接口契约 §8.8.5）。
 *
 * <p>两个动作共用：{@code POST /admin/audits/{productId}/approve} 与
 * {@code POST /admin/audits/{productId}/reject}。
 *
 * <p><b>为什么拒绝时注释必填</b>（P9 参数 D）：
 * {@code reject_reason} 会原样出现在卖家的「我的商品」里，是这条业务链路上
 * <b>唯一能解释"为什么被拒"的东西</b>。一句空的拒绝理由等于把卖家晾在那里，
 * 也让 P9 的"可解释、可复核"落空。通过时注释可选（人工确认合规）。
 *
 * <p>长度上限由服务层按 {@code reject_reason} VARCHAR(500) 截断，
 * 不在这里做校验 —— 与 P7 的 {@code audit_comment} 处理口径一致。
 */
@Data
public class AdminReviewRequest {

    /** 复核意见：通过时可选；拒绝时必填（拒绝原因原文） */
    private String comment;
}
