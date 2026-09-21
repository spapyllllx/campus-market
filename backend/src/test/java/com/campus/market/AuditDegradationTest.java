package com.campus.market;

import com.campus.market.dto.AuditInput;
import com.campus.market.service.AgentAuditService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * P7 审核器异常降级 —— 集成测试（总指令第十三条 / 接口契约 §5.3）。
 *
 * <p><b>这条路径要保护的是什么</b>：审核器调用失败（P8 接真 AI 后的超时、限流、鉴权失败、
 * 返回不可解析……）时，绝不允许"默认通过"把商品放进公开市场。正确行为是：
 * <ul>
 *   <li>发布本身<b>不回滚</b>（商品还在，用户不该因为平台自己的故障而丢数据）；</li>
 *   <li>商品转入 {@code MANUAL_REVIEW}，等管理员人工处理；</li>
 *   <li>{@code product_audit} 留一行 {@code MANUAL_REVIEW/AI} 记录，
 *       {@code audit_comment} 写明「审核器异常」与根因（可解释、可追踪，总指令第十二条）。</li>
 * </ul>
 *
 * <p><b>为什么单独一个测试类</b>：P7 的规则引擎是纯内存计算、不会失败，所以异常路径
 * 只能用替身强制触发。{@code @MockitoBean} 会替换整个上下文里的 {@link AgentAuditService}，
 * 让本类里<b>每一次</b>审核都抛异常 —— 这正好就是"审核服务整个挂了"的模拟，
 * 但代价是新起一份 Spring 上下文（测试变慢），因此本类只放这一个场景，不与
 * {@code ProductAuditTest}（用真实规则引擎跑三分支）混用。
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuditDegradationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    /** 用替身替换全部上下文中的审核器：每次调用都抛异常，模拟"审核服务整体不可用" */
    @MockitoBean
    private AgentAuditService agentAuditService;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);

    private final String userA = "p7d" + SUFFIX;

    private String tokenA;
    private Long categoryId;

    @BeforeAll
    void setUp() {
        // 桩：agentVersion 正常返回，audit 一律抛异常（超时/限流对"敢不敢放行"来说是同一件事）
        when(agentAuditService.agentVersion()).thenReturn("mock-auditor-test");
        when(agentAuditService.audit(any(AuditInput.class)))
                .thenThrow(new RuntimeException("模拟审核器超时"));

        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册用户");
        tokenA = login(userA, PASSWORD);
        categoryId = pickUsableCategoryId();
        assertNotNull(categoryId);
    }

    @Test
    @Order(1)
    void auditorFailureMustNotApproveAndMustNotRollbackPublish() {
        String title = "P7 降级测试商品-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title), tokenA);

        // 发布不回滚：接口成功、商品存在 —— 平台的故障不该让用户的"发布"一起消失
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "审核器异常时发布本身应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        Long productId = ((Number) vo.get("id")).longValue();

        // 绝不默认通过：状态必须是 MANUAL_REVIEW（而不是 ON_SALE / APPROVED）
        assertEquals("MANUAL_REVIEW", vo.get("status"), "审核器异常必须转人工复核，禁止默认通过");
        assertEquals("MANUAL_REVIEW", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, productId),
                "库中状态必须是 MANUAL_REVIEW");
        assertNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM product WHERE id = ?", java.time.LocalDateTime.class, productId),
                "未通过审核不得写 publish_time（商品不进公开市场）");

        // 留痕：一行 MANUAL_REVIEW / AI 记录，audit_comment 写明异常与根因（可解释、可追踪）
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM product_audit WHERE product_id = ?", productId);
        assertEquals(1, rows.size(), "降级也必须留一行审核记录");
        Map<String, Object> row = rows.get(0);
        assertEquals("MANUAL_REVIEW", row.get("audit_result"));
        assertEquals("AI", row.get("audit_source"));
        String comment = String.valueOf(row.get("audit_comment"));
        assertTrue(comment.contains("AUDITOR_ERROR"), "审核意见应标注 AUDITOR_ERROR 风险类型: " + comment);
        assertTrue(comment.contains("审核器异常"), "审核意见应写明是审核器异常: " + comment);
        assertTrue(comment.contains("模拟审核器超时"), "审核意见应带根因信息: " + comment);

        // 商品仍归所有者可见（只是不可公开交易，等管理员处理）
        assertEquals(HttpStatus.OK, get("/products/" + productId, tokenA).getStatusCode(),
                "降级商品的所有者应仍能看到自己的商品");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p7d%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p7d%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p7d%'");
    }

    // ------------------------------------------------------------------ 工具方法

    private Map<String, Object> body(Long categoryId, String title) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", categoryId);
        body.put("title", title);
        body.put("description", "P7 降级测试商品描述，九成新，无拆修");
        body.put("price", new BigDecimal("88.00"));
        body.put("originalPrice", new BigDecimal("199.00"));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");
        return body;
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
