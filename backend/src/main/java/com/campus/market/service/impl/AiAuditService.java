package com.campus.market.service.impl;

import com.campus.market.config.AuditProperties;
import com.campus.market.dto.AuditInput;
import com.campus.market.dto.AuditResultVO;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.RiskLevel;
import com.campus.market.service.AgentAuditService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * <b>AI 审核器</b> —— {@link AgentAuditService} 的 P8 实现（{@code campus.audit.provider=ai} 时生效）。
 *
 * <p><b>设计红线（P8 开工指令 §三 / 契约 §5.4，一条都不能破）</b>：
 * <ul>
 *   <li>接口签名与 {@link AuditResultVO} 的 §5.1 字段不变 —— 这是 P7 特意留的缝；
 *       编排层（状态机 / 事务 / 降级 / {@code product_audit} 落库）零改动；</li>
 *   <li>模型输出必须解析成 §5.1 结构化结果，<b>解析失败（非合法 JSON / 缺字段 / result 非法）
 *       一律抛异常按"调用失败"降级，禁止"猜一个结论"</b>（总指令第十二条）；</li>
 *   <li>{@code riskLevel} 不由模型给定，一律由后端 {@link RiskLevel#fromScore} 重算
 *       （§4.4，阈值只由后端持有）；结论为 REJECT 时分数下限抬到 80（与规则引擎
 *       {@code blocked} 语义对齐，保证等级为 HIGH、可解释）；</li>
 *   <li>{@code rawOutput} 原样带回给编排层落 {@code agent_audit_log.raw_output}（内部传递字段，
 *       非 §5.1 契约字段）；</li>
 *   <li>不自动重试（重试翻倍成本且同步链路等不起）；总超时由配置控制，超时抛异常由编排层降级转人工。</li>
 * </ul>
 *
 * <p><b>权限边界（AUTH-04）不变</b>：本类没有账号、没有 HTTP 入口（它只是出网调用方）、
 * 不需要 token；能看到的仍只有 {@link AuditInput} 快照的字段。
 *
 * <p><b>确定性基线</b>：prompt 的审核口径与 {@link RuleEngineAuditService} 的词表/分值互为对照
 * （§5.2 六类必检项全覆盖）；自动化测试不打本类，统一走 mock provider（§六 第 7 条）。
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "campus.audit.provider", havingValue = "ai")
public class AiAuditService implements AgentAuditService {

    private static final Set<String> LEGAL_RESULTS = Set.of("PASS", "REJECT", "MANUAL_REVIEW");

    private final AuditProperties properties;
    private final RestClient restClient;

    public AiAuditService(AuditProperties properties) {
        this.properties = properties;
        AuditProperties.Ai ai = properties.getAi();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // 连接超时固定 5s；读超时 = 配置的总超时（同步审核在请求线程里等 AI，必须设总超时）
        factory.setConnectTimeout((int) Duration.ofSeconds(5).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(ai.getTimeoutSeconds()).toMillis());
        this.restClient = RestClient.builder()
                .baseUrl(ai.getBaseUrl())
                .defaultHeader("Authorization", "Bearer " + ai.getApiKey())
                .requestFactory(factory)
                .build();
    }

    @Override
    public String agentVersion() {
        return properties.resolveAiAgentVersion();
    }

    @Override
    public AuditResultVO audit(AuditInput input) {
        String content = callModel(input);
        AuditResultVO result = parseModelOutput(content, agentVersion());
        log.debug("[audit][{}] 商品「{}」→ result={} riskScore={} riskLevel={} types={}",
                result.getAgentVersion(), input.getTitle(), result.getResult(),
                result.getRiskScore(), result.getRiskLevel(), result.riskTypesAsText());
        return result;
    }

    // ------------------------------------------------------------------ 模型调用

    /** 调用 OpenAI 兼容的 chat/completions 接口，返回模型 message.content 原文。任何失败都向上抛 */
    private String callModel(AuditInput input) {
        AuditProperties.Ai ai = properties.getAi();

        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", ai.getModel());
        body.put("temperature", 0.1);
        body.put("max_tokens", ai.getMaxTokens());
        ArrayNode messages = body.putArray("messages");
        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", SYSTEM_PROMPT);
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        user.put("content", buildUserMessage(input));

        JsonNode response = restClient.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);
        if (response == null || response.path("choices").isEmpty()) {
            throw new IllegalStateException("AI 返回缺少 choices 字段");
        }
        String content = response.path("choices").path(0).path("message").path("content").asText(null);
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("AI 返回的 message.content 为空");
        }
        return content;
    }

    /** 用户消息：只送 AuditInput 快照里有的字段（§5.2 必检项的载荷） */
    private String buildUserMessage(AuditInput input) {
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("title", orEmpty(input.getTitle()));
        payload.put("description", orEmpty(input.getDescription()));
        payload.put("categoryName", orEmpty(input.getCategoryName()));
        payload.put("price", input.getPrice() == null ? null : input.getPrice().toPlainString());
        payload.put("originalPrice", input.getOriginalPrice() == null ? null : input.getOriginalPrice().toPlainString());
        payload.put("hasImage", input.isHasImage());
        return "请审核以下校园闲置商品：\n" + payload.toString();
    }

    private String orEmpty(String text) {
        return text == null ? "" : text;
    }

    // ------------------------------------------------------------------ 输出解析（供单元测试直接调用）

    /**
     * 把模型输出解析为 §5.1 结构化结果。
     *
     * <p>宽容格式（剥 markdown 围栏 / 取首个大括号对象），严格字段：
     * {@code result} 必须是三个合法值之一、{@code riskScore} 必须是数字、
     * {@code reasons} / {@code riskTypes} 必须是数组 —— 任何不满足都抛
     * {@link IllegalStateException}（编排层降级转人工，绝不"猜一个结论"）。
     */
    public static AuditResultVO parseModelOutput(String rawContent, String agentVersion) {
        String json = extractJsonObject(rawContent);
        JsonNode node;
        try {
            node = MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("AI 输出不是合法 JSON：" + e.getMessage());
        }

        String resultText = node.path("result").asText(null);
        if (resultText == null || !LEGAL_RESULTS.contains(resultText)) {
            throw new IllegalStateException("AI 输出 result 非法（须为 PASS/REJECT/MANUAL_REVIEW）：" + resultText);
        }
        if (!node.has("riskScore") || !node.get("riskScore").isNumber()) {
            throw new IllegalStateException("AI 输出缺少数字型 riskScore");
        }
        List<String> reasons = readStringArray(node, "reasons");
        List<String> riskTypes = readStringArray(node, "riskTypes");

        AuditResultVO vo = new AuditResultVO();
        vo.setAgentVersion(agentVersion);
        vo.setResult(AuditResult.valueOf(resultText));
        int score = node.get("riskScore").asInt();
        score = Math.min(Math.max(score, 0), 100);
        // REJECT 分数下限 80：与规则引擎 blocked 语义对齐（等级必为 HIGH，§5.4）
        if (vo.getResult() == AuditResult.REJECT) {
            score = Math.max(score, 80);
        }
        vo.setRiskScore(score);
        // riskLevel 不信模型：一律由后端阈值重算（§4.4）
        vo.setRiskLevel(RiskLevel.fromScore(score));
        vo.setRiskTypes(riskTypes);
        vo.setReasons(reasons);
        vo.setSuggestion(node.path("suggestion").asText(""));
        vo.setRawOutput(rawContent);
        return vo;
    }

    /** 剥 markdown 围栏后取首个 { 到最后一个 } 之间的 JSON 对象 */
    static String extractJsonObject(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("AI 输出为空");
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            text = firstNewline >= 0 ? text.substring(firstNewline + 1) : text;
            if (text.trim().endsWith("```")) {
                text = text.trim().substring(0, text.trim().length() - 3);
            }
            text = text.trim();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("AI 输出中找不到 JSON 对象");
        }
        return text.substring(start, end + 1);
    }

    private static List<String> readStringArray(JsonNode node, String field) {
        JsonNode array = node.get(field);
        if (array == null || !array.isArray()) {
            throw new IllegalStateException("AI 输出缺少数组型 " + field);
        }
        List<String> values = new ArrayList<>();
        array.forEach(item -> values.add(item.asText()));
        return values;
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ------------------------------------------------------------------ Prompt（§5.2 必检项全覆盖，与规则引擎词表互为对照）

    /**
     * 系统提示词。放代码常量（P8 参数 G 安全默认），不落库、不进前端。
     * 审核口径与 {@code RuleEngineAuditService} 的词表/分值对齐：明确违规才 REJECT；
     * 价格异常 ≠ 违规（只标记风险转人工，绝不直接拒绝）；拿不准 → MANUAL_REVIEW。
     */
    static final String SYSTEM_PROMPT = """
            你是"校园闲置物品交易平台"的商品审核助手。你的任务是审核用户发布的闲置商品信息是否合规，只输出一个 JSON 对象，不要输出任何解释、前后缀或代码块标记。

            【必检项】
            1. 违规内容：学业作弊（代写论文/代考/买卖答案等）、违禁物品（管制刀具/仿真枪/烟酒/处方药等）、违法服务（刷单/博彩/办假证等）→ 一律 REJECT。
            2. 欺诈风险：要求先付款/先转账、脱离平台私下交易、定金不退等 → 一律 REJECT。
            3. 平台外联系方式：描述中出现微信号/QQ号/手机号/二维码/"加我"等 → 标记风险类型 EXTERNAL_CONTACT。
            4. 价格异常：价格为 0 或负数、明显高于校园闲置常见区间（如 >20000 元）、原价低于售价（虚假折扣）→ 标记 ABNORMAL_PRICE 或 PRICE_MISMATCH。注意：价格异常不等于违规，不要 REJECT，标记风险转人工确认。
            5. 信息完整性：描述为空或过短（<10 字）、没有任何图片 → 标记 INCOMPLETE_INFO / NO_IMAGE。
            6. 内容相关性：与校园闲置交易无关的内容（招聘/兼职/租房/广告引流等）→ 标记 IRRELEVANT_CONTENT。
            7. 名称-描述匹配：描述与名称明显无关 → 标记 TITLE_DESC_MISMATCH。
            8. 虚假宣传话术：绝对正品/假一赔十/包过/百分百/内部渠道等 → 标记 SUSPICIOUS_WORDING。

            【判定规则】
            - 只有"明确违规"才 REJECT；拿不准的一律 MANUAL_REVIEW（转人工复核）；干净合规才 PASS。
            - riskScore 为 0~100 的风险分：干净 0~29；有可疑点 30~69；明确违规 ≥70。价格异常类单独出现建议 30~50。
            - riskLevel 按 riskScore 推导：<30 LOW；30~69 MEDIUM；≥70 HIGH。

            【输出 JSON 格式】（字段一个都不能少）
            {"result":"PASS或REJECT或MANUAL_REVIEW","riskScore":0,"riskLevel":"LOW或MEDIUM或HIGH","riskTypes":["风险类型标签，无风险则为空数组"],"reasons":["面向用户与管理员的中文审核原因"],"suggestion":"中文处置建议"}""";
}
