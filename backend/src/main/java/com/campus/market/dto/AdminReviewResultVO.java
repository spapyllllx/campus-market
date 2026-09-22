package com.campus.market.dto;

import com.campus.market.enums.AuditResult;
import com.campus.market.enums.ProductStatus;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 人工复核动作返回值 —— P9（接口契约 §8.8.5）。
 *
 * <p>一次人工复核动作发生后，前端需要立刻拿到四件事，所以这里都给出来而不只是"成功"：
 * <ol>
 *   <li>{@link #productStatus}：商品被复核后的最终状态（通过 → {@code ON_SALE}；拒绝 → {@code REJECTED}）；</li>
 *   <li>{@link #finalResult}：人工终裁结论（与 §6.11 的 {@code final_result} 同值）；</li>
 *   <li>{@link #auditRecordId}：本次动作在 {@code product_audit} 里**新落的那一行**的 id
 *       —— 它让"人工动作确实留痕了"这件事能被接口层直接断言，而不必查库；</li>
 *   <li>{@link #reviewerId}：复核管理员 id（与 {@code reviewer_id} 同值，便于审计）。</li>
 * </ol>
 *
 * <p>面向用户的提示文案不在这里，而在统一返回结构的 {@code message} 里
 * （{@code Result.message}）—— 前端直接展示后端原文，不得自行拼接（总指令第二十七条）。
 */
@Data
public class AdminReviewResultVO {

    private Long productId;

    private ProductStatus productStatus;

    private String productStatusLabel;

    /** 人工终裁结论：PASS / REJECT */
    private AuditResult finalResult;

    private String finalResultLabel;

    /** 本次人工动作新落的 {@code product_audit} 行 id */
    private Long auditRecordId;

    private Long reviewerId;

    /** 恒为 1（本次动作本身就是一次人工复核） */
    private Integer manualReviewed;

    private LocalDateTime auditTime;
}
