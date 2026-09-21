package com.campus.market.dto;

import com.campus.market.entity.ProductAudit;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 审核记录视图对象 —— {@code GET /products/{id}/audits} 的返回元素（P7 新增，接口契约 §8.7.7）。
 *
 * <p>对应表 {@code product_audit}。**枚举成对返回**（`auditResult` + `auditResultLabel`、
 * `auditSource` + `auditSourceLabel`），前端不得自行翻译枚举（总指令第二十七条）。
 *
 * <p>两个字段需要说明：
 * <ul>
 *   <li>{@link #agentVersion} —— <b>不落 `product_audit`</b>（该表没有这一列），
 *       查询时按"当前审核器版本"回填。理由：审核器版本是"这套判定逻辑的版本"，
 *       随实现变（P8 换 AI 后会变），而 `product_audit` 存的是"结论与人工意见"。
 *       需要"当时到底是谁判的"时查 `agent_audit_log`（§6.12，P8 写）。</li>
 *   <li>{@link #auditComment} —— 规则引擎写入的中文摘要（命中标签 + 首条原因），
 *       供 P9 后台直接展示，不必再去翻日志表。</li>
 * </ul>
 */
@Data
public class AuditRecordVO {

    private Long id;

    private Long productId;

    /** 当时的商品名称快照 */
    private String productTitle;

    /** 审核结论原值：PASS / REJECT / MANUAL_REVIEW */
    private AuditResult auditResult;

    /** 审核结论中文文案 */
    private String auditResultLabel;

    /** 结论来源原值：AI / MANUAL */
    private AuditSource auditSource;

    /** 结论来源中文文案 */
    private String auditSourceLabel;

    /** 审核意见 / 原因摘要（可空） */
    private String auditComment;

    /** 审核器版本号（按当前实现回填，不落库） */
    private String agentVersion;

    private LocalDateTime auditTime;

    public static AuditRecordVO from(ProductAudit entity, String agentVersion) {
        AuditRecordVO vo = new AuditRecordVO();
        vo.setId(entity.getId());
        vo.setProductId(entity.getProductId());
        vo.setProductTitle(entity.getProductTitle());
        vo.setAuditResult(entity.getAuditResult());
        vo.setAuditResultLabel(entity.getAuditResult() == null ? null : entity.getAuditResult().getLabel());
        vo.setAuditSource(entity.getAuditSource());
        vo.setAuditSourceLabel(entity.getAuditSource() == null ? null : entity.getAuditSource().getLabel());
        vo.setAuditComment(entity.getAuditComment());
        vo.setAgentVersion(agentVersion);
        vo.setAuditTime(entity.getAuditTime());
        return vo;
    }
}
