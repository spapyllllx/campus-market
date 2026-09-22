package com.campus.market.service;

import com.campus.market.dto.AuditResultVO;
import com.campus.market.entity.AgentAuditLog;
import com.campus.market.entity.Product;
import com.campus.market.enums.RiskLevel;
import com.campus.market.mapper.AgentAuditLogMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Agent 审核日志落库服务（P8 新增）—— 表 {@code agent_audit_log}（§6.12 / §8.7.10）。
 *
 * <p><b>为什么由编排层（而不是审核器自己）落库</b>（经项目负责人确认的 P8 决策）：
 * {@code agent_audit_log.product_id / user_id} 是 NOT NULL，而审核器入参 {@code AuditInput}
 * 按 AUTH-04 设计<b>不带任何 id</b>——审核器代码上触达不到用户 / 商品主键数据，
 * 所以只有持有商品上下文的编排层能落这张表。审核器（规则引擎 / AI）保持纯净：
 * "打分并给出结论"，不写任何表。
 *
 * <p><b>记录范围：每一次审核</b>（经项目负责人确认的 P8 决策）：
 * <ul>
 *   <li>成功（含默认的 rule-engine 规则引擎调用）：{@code success=1}、result/riskScore/riskLevel/
 *       riskTypes/reasons 来自结构化结果；规则引擎无原始输出，{@code raw_output=null}；</li>
 *   <li>失败（AI 超时 / 报错 / 输出不可解析）：{@code success=0}、{@code result=ERROR}、
 *       {@code error_message} 写根因（§5.3）。</li>
 * </ul>
 * 与 {@code product_audit} 的"一次审核一行"一一对应；区别是本表存<b>原始调用与风险细节</b>，
 * {@code product_audit} 存<b>结论与人工意见</b>。
 *
 * <p><b>本服务的失败绝不打断审核链路</b>：落库异常只记 ERROR 日志，不向外抛 ——
 * 日志是"可解释、可追踪"的增强，不能因为它把"商品已发布"一起回滚掉
 * （与"审核器异常不回滚发布"同一逻辑，总指令第十三条）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentAuditLogService {

    /** 与 schema 一致：risk_types VARCHAR(255)、suggestion / error_message VARCHAR(500)、product_title VARCHAR(100) */
    private static final int RISK_TYPES_MAX = 255;
    private static final int TEXT_MAX = 500;
    private static final int TITLE_MAX = 100;

    private final AgentAuditLogMapper agentAuditLogMapper;
    private final AgentAuditService agentAuditService;
    private final ObjectMapper objectMapper;

    /**
     * 落一行 Agent 调用日志。
     *
     * @param product    被审核的商品（提供 product_id / user_id / 名称快照）
     * @param outcome    审核器返回的结构化结果；<b>调用失败时传 null</b>（落 ERROR 行）
     * @param error      调用失败时的异常；成功时传 null
     * @param durationMs 编排层计得的审核器调用耗时（毫秒）
     */
    public void record(Product product, AuditResultVO outcome, Exception error, long durationMs) {
        try {
            AgentAuditLog entity = new AgentAuditLog();
            entity.setProductId(product.getId());
            entity.setUserId(product.getUserId());
            entity.setProductTitle(truncate(product.getTitle(), TITLE_MAX));
            entity.setAgentVersion(truncate(resolveVersion(outcome), 50));
            boolean failed = outcome == null || error != null;
            entity.setSuccess(failed ? 0 : 1);
            entity.setResult(failed ? "ERROR" : outcome.getResult().name());
            entity.setRiskScore(failed ? 0 : clamp(outcome.getRiskScore()));
            entity.setRiskLevel(failed ? RiskLevel.LOW : outcome.getRiskLevel());
            entity.setRiskTypes(truncate(failed ? "AUDITOR_ERROR" : outcome.riskTypesAsText(), RISK_TYPES_MAX));
            entity.setReasons(failed ? toJson(List.of()) : toJson(outcome.getReasons()));
            entity.setSuggestion(failed ? null : truncate(outcome.getSuggestion(), TEXT_MAX));
            entity.setRawOutput(outcome == null ? null : truncate(outcome.getRawOutput(), null));
            entity.setErrorMessage(error == null ? null : truncate(rootMessage(error), TEXT_MAX));
            entity.setDurationMs((int) Math.min(durationMs, Integer.MAX_VALUE));
            entity.setAuditTime(LocalDateTime.now());
            agentAuditLogMapper.insert(entity);
        } catch (Exception loggingFailure) {
            // 日志失败不打断审核链路：审核结论与商品状态已由编排层落库，这里丢的只是"风险细节"副本
            log.error("[agent-log] agent_audit_log 落库失败（商品 id={}），不影响审核链路",
                    product.getId(), loggingFailure);
        }
    }

    /** 成功时取结果里的版本号；失败时（outcome=null）取当前审核器版本 */
    private String resolveVersion(AuditResultVO outcome) {
        if (outcome != null && outcome.getAgentVersion() != null && !outcome.getAgentVersion().isBlank()) {
            return outcome.getAgentVersion();
        }
        return agentAuditService.agentVersion();
    }

    /** 原因列表落库为 JSON 数组字符串（§6.12），序列化失败退化为空数组 */
    private String toJson(List<String> reasons) {
        try {
            return objectMapper.writeValueAsString(reasons == null ? List.of() : reasons);
        } catch (Exception e) {
            return "[]";
        }
    }

    /** max 传 null 表示不截断（raw_output 为 TEXT，但插件里保险起见仍走统一入口） */
    private String truncate(String text, Integer max) {
        if (text == null) {
            return null;
        }
        return max == null || text.length() <= max ? text : text.substring(0, max);
    }

    private int clamp(int score) {
        return Math.min(Math.max(score, 0), 100);
    }

    private String rootMessage(Throwable e) {
        Throwable current = e;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }
}
