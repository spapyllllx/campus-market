package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 商品审核记录实体 —— 表 product_audit。
 *
 * <p>一次商品审核一条记录，是「审核流程」的主档案： AI 判一次、人工复核再补一条。
 * 与 agent_audit_log 的分工：本表存「结论与人工意见」，日志表存「Agent 原始输出与风险细节」。
 * 管理员后台（P9）主要查本表；追溯 Agent 为什么这么判时再查日志表。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product_audit")
public class ProductAudit extends BaseEntity {

    private Long productId;

    /** 发布用户ID，冗余，便于后台按人查 */
    private Long userId;

    /** 商品名称快照：商品被改名/删除后仍能看懂历史审核记录 */
    private String productTitle;

    /** 本次审核结论 */
    private AuditResult auditResult;

    /** 结论来源：AI / MANUAL */
    private AuditSource auditSource;

    /** 终态结论：人工复核后回填（AI 初判只是"建议"，人工才是终裁） */
    private AuditResult finalResult;

    /** 是否经过人工复核 */
    private Integer manualReviewed;

    /** 人工审核管理员ID */
    private Long reviewerId;

    /** 审核意见 / 拒绝原因 / 复核意见 */
    private String auditComment;

    private LocalDateTime auditTime;
}
