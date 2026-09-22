package com.campus.market.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 商品审核配置 —— 对应 application.yml 的 {@code campus.audit.*}（P8 新增）。
 *
 * <p>阈值、超时、provider、模型名等全部集中在这里（P8 开工指令 §三 第 7 条），
 * 前端不持有任何审核阈值，也无权自行判断通过与否（总指令第十二条）。
 *
 * <p><b>provider 选择机制</b>：{@code campus.audit.provider = rule-engine | ai}。
 * 两个实现类各自用 {@code @ConditionalOnProperty} 声明自己的生效条件
 * （{@code RuleEngineAuditService} 默认生效；{@code AiAuditService} 仅在 provider=ai 时生效），
 * <b>不靠删掉规则引擎来"切换"</b>——它是集成测试的确定性基线与可配置的备选实现。
 *
 * <p><b>快速失败（项目既有惯例）</b>：{@code api-key} 在 yml 里用空串兜底占位
 * （否则 provider=rule-engine 的正常启动也会因占位符解析失败而死），
 * 但 {@code provider=ai} 且 key / base-url / model 任一缺失时，
 * {@link #validate()} 在<b>启动期</b>直接抛异常拒绝启动 ——
 * <b>绝不允许"缺失就静默回落规则引擎"</b>（那等于无人知晓地绕过了 AI，
 * P8 开工指令 §三 第 5 条明令禁止）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "campus.audit")
public class AuditProperties {

    /** 审核器实现：rule-engine（默认）| ai */
    private String provider = "rule-engine";

    /** AI 版配置（仅 provider=ai 时生效） */
    private Ai ai = new Ai();

    @Data
    public static class Ai {

        /** OpenAI 兼容接口根地址（含 /v1，如 https://api.example.com/v1） */
        private String baseUrl = "";

        /** API key。真实值放 docker/.env（不入库），缺失时启动快速失败 */
        private String apiKey = "";

        /** 模型名 */
        private String model = "";

        /**
         * 同步审核的总超时（秒）。同步审核在 HTTP 请求线程里等 AI（P8 开工指令 §五 参数 D：
         * 安全默认 10 秒），超时即按失败降级转人工，不让发布接口挂着。
         */
        private int timeoutSeconds = 10;

        /**
         * 每次调用的最大输出 token。按结构化 JSON 输出估算给足
         * （P6 教训：输出预算被"思考"吃光会导致 100% 降级，安全默认 ≥ 800）。
         */
        private int maxTokens = 1024;

        /**
         * 版本号覆盖。留空 = 自动取 {@code ai-{model}-v1}（§5.4），
         * 这样 {@code agent_audit_log.agent_version} 与审核记录回填天然带上模型标识。
         */
        private String agentVersion = "";
    }

    /** 启动期校验：配置非法直接拒绝启动（快速失败），把问题暴露在部署时而不是第一次发布商品时 */
    @PostConstruct
    void validate() {
        if (!"rule-engine".equals(provider) && !"ai".equals(provider)) {
            throw new IllegalStateException(
                    "campus.audit.provider 只能为 rule-engine 或 ai，当前值：" + provider);
        }
        if ("ai".equals(provider)) {
            if (isBlank(ai.getBaseUrl())) {
                throw new IllegalStateException("campus.audit.provider=ai 时必须配置 campus.audit.ai.base-url（真实值放 docker/.env 的 CAMPUS_AI_BASE_URL）");
            }
            if (isBlank(ai.getApiKey())) {
                throw new IllegalStateException("campus.audit.provider=ai 时必须提供 campus.audit.ai.api-key（真实值放 docker/.env 的 CAMPUS_AI_API_KEY），禁止静默回落规则引擎");
            }
            if (isBlank(ai.getModel())) {
                throw new IllegalStateException("campus.audit.provider=ai 时必须配置 campus.audit.ai.model（真实值放 docker/.env 的 CAMPUS_AI_MODEL）");
            }
            if (ai.getTimeoutSeconds() <= 0) {
                throw new IllegalStateException("campus.audit.ai.timeout-seconds 必须为正整数");
            }
            if (ai.getMaxTokens() <= 0) {
                throw new IllegalStateException("campus.audit.ai.max-tokens 必须为正整数");
            }
        }
    }

    /** 当前生效的审核器版本号（AI 版：配置覆盖优先，否则 ai-{model}-v1） */
    public String resolveAiAgentVersion() {
        return isBlank(ai.getAgentVersion()) ? "ai-" + ai.getModel() + "-v1" : ai.getAgentVersion();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
