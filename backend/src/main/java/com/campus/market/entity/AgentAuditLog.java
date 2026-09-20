package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.RiskLevel;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * Agent 审核日志实体 —— 表 agent_audit_log。
 *
 * <p>Agent 每次调用都落一条，保存完整结构化输出，用于「可解释、可追踪、可复核」
 * （总指令第十二条）。Agent 服务异常时同样落一条：success=0、result=ERROR、
 * errorMessage 记录失败原因，后端据此把商品转入 MANUAL_REVIEW，
 * 绝不因 AI 挂掉就默认放行（总指令第十三条）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("agent_audit_log")
public class AgentAuditLog extends BaseEntity {

    private Long productId;

    private Long userId;

    private String productTitle;

    /** Agent 版本号，规则引擎为 rule-engine-v1 */
    private String agentVersion;

    /** PASS / REJECT / MANUAL_REVIEW / ERROR */
    private String result;

    /** 风险分 0~100 */
    private Integer riskScore;

    private RiskLevel riskLevel;

    /** 风险类型标签，逗号分隔 */
    private String riskTypes;

    /** 审核原因，JSON 数组字符串 */
    private String reasons;

    private String suggestion;

    /** Agent 原始输出，完整 JSON */
    private String rawOutput;

    /** 1-成功 0-失败 */
    private Integer success;

    private String errorMessage;

    /** 调用耗时，毫秒 */
    private Integer durationMs;

    private LocalDateTime auditTime;
}
