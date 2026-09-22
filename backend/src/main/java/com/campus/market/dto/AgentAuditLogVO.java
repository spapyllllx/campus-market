package com.campus.market.dto;

import com.campus.market.entity.AgentAuditLog;
import com.campus.market.enums.RiskLevel;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Agent 审核日志元素 —— {@code GET /admin/audits/{productId}/logs} 的返回元素
 * （P9 新增，接口契约 §8.8.4）。对应表 {@code agent_audit_log}（§6.12）。
 *
 * <p><b>为什么复核页必须能看这张表</b>：{@code product_audit} 只存「结论与人工意见」，
 * 而"AI 当时到底看到了什么、输出了什么"只有本表有 —— 尤其是
 * <ul>
 *   <li>{@link #rawOutput}：模型原始返回文本，**原样落库、原样返回**（P8 决策，§5.4）。
 *       规则引擎没有原始输出，为 {@code null}。这是"AI 为什么这么判"的唯一原始依据；</li>
 *   <li>{@link #success} / {@link #errorMessage}：调用失败（AI 超时 / 限流 / 返回不可解析）时
 *       {@code success=0}、{@code result=ERROR} 并写出根因 —— 让管理员一眼分清
 *       "规则拿不准"和"审核器坏了"（§5.3）；</li>
 *   <li>{@link #riskScore} / {@link #riskLevel} / {@link #riskTypes} / {@link #reasons} / {@link #suggestion}：
 *       结构化风险明细，复核判断的直接输入。</li>
 * </ul>
 *
 * <p><b>只读</b>：本 VO 只用于查询。P9 不提供任何写 {@code agent_audit_log} 的接口 ——
 * 该表的唯一写入方是审核编排层（§8.7.10），AUTH-04 的边界不变。
 */
@Data
public class AgentAuditLogVO {

    private Long id;

    private Long productId;

    private String productTitle;

    /** 审核器版本号（{@code rule-engine-v1} 或 AI 版） */
    private String agentVersion;

    /** PASS / REJECT / MANUAL_REVIEW / ERROR */
    private String result;

    private Integer riskScore;

    private RiskLevel riskLevel;

    private String riskLevelLabel;

    /** 风险类型标签（库里逗号分隔串 → 数组返回） */
    private List<String> riskTypes = new ArrayList<>();

    /** 审核原因（库里 JSON 数组串 → 数组返回） */
    private List<String> reasons = new ArrayList<>();

    private String suggestion;

    /**
     * 模型原始返回文本（**原样**，不截断）。
     * 规则引擎无原始输出 → {@code null}；AI 失败时为 {@code null} 或失败响应原文。
     */
    private String rawOutput;

    /** 1-成功 0-失败 */
    private Integer success;

    private String errorMessage;

    private Integer durationMs;

    private LocalDateTime auditTime;

    private LocalDateTime createTime;

    /** 实体 → VO（{@code riskTypes} / {@code reasons} 的文本→数组解析由服务层完成后 set 进来） */
    public static AgentAuditLogVO from(AgentAuditLog entity) {
        AgentAuditLogVO vo = new AgentAuditLogVO();
        vo.setId(entity.getId());
        vo.setProductId(entity.getProductId());
        vo.setProductTitle(entity.getProductTitle());
        vo.setAgentVersion(entity.getAgentVersion());
        vo.setResult(entity.getResult());
        vo.setRiskScore(entity.getRiskScore());
        vo.setRiskLevel(entity.getRiskLevel());
        vo.setRiskLevelLabel(entity.getRiskLevel() == null ? null : entity.getRiskLevel().getLabel());
        vo.setSuggestion(entity.getSuggestion());
        vo.setRawOutput(entity.getRawOutput());
        vo.setSuccess(entity.getSuccess());
        vo.setErrorMessage(entity.getErrorMessage());
        vo.setDurationMs(entity.getDurationMs());
        vo.setAuditTime(entity.getAuditTime());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }
}
