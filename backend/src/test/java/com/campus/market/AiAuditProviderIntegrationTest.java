package com.campus.market;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P8 AI 审核器 —— 集成测试（真实 HTTP 链路 + 本机 stub AI 端点）。
 *
 * <p><b>为什么用 JDK 内置 {@link HttpServer} 做 stub 而不是 mock 整个审核器</b>：
 * P8 要验证的是"AI 版实现真的被编排层调用、真的落了 {@code agent_audit_log}"，
 * mock 掉 {@code AgentAuditService}（如 {@code AuditDegradationTest}）会把 AiAuditService 本身也替掉，
 * 测不到它。stub 端点让<b>真实的 AiAuditService → RestClient → HTTP → 解析</b>整条链路都跑起来，
 * 同时<b>绝不打真实 AI</b>（P8 纪律 §六 第 7 条：自动化测试确定性，成本为零）。
 *
 * <p>覆盖场景：
 * <ol>
 *   <li><b>AI 正常返回 PASS</b> → 商品 ON_SALE；{@code agent_audit_log} 落一行
 *       success=1、raw_output=模型原文、agent_version=ai-stub-model-v1；</li>
 *   <li><b>AI 返回 REJECT + 低分</b> → REJECTED，且分数下限抬到 80、等级 HIGH（§5.4）；</li>
 *   <li><b>AI 返回非法 JSON</b> → 解析失败按调用失败降级：发布不回滚、商品 MANUAL_REVIEW、
 *       {@code agent_audit_log} 落 success=0 / result=ERROR 行（§5.3）；</li>
 *   <li><b>AI 超时</b>（stub 挂起超过配置的 1 秒）→ 同上降级，且 {@code duration_ms} ≥ 超时值。</li>
 * </ol>
 *
 * <p>前提：MySQL 容器在 3308 运行。测试数据统一 {@code p8i} 前缀，@AfterAll 物理清理
 * （product 物理删除会级联删掉 product_audit / agent_audit_log / product_image）。
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
                "campus.audit.provider=ai",
                "campus.audit.ai.api-key=stub-key-not-a-real-secret",
                "campus.audit.ai.model=stub-model",
                "campus.audit.ai.timeout-seconds=1"
        })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AiAuditProviderIntegrationTest {

    // ------------------------------------------------------------------ stub AI 端点

    /** stub 行为开关：测试之间用静态字段切换（同一 Spring 上下文内顺序执行） */
    private static volatile String stubMode = "VALID_PASS";

    private static HttpServer stubServer;
    private static final AtomicInteger STUB_HITS = new AtomicInteger();

    static {
        try {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.createContext("/v1/chat/completions", AiAuditProviderIntegrationTest::handleStub);
            stubServer.start();
        } catch (IOException e) {
            throw new IllegalStateException("stub AI 端点启动失败", e);
        }
    }

    private static void handleStub(HttpExchange exchange) throws IOException {
        STUB_HITS.incrementAndGet();
        String content = switch (stubMode) {
            case "VALID_REJECT" -> """
                    {"result":"REJECT","riskScore":10,"riskLevel":"LOW","riskTypes":["PROHIBITED_CONTENT"],\
                    "reasons":["AI 判定命中违禁内容"],"suggestion":"请修改后重新提交"}""";
            case "INVALID" -> "抱歉，我觉得这个商品应该还可以吧。";
            case "SLOW" -> {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                yield "{\"result\":\"PASS\",\"riskScore\":5,\"riskLevel\":\"LOW\",\"riskTypes\":[],"
                        + "\"reasons\":[\"内容干净\"],\"suggestion\":\"通过\"}";
            }
            default -> "{\"result\":\"PASS\",\"riskScore\":5,\"riskLevel\":\"LOW\",\"riskTypes\":[],"
                    + "\"reasons\":[\"AI 判定内容干净合规\"],\"suggestion\":\"审核通过\"}";
        };
        // OpenAI 兼容响应壳：content 为 JSON 字符串
        String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"");
        String body = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + escaped + "\"}}]}";
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) {
        registry.add("campus.audit.ai.base-url",
                () -> "http://127.0.0.1:" + stubServer.getAddress().getPort() + "/v1");
    }

    // ------------------------------------------------------------------ Spring 注入与夹具

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    private static final String PASSWORD = "Test@123456";
    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    /** 与配置 campus.audit.ai.model=stub-model 对应（§5.4：ai-{model}-v1） */
    private static final String AI_VERSION = "ai-stub-model-v1";

    private final String userA = "p8i" + SUFFIX;
    private final String userB = "p8i" + Long.toString(SEED + 7919, 36);

    private String tokenA;
    private String tokenB;
    private Long categoryId;

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册用户A");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册用户B");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        categoryId = pickUsableCategoryId();
        assertNotNull(categoryId);
    }

    // ------------------------------------------------------------------ ① AI PASS → ON_SALE + agent_audit_log 落库

    @Test
    @Order(2)
    void aiPassFlowLandsOnSaleAndWritesAgentLog() {
        stubMode = "VALID_PASS";
        String title = "P8 AI 干净商品-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, "P8 集成测试商品描述，九成新，无拆修"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        Long productId = ((Number) vo.get("id")).longValue();

        assertEquals("ON_SALE", vo.get("status"), "AI 返回 PASS 应直接在售");
        assertTrue(publicListContains(title), "AI 审核通过的商品必须进入公开市场");

        // agent_audit_log：一行 success=1，agent_version 是 AI 版本号，raw_output 原样落库
        List<Map<String, Object>> logs = jdbcTemplate.queryForList(
                "SELECT * FROM agent_audit_log WHERE product_id = ?", productId);
        assertEquals(1, logs.size(), "AI 版一次审核应落一行 agent_audit_log");
        Map<String, Object> logRow = logs.get(0);
        assertEquals(1, ((Number) logRow.get("success")).intValue());
        assertEquals("PASS", logRow.get("result"));
        assertEquals(AI_VERSION, logRow.get("agent_version"), "版本号应为 ai-{model}-v1");
        assertEquals(5, ((Number) logRow.get("risk_score")).intValue());
        assertEquals("LOW", logRow.get("risk_level"));
        assertTrue(String.valueOf(logRow.get("reasons")).contains("AI 判定内容干净合规"),
                "reasons 应为 JSON 数组字符串: " + logRow.get("reasons"));
        assertNotNull(logRow.get("raw_output"), "raw_output 必须原样落库（§8.7.10）");
        assertTrue(String.valueOf(logRow.get("raw_output")).contains("AI 判定内容干净合规"),
                "raw_output 应是模型原文");
        assertNotNull(logRow.get("duration_ms"), "调用耗时应落库");
        assertNotNull(logRow.get("audit_time"));
        // user_id / product_title 快照
        assertNotNull(logRow.get("user_id"));
        assertEquals(title, logRow.get("product_title"));

        // product_audit 仍照常落结论行（P7 链路不受影响）
        Map<String, Object> auditRow = auditRow(productId);
        assertEquals("PASS", auditRow.get("audit_result"));
        assertEquals("AI", auditRow.get("audit_source"));

        // 审核记录接口回填的版本号自动跟随 AI 版本（§5.4）
        ResponseEntity<Map> audits = get("/products/" + productId + "/audits", tokenA);
        assertEquals(AI_VERSION, asMap(asList(data(audits)).get(0)).get("agentVersion"));
    }

    // ------------------------------------------------------------------ ② AI REJECT + 低分 → 分数下限 80

    @Test
    @Order(3)
    void aiRejectLowScoreFlooredToEighty() {
        stubMode = "VALID_REJECT";
        String title = "P8 AI 违规商品-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, "P8 集成测试商品描述"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布接口本身应成功: " + resp.getBody());
        Long productId = ((Number) asMap(data(resp)).get("id")).longValue();
        assertEquals("REJECTED", asMap(data(resp)).get("status"), "AI 返回 REJECT 应拒绝");

        Map<String, Object> logRow = auditLogRow(productId);
        assertEquals("REJECT", logRow.get("result"));
        assertEquals(80, ((Number) logRow.get("risk_score")).intValue(),
                "模型给 10 分，REJECT 分数下限必须抬到 80（§5.4）");
        assertEquals("HIGH", logRow.get("risk_level"), "80 分必为 HIGH（RiskLevel#fromScore 重算）");

        // 不公开
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + productId, tokenB).getStatusCode());
    }

    // ------------------------------------------------------------------ ③ 非法 JSON → 降级 ERROR 行

    @Test
    @Order(4)
    void aiIllegalJsonDegradesToManualReviewWithErrorLog() {
        stubMode = "INVALID";
        String title = "P8 AI 输出非法-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, "P8 集成测试商品描述，九成新"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布不回滚（总指令第十三条）: " + resp.getBody());
        Long productId = ((Number) asMap(data(resp)).get("id")).longValue();
        assertEquals("MANUAL_REVIEW", asMap(data(resp)).get("status"), "解析失败必须转人工，禁止默认通过");

        Map<String, Object> logRow = auditLogRow(productId);
        assertEquals(0, ((Number) logRow.get("success")).intValue(), "失败行 success=0");
        assertEquals("ERROR", logRow.get("result"), "失败行 result=ERROR（§5.3）");
        assertTrue(String.valueOf(logRow.get("error_message")).contains("JSON"),
                "error_message 应写明解析失败根因: " + logRow.get("error_message"));
        assertNull(logRow.get("raw_output"), "没有拿到结构化结果，raw_output 为 null");

        // product_audit 仍是 MANUAL_REVIEW/AI + 审核器异常说明（AuditDegradationTest 的语义保持）
        Map<String, Object> auditRow = auditRow(productId);
        assertEquals("MANUAL_REVIEW", auditRow.get("audit_result"));
        assertTrue(String.valueOf(auditRow.get("audit_comment")).contains("审核器异常"),
                "audit_comment 应写明审核器异常: " + auditRow.get("audit_comment"));

        // 不公开
        assertFalse(publicListContains(title), "降级商品不得进入公开市场");
    }

    // ------------------------------------------------------------------ ④ 超时 → 降级 + duration_ms 佐证

    @Test
    @Order(5)
    void aiTimeoutDegradesAndLogsDuration() {
        stubMode = "SLOW";
        String title = "P8 AI 超时-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, "P8 集成测试商品描述，九成新"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "超时不得让发布挂死或回滚: " + resp.getBody());
        Long productId = ((Number) asMap(data(resp)).get("id")).longValue();
        assertEquals("MANUAL_REVIEW", asMap(data(resp)).get("status"), "超时必须转人工，禁止默认通过");

        Map<String, Object> logRow = auditLogRow(productId);
        assertEquals(0, ((Number) logRow.get("success")).intValue());
        assertEquals("ERROR", logRow.get("result"));
        int duration = ((Number) logRow.get("duration_ms")).intValue();
        assertTrue(duration >= 1000, "duration_ms 应 ≥ 配置的 1 秒超时，实际 " + duration);
        assertTrue(String.valueOf(logRow.get("error_message")).length() > 0, "应写明超时根因");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // product 物理删除 → product_audit / agent_audit_log / product_image 级联清理
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p8i%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p8i%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p8i%'");
    }

    // ------------------------------------------------------------------ 工具方法

    private Map<String, Object> auditRow(Long productId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM product_audit WHERE product_id = ? ORDER BY audit_time DESC, id DESC LIMIT 1", productId);
        assertFalse(rows.isEmpty(), "商品 " + productId + " 应有审核记录");
        return rows.get(0);
    }

    private Map<String, Object> auditLogRow(Long productId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM agent_audit_log WHERE product_id = ? ORDER BY audit_time DESC, id DESC LIMIT 1", productId);
        assertFalse(rows.isEmpty(), "商品 " + productId + " 应有 agent_audit_log 行");
        return rows.get(0);
    }

    private boolean publicListContains(String title) {
        // keyword 不做手工 URL 编码（TestRestTemplate 会二次编码，P7 实测踩坑）
        ResponseEntity<Map> resp = get("/products?pageNum=1&pageSize=50&keyword=" + title, null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "公开列表查询应成功");
        Map<?, ?> page = asMap(data(resp));
        for (Object item : asList(page.get("records"))) {
            if (title.equals(asMap(item).get("title"))) {
                return true;
            }
        }
        return false;
    }

    private Long pickUsableCategoryId() {
        ResponseEntity<Map> resp = get("/categories/tree", null);
        List<?> tree = asList(data(resp));
        assertFalse(tree.isEmpty(), "公开分类树不应为空");
        for (Object node : tree) {
            Map<?, ?> map = (Map<?, ?>) node;
            Object children = map.get("children");
            if (children instanceof List<?> list && !list.isEmpty()) {
                return ((Number) ((Map<?, ?>) list.get(0)).get("id")).longValue();
            }
        }
        return ((Number) ((Map<?, ?>) tree.get(0)).get("id")).longValue();
    }

    private Map<String, Object> body(Long categoryId, String title, String description) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", categoryId);
        body.put("title", title);
        body.put("description", description);
        body.put("price", new BigDecimal("88.00"));
        body.put("originalPrice", new BigDecimal("199.00"));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");
        return body;
    }

    private Map<String, Object> registerBody(String username) {
        Map<String, Object> body = new HashMap<>();
        body.put("username", username);
        body.put("password", PASSWORD);
        body.put("nickname", username + "_nick");
        body.put("college", "计算机学院");
        return body;
    }

    private String login(String username, String password) {
        ResponseEntity<Map> resp = post("/auth/login", Map.of("username", username, "password", password), null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "登录应成功: " + username);
        return (String) ((Map<?, ?>) data(resp)).get("token");
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api" + path;
    }

    private HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("Authorization", "Bearer " + token);
        }
        return headers;
    }

    private ResponseEntity<Map> post(String path, Object body, String token) {
        return rest.exchange(url(path), HttpMethod.POST, new HttpEntity<>(body, headers(token)), Map.class);
    }

    private ResponseEntity<Map> get(String path, String token) {
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private int code(ResponseEntity<Map> response) {
        return ((Number) response.getBody().get("code")).intValue();
    }

    private Object data(ResponseEntity<Map> response) {
        return response.getBody().get("data");
    }

    private Map<?, ?> asMap(Object data) {
        assertTrue(data instanceof Map, "data 应为对象: " + data);
        return (Map<?, ?>) data;
    }

    private List<?> asList(Object data) {
        assertTrue(data instanceof List, "data 应为数组: " + data);
        return (List<?>) data;
    }
}
