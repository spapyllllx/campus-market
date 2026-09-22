package com.campus.market;

import com.campus.market.dto.AuditResultVO;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.RiskLevel;
import com.campus.market.service.impl.AiAuditService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8 AI 审核器输出解析 —— 纯单元测试（不起 Spring 上下文，毫秒级）。
 *
 * <p>保护的核心语义（契约 §5.4 / 总指令第十二条）：
 * <ul>
 *   <li>模型输出必须解析成 §5.1 结构化结果；<b>解析失败一律抛异常</b>（编排层降级转人工），
 *       绝不"猜一个结论"；</li>
 *   <li>{@code riskLevel} 不信模型，一律由后端 {@code RiskLevel#fromScore} 重算；</li>
 *   <li>REJECT 分数下限抬到 80（与规则引擎 blocked 语义对齐，等级必为 HIGH）。</li>
 * </ul>
 */
class AiAuditOutputParserTest {

    private static final String VERSION = "ai-stub-model-v1";

    @Test
    @DisplayName("合法 JSON：全字段解析，riskLevel 由后端重算")
    void parseValidJson() {
        String raw = """
                {"result":"MANUAL_REVIEW","riskScore":45,"riskLevel":"HIGH",
                 "riskTypes":["ABNORMAL_PRICE"],"reasons":["价格明显高于校园闲置常见区间"],
                 "suggestion":"请人工确认价格真实性"}""";
        AuditResultVO vo = AiAuditService.parseModelOutput(raw, VERSION);

        assertEquals(AuditResult.MANUAL_REVIEW, vo.getResult());
        assertEquals(45, vo.getRiskScore());
        // 模型给的 riskLevel=HIGH 是错的（45 分应是 MEDIUM）：后端必须重算，不信模型
        assertEquals(RiskLevel.MEDIUM, vo.getRiskLevel());
        assertEquals(List.of("ABNORMAL_PRICE"), vo.getRiskTypes());
        assertEquals(List.of("价格明显高于校园闲置常见区间"), vo.getReasons());
        assertEquals("请人工确认价格真实性", vo.getSuggestion());
        assertEquals(VERSION, vo.getAgentVersion());
        // raw_output 原样带回（§8.7.10：不要只存解析后的结果）
        assertEquals(raw, vo.getRawOutput());
    }

    @Test
    @DisplayName("markdown 围栏 + 前后缀文本：能剥出 JSON 对象")
    void parseFencedJsonWithNoise() {
        String raw = "审核结果如下：\n```json\n{\"result\":\"PASS\",\"riskScore\":5,"
                + "\"riskLevel\":\"LOW\",\"riskTypes\":[],\"reasons\":[\"内容干净\"],\"suggestion\":\"通过\"}\n```\n以上。";
        AuditResultVO vo = AiAuditService.parseModelOutput(raw, VERSION);
        assertEquals(AuditResult.PASS, vo.getResult());
        assertEquals(5, vo.getRiskScore());
        assertEquals(RiskLevel.LOW, vo.getRiskLevel());
        assertEquals(raw, vo.getRawOutput());
    }

    @Test
    @DisplayName("REJECT 分数下限 80：模型给 10 分也必须抬到 80（等级 HIGH）")
    void rejectFloorRaisesScoreToEighty() {
        String raw = """
                {"result":"REJECT","riskScore":10,"riskLevel":"LOW",
                 "riskTypes":["PROHIBITED_CONTENT"],"reasons":["命中违禁词：代写论文"],"suggestion":"拒绝"}""";
        AuditResultVO vo = AiAuditService.parseModelOutput(raw, VERSION);
        assertEquals(AuditResult.REJECT, vo.getResult());
        assertEquals(80, vo.getRiskScore(), "REJECT 必须把分数下限抬到 80（§5.4）");
        assertEquals(RiskLevel.HIGH, vo.getRiskLevel());
    }

    @Test
    @DisplayName("riskScore 越界：截断到 0~100")
    void scoreClampedToRange() {
        AuditResultVO high = AiAuditService.parseModelOutput(
                "{\"result\":\"PASS\",\"riskScore\":250,\"riskTypes\":[],\"reasons\":[\"ok\"]}", VERSION);
        assertEquals(100, high.getRiskScore());
        AuditResultVO low = AiAuditService.parseModelOutput(
                "{\"result\":\"PASS\",\"riskScore\":-9,\"riskTypes\":[],\"reasons\":[\"ok\"]}", VERSION);
        assertEquals(0, low.getRiskScore());
    }

    @Test
    @DisplayName("非法 JSON / 空输出 / 无 JSON 对象：一律抛异常（降级，不猜结论）")
    void illegalOutputsMustThrow() {
        assertThrows(IllegalStateException.class,
                () -> AiAuditService.parseModelOutput("这不是 JSON", VERSION));
        assertThrows(IllegalStateException.class,
                () -> AiAuditService.parseModelOutput("  ", VERSION));
        assertThrows(IllegalStateException.class,
                () -> AiAuditService.parseModelOutput("模型说：我觉得可以。", VERSION));
        assertThrows(IllegalStateException.class,
                () -> AiAuditService.parseModelOutput("{\"result\":\"PASS\" 半截", VERSION));
    }

    @Test
    @DisplayName("result 非法 / 缺 riskScore / 缺 reasons / 缺 riskTypes：一律抛异常")
    void missingOrIllegalFieldsMustThrow() {
        assertThrows(IllegalStateException.class, () -> AiAuditService.parseModelOutput(
                "{\"result\":\"OK\",\"riskScore\":1,\"riskTypes\":[],\"reasons\":[\"x\"]}", VERSION),
                "result 必须是三个合法值之一");
        assertThrows(IllegalStateException.class, () -> AiAuditService.parseModelOutput(
                "{\"result\":\"PASS\",\"riskScore\":\"低\",\"riskTypes\":[],\"reasons\":[\"x\"]}", VERSION),
                "riskScore 必须是数字");
        assertThrows(IllegalStateException.class, () -> AiAuditService.parseModelOutput(
                "{\"result\":\"PASS\",\"riskScore\":1,\"riskTypes\":[]}", VERSION),
                "缺 reasons 必须抛（可解释性是硬要求）");
        assertThrows(IllegalStateException.class, () -> AiAuditService.parseModelOutput(
                "{\"result\":\"PASS\",\"riskScore\":1,\"reasons\":[\"x\"]}", VERSION),
                "缺 riskTypes 必须抛（§5.1 字段一个不能少）");
    }

    @Test
    @DisplayName("规则引擎路径不受影响：AuditResultVO 默认 rawOutput 为 null")
    void defaultRawOutputIsNull() {
        AuditResultVO vo = new AuditResultVO();
        assertNull(vo.getRawOutput());
        assertTrue(vo.getRiskTypes().isEmpty());
    }
}
