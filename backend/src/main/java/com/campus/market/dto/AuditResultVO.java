package com.campus.market.dto;

import com.campus.market.enums.AuditResult;
import com.campus.market.enums.RiskLevel;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * <b>结构化审核结果</b> —— 审核器的输出契约（{@code docs/接口契约.md} §5.1，P1 定稿 · P7 首次实装）。
 *
 * <p>字段与 §5.1 严格一一对应，P8 换成真实 AI 实现时**本类不变**：
 * <ul>
 *   <li>{@link #result} —— PASS / REJECT / MANUAL_REVIEW</li>
 *   <li>{@link #riskScore} —— 0~100 风险分</li>
 *   <li>{@link #riskLevel} —— LOW / MEDIUM / HIGH，由 {@code RiskLevel#fromScore} 推导</li>
 *   <li>{@link #riskTypes} —— 风险类型标签（落库时为逗号分隔字符串）</li>
 *   <li>{@link #reasons} —— 可解释的审核原因（落库时为 JSON 数组字符串）</li>
 *   <li>{@link #suggestion} —— 处置建议</li>
 *   <li>{@link #agentVersion} —— 审核器版本号（规则引擎为 {@code rule-engine-v1}）</li>
 * </ul>
 *
 * <p><b>为什么绝不能只返回 true/false</b>（总指令第十二条）：
 * 管理员在 P9 要回答"为什么这么判"，用户要看到"我哪里不合规"。
 * 一个布尔值既不能解释、也不能复核、更不能统计风险分布。
 *
 * <p><b>本类只是数据</b>：判定阈值（§8.7.4）由 {@code RuleEngineAuditService} 持有并在这里落成
 * {@code result} / {@code riskLevel} 两个字段；"结论怎么落到商品状态"则由
 * {@code ProductAuditService} 负责。这样 P8 换 AI 时，状态流转逻辑一行都不用改。
 *
 * <p><b>注意不要在本类里做"加分同时刷新等级"这类隐式副作用</b>：{@code riskLevel} 依赖
 * {@code blocked}，而 {@code blocked} 要在全部规则跑完后才定 —— 中途刷新会用错的值。
 * 因此统一由 {@link #settle()} 在最后一次性推算，这也是本类唯一写 {@code riskLevel} 的地方。
 */
@Data
public class AuditResultVO {

    /** 审核结论（PASS / REJECT / MANUAL_REVIEW）。异常降级时为 null，由编排服务改判为 MANUAL_REVIEW */
    private AuditResult result;

    /** 风险分（原始累加分，已封顶 100） */
    private int riskScore;

    /** 风险等级，只能由 {@link #settle()} 推算 */
    private RiskLevel riskLevel;

    /** 命中的风险类型标签，如 PROHIBITED_CONTENT / ABNORMAL_PRICE；恒为数组（未命中时为 []） */
    private List<String> riskTypes = new ArrayList<>();

    /** 可解释的审核原因（中文，面向用户与管理员）；恒为数组 */
    private List<String> reasons = new ArrayList<>();

    /** 处置建议（中文） */
    private String suggestion;

    /** 审核器版本号 */
    private String agentVersion;

    /**
     * 模型原始输出（P8 内部传递字段，<b>非 §5.1 契约字段</b>）。
     *
     * <p>AI 版审核器把模型返回的原始文本带回来，由编排层原样落 {@code agent_audit_log.raw_output}
     * （P9 人工复核与追溯的依据）。规则引擎无原始输出，恒为 null。
     * 本类目前不出现在任何 HTTP 响应里（仅服务层内部流转），仍加 {@code @JsonIgnore} 防将来被顺手序列化泄漏。
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String rawOutput;

    /**
     * 是否命中<b>阻断类</b>规则（明确违规，应当直接 REJECT）。
     *
     * <p>它不参与"打分"，只影响两件事：① 分数下限抬到 80（保证等级为 HIGH，符合 §4.4 语义）；
     * ② 最终结论不受累加分影响，直接 REJECT。
     */
    private boolean blocked;

    /** 记一条命中：标签 + 分值 + 中文原因 */
    public void hit(String riskType, int score, String reason) {
        riskTypes.add(riskType);
        riskScore += score;
        reasons.add(reason);
    }

    /**
     * 收口：把"累加分 / 阻断位"换算成最终的 {@link #riskScore}、{@link #riskLevel}、{@link #result}。
     *
     * <p>判定规则（§8.7.4）：命中阻断类 → REJECT 且分数下限 80；否则累加分 ≥30 → MANUAL_REVIEW；否则 PASS。
     *
     * <p><b>"≥30 转人工"的门槛直接复用 {@link RiskLevel#fromScore}</b>，不另设常量：
     * 中风险门槛与"转人工"门槛在业务上就是同一条线（§4.4 定义 LOW &lt; 30 / MEDIUM 30~69 / HIGH ≥70），
     * 抄成两个数字迟早会漂开。
     */
    public void settle() {
        int score = blocked ? Math.max(riskScore, 80) : riskScore;
        this.riskScore = Math.min(Math.max(score, 0), 100);
        this.riskLevel = RiskLevel.fromScore(this.riskScore);
        if (blocked) {
            this.result = AuditResult.REJECT;
        } else if (this.riskLevel != RiskLevel.LOW) {
            this.result = AuditResult.MANUAL_REVIEW;
        } else {
            this.result = AuditResult.PASS;
        }
    }

    /** 风险类型标签的落库形态：逗号分隔字符串（§5.1） */
    public String riskTypesAsText() {
        return String.join(",", riskTypes);
    }

    /** 首条原因，用于拼拒绝原因摘要 */
    public String firstReason() {
        return reasons.isEmpty() ? null : reasons.get(0);
    }
}
