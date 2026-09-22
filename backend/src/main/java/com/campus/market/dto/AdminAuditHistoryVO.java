package com.campus.market.dto;

import com.campus.market.entity.ProductAudit;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 审核历史元素 —— {@code GET /admin/audits/history} 的返回元素（P9 新增，接口契约 §8.8.3）。
 *
 * <p>对应表 {@code product_audit}，**一行 = 一次审核动作**：AI 行与人工行都在里面。
 * 管理员用它在"事后"回答三个问题：
 * <ol>
 *   <li>这件商品历史上被审过几次、每次是什么结论（{@code auditResult}）；</li>
 *   <li>哪些是 AI 判的、哪些是人判的（{@code auditSource}）；</li>
 *   <li>人工终裁结论是什么、谁复核的、意见写了什么
 *       （{@code finalResult} / {@code manualReviewed} / {@code reviewerId} / {@code reviewerNickname}
 *       / {@code auditComment}）。</li>
 * </ol>
 *
 * <p>{@link #productTitle} 是**审核当时的名称快照**（{@code product_audit} 自带这一列）——
 * 商品改名或被删除后，历史记录仍然读得懂，这也是本查询不必联查 {@code product} 的原因。
 */
@Data
public class AdminAuditHistoryVO {

    private Long id;

    private Long productId;

    /** 审核当时的商品名称快照 */
    private String productTitle;

    private AuditResult auditResult;

    private String auditResultLabel;

    private AuditSource auditSource;

    private String auditSourceLabel;

    /** 终裁结论：人工复核后回填（AI 行恒为 null） */
    private AuditResult finalResult;

    private String finalResultLabel;

    /** 是否经过人工复核：0 / 1 */
    private Integer manualReviewed;

    private Long reviewerId;

    /** 复核管理员昵称（联查 {@code user}；AI 行或无复核时为 null） */
    private String reviewerNickname;

    private String auditComment;

    private LocalDateTime auditTime;

    public static AdminAuditHistoryVO from(ProductAudit entity) {
        AdminAuditHistoryVO vo = new AdminAuditHistoryVO();
        vo.setId(entity.getId());
        vo.setProductId(entity.getProductId());
        vo.setProductTitle(entity.getProductTitle());
        vo.setAuditResult(entity.getAuditResult());
        vo.setAuditResultLabel(label(entity.getAuditResult()));
        vo.setAuditSource(entity.getAuditSource());
        vo.setAuditSourceLabel(entity.getAuditSource() == null ? null : entity.getAuditSource().getLabel());
        vo.setFinalResult(entity.getFinalResult());
        vo.setFinalResultLabel(label(entity.getFinalResult()));
        vo.setManualReviewed(entity.getManualReviewed());
        vo.setReviewerId(entity.getReviewerId());
        vo.setAuditComment(entity.getAuditComment());
        vo.setAuditTime(entity.getAuditTime());
        return vo;
    }

    private static String label(AuditResult result) {
        return result == null ? null : result.getLabel();
    }
}
