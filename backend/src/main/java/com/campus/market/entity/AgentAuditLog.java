package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.RiskLevel;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Agent 审核日志实体 —— 表 agent_audit_log。
 *
 * <p>Agent 每次调用都落一条，保存完整结构化输出，用于「可解释、可追踪、可复核」
 * （总指令第十二条）。Agent 服务异常时同样落一条：success=0、result=ERROR、
 * errorMessage 记录失败原因，后端据此把商品转入 MANUAL_REVIEW，
 * 绝不因 AI 挂掉就默认放行（总指令第十三条）。
 *
 * <p>P8 起本表由审核编排层写入，记录范围为<b>每一次审核</b>（含默认的 rule-engine 规则引擎，
 * raw_output 为 null）与 AI 调用失败（success=0、result=ERROR）。
 *
 * <p><b>为什么本实体不继承 {@link BaseEntity}（P8 排掉的 P1 隐患，与 P4 的 ProductImage /
 * P6 的 Favorite 同源，P8 开工指令 §三 第 3 条点名的必修雷）：</b>
 * agent_audit_log 是「流水日志表」，按 P1 定稿的建表规范<b>只有 create_time、没有 update_time</b>
 * （见 {@code database/schema.sql}）。而 BaseEntity 声明了 {@code updateTime}
 * 且标注 {@code FieldFill.INSERT_UPDATE}，插入时 MyBatis-Plus 会把它拼进 INSERT →
 * {@code java.sql.SQLSyntaxErrorException: Unknown column 'update_time' in 'field list'}。
 *
 * <p>修法照 P4 / P6 的先例：让实体<b>按表结构精确映射</b>（自带主键与 createTime），
 * 而不是给表加一列 —— 零 DDL。<b>凡"只有 create_time"的流水表（favorite / product_image /
 * message…），实体都不要继承 BaseEntity。</b>
 */
@Data
@TableName("agent_audit_log")
public class AgentAuditLog implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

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

    /** Agent 原始输出，完整 JSON（规则引擎无原始输出，为 null） */
    private String rawOutput;

    /** 1-成功 0-失败 */
    private Integer success;

    private String errorMessage;

    /** 调用耗时，毫秒 */
    private Integer durationMs;

    private LocalDateTime auditTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
