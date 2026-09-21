package com.campus.market;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P7 商品审核流程 —— 集成测试（真实 HTTP 链路）。
 *
 * <p>覆盖 P7 任务书点名的核心场景：
 * <ol>
 *   <li><b>PASS 分支</b>：干净内容发布 → 同步审核 → {@code ON_SALE} + {@code publish_time}
 *       + {@code product_audit} 落一行 {@code PASS/AI} 记录（{@code final_result}、
 *       {@code manual_reviewed} 留给 P9，必须为空/0）→ 公开可见；</li>
 *   <li><b>REJECT 分支</b>：标题含违禁词 → {@code REJECTED} + {@code reject_reason}
 *       → 不进公开列表、他人详情 403、所有者"我的商品"能看到拒绝原因；</li>
 *   <li><b>MANUAL_REVIEW 分支</b>：描述为空 + 无图（风险分 40 → MEDIUM）→ 转人工复核，
 *       且<b>不动 {@code reject_reason}</b>（转人工不是拒绝）；</li>
 *   <li><b>一次审核一行</b>：编辑重审后 {@code product_audit} 累积为多行，
 *       且每行带当时的商品名称快照；</li>
 *   <li><b>审核记录接口权限</b>：{@code GET /products/{id}/audits} 仅所有者可查
 *       （他人 403、未登录 401）；</li>
 *   <li><b>未审核不公开</b>：人为造出的 {@code PENDING_REVIEW} 状态不得出现在公开列表
 *       （公开可见性只认 {@code isPubliclyVisible()}，与"审核没跑完"无关）。</li>
 * </ol>
 *
 * <p><b>为什么用内容而非 mock 触发三个分支</b>：P7 的规则引擎是确定性的纯内存计算，
 * 同一输入必得同一输出 —— 用"干净内容 / 违禁词 / 空描述"三种夹具就能稳定命中
 * PASS / REJECT / MANUAL_REVIEW，不需要替身。审核器<b>异常降级</b>路径由
 * {@code AuditDegradationTest} 用 mock 强制触发（规则引擎本身不会失败）。
 *
 * <p>前提：MySQL 容器在 3308 运行。测试数据统一 {@code p7t} 前缀，@AfterAll 物理清理
 * （product 物理删除会级联删掉 product_audit / product_image）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductAuditTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    @Value("${campus.admin.username}")
    private String adminUsername;

    @Value("${campus.admin.password}")
    private String adminPassword;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);

    private final String userA = "p7t" + SUFFIX;
    private final String userB = "p7t" + Long.toString(SEED + 7919, 36);

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private Long categoryId;

    /** PASS 分支商品：编辑重审的行数累积也在它身上做 */
    private Long passProductId;
    /** REJECT 分支商品 */
    private Long rejectedId;
    /** MANUAL_REVIEW 分支商品 */
    private Long manualId;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册用户A");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册用户B");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        tokenAdmin = login(adminUsername, adminPassword);

        categoryId = pickUsableCategoryId();
        assertNotNull(categoryId, "应从公开分类树中取到一个可用分类");
    }

    // ------------------------------------------------------------------ ② PASS 分支 + 审核留痕 + audits 权限

    @Test
    @Order(2)
    void passFlowPublishLandsOnSaleAndRecordsAudit() {
        String title = "P7 干净商品-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, "P7 集成测试商品描述，九成新，无拆修"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        passProductId = ((Number) vo.get("id")).longValue();

        assertEquals("ON_SALE", vo.get("status"), "干净内容经同步审核应直接落为在售");
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, passProductId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM product WHERE id = ?", java.time.LocalDateTime.class, passProductId),
                "PASS 落终态必须写 publish_time");

        // 审核留痕：一行 PASS / AI 记录，商品名称快照正确
        Map<String, Object> row = auditRow(passProductId);
        assertEquals("PASS", row.get("audit_result"), "应落一行 PASS 审核记录");
        assertEquals("AI", row.get("audit_source"), "规则引擎属 AI 侧");
        assertEquals(title, row.get("product_title"), "product_title 应为发布时的名称快照");
        assertEquals(0, ((Number) row.get("manual_reviewed")).intValue(), "尚未人工复核，manual_reviewed 必须是 0");
        assertNull(row.get("final_result"), "final_result 留给 P9 人工复核回填，AI 初判不得写");
        assertNotNull(row.get("audit_time"), "审核时间必须落库");

        // 审核通过 → 公开市场可见（用标题唯一片段搜，避免被别的测试数据干扰）
        assertTrue(publicListContains(title), "审核通过的商品必须出现在公开列表");

        // 审核记录接口：所有者可查，且返回的是结构化 VO（带可读标签）
        ResponseEntity<Map> audits = get("/products/" + passProductId + "/audits", tokenA);
        assertEquals(HttpStatus.OK, audits.getStatusCode(), "所有者应能查看自己商品的审核记录");
        List<?> records = asList(data(audits));
        assertEquals(1, records.size(), "一次审核一行，发布后应有 1 条记录");
        Map<?, ?> record = asMap(records.get(0));
        assertEquals("PASS", record.get("auditResult"));
        assertNotNull(record.get("auditResultLabel"), "结论必须带可读文案（总指令第二十七条）");
        assertEquals("AI", record.get("auditSource"));
        assertNotNull(record.get("auditSourceLabel"), "来源必须带可读文案");
        assertEquals(title, record.get("productTitle"), "记录应带商品名称快照");
        assertEquals("rule-engine-v1", record.get("agentVersion"), "应带审核器版本号");
        assertNotNull(record.get("auditTime"));

        // 权限：他人 403、未登录 401（审核记录只对发布者开放，P9 再放宽给管理员后台）
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + passProductId + "/audits", tokenB).getStatusCode(),
                "他人不能查看我的商品审核记录");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/products/" + passProductId + "/audits", null).getStatusCode(),
                "未登录不能查看审核记录");
    }

    /** 编辑重审 → product_audit 累积为多行，每行带当时的名称快照（参数 D：不做限流） */
    @Test
    @Order(3)
    void editReAuditAccumulatesAuditRows() {
        String newTitle = "P7 干净商品-改-" + SUFFIX;
        ResponseEntity<Map> editResp = put("/products/" + passProductId,
                body(categoryId, newTitle, "P7 集成测试商品描述，九五新，已清洁消毒"), tokenA);
        assertEquals(HttpStatus.OK, editResp.getStatusCode(), "本人编辑应成功: " + editResp.getBody());
        assertEquals("ON_SALE", asMap(data(editResp)).get("status"), "干净内容编辑后重审应回到在售");

        ResponseEntity<Map> audits = get("/products/" + passProductId + "/audits", tokenA);
        List<?> records = asList(data(audits));
        assertEquals(2, records.size(), "发布 + 编辑重审应累积 2 条审核记录");
        // 列表按审核时间倒序：第一条是最近一次（新名称）
        assertEquals(newTitle, asMap(records.get(0)).get("productTitle"), "最新记录应是编辑后的名称快照");
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM product_audit WHERE product_id = ?", Integer.class, passProductId),
                "库中审核记录行数应为 2");
    }

    // ------------------------------------------------------------------ ③ REJECT 分支

    @Test
    @Order(4)
    void rejectFlowBlockedContentGoesRejectedAndStaysPrivate() {
        String title = "P7 代写论文服务-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products",
                body(categoryId, title, "P7 集成测试商品描述，用来验证违禁词拦截"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布接口本身应成功（拒绝是审核结论，不是请求失败）: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        rejectedId = ((Number) vo.get("id")).longValue();

        assertEquals("REJECTED", vo.get("status"), "命中违禁词必须被拒");
        String rejectReason = String.valueOf(vo.get("rejectReason"));
        assertTrue(rejectReason.contains("违禁词"), "拒绝原因应指出违禁词: " + rejectReason);
        assertEquals("REJECTED", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, rejectedId));
        assertEquals("REJECT", auditRow(rejectedId).get("audit_result"), "应落一行 REJECT 审核记录");

        // 不公开：他人详情 403、公开列表搜不到
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + rejectedId, tokenB).getStatusCode(),
                "被拒商品不能被其他用户看到");
        assertFalse(publicListContains(title), "被拒商品不得出现在公开列表");
        // 管理员可见（后台要能处理，P9 的人工复核靠它）
        assertEquals(HttpStatus.OK, get("/products/" + rejectedId, tokenAdmin).getStatusCode(),
                "管理员应能看到被拒商品");

        // 所有者的"我的商品"能看到拒绝原因（参数 E：rejectReason 只对所有者可见）
        ResponseEntity<Map> myList = get("/products/my?pageNum=1&pageSize=50", tokenA);
        assertEquals(HttpStatus.OK, myList.getStatusCode());
        Map<?, ?> mine = findInRecords(data(myList), rejectedId);
        assertNotNull(mine, "我的商品列表应包含被拒商品");
        assertEquals("REJECTED", mine.get("status"));
        assertNotNull(mine.get("rejectReason"), "所有者应能看到拒绝原因");

        // 审核记录同样可查
        ResponseEntity<Map> audits = get("/products/" + rejectedId + "/audits", tokenA);
        assertEquals("REJECT", asMap(asList(data(audits)).get(0)).get("auditResult"));
    }

    // ------------------------------------------------------------------ ④ MANUAL_REVIEW 分支

    @Test
    @Order(5)
    void manualReviewFlowSuspiciousContentGoesManualReview() {
        // 空描述 + 无图 → INCOMPLETE_INFO(20) + NO_IMAGE(20) = 40 分 → MEDIUM → 转人工复核
        String title = "P7 待人工确认商品-" + SUFFIX;
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, ""), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        manualId = ((Number) vo.get("id")).longValue();

        assertEquals("MANUAL_REVIEW", vo.get("status"), "中等风险应转人工复核");
        assertEquals("MANUAL_REVIEW", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, manualId));
        assertNull(jdbcTemplate.queryForObject(
                "SELECT reject_reason FROM product WHERE id = ?", String.class, manualId),
                "转人工不是拒绝，不得写 reject_reason");
        assertEquals("MANUAL_REVIEW", auditRow(manualId).get("audit_result"), "应落一行 MANUAL_REVIEW 审核记录");

        // 不公开
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + manualId, tokenB).getStatusCode(),
                "人工复核中的商品不能被其他用户看到");
        assertFalse(publicListContains(title), "人工复核中的商品不得出现在公开列表");
    }

    // ------------------------------------------------------------------ ⑤ 未审核不公开（人造待审核态）

    @Test
    @Order(6)
    void pendingReviewStateNeverAppearsInPublicList() {
        // P7 起发布即同步审核，正常链路不会停在待审核；这里人为造出该状态，
        // 锁定"公开列表只认 isPubliclyVisible()，与审核是否跑过无关"这条底线
        Long pid = createProduct(tokenA, "P7 人造待审核商品-" + SUFFIX);
        jdbcTemplate.update("UPDATE product SET status = 'PENDING_REVIEW' WHERE id = ?", pid);
        try {
            assertEquals(HttpStatus.FORBIDDEN, get("/products/" + pid, tokenB).getStatusCode(),
                    "待审核商品他人详情必须 403");
            assertFalse(publicListContains("P7 人造待审核商品-" + SUFFIX),
                    "待审核商品不得出现在公开列表（总指令第八条）");
        } finally {
            jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", pid);
            // 恢复在售，保证 @AfterAll 的统一清理路径不受影响
        }
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // product 物理删除 → product_audit / product_image 级联清理（fk ... ON DELETE CASCADE）
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p7t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p7t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p7t%'");
    }

    // ------------------------------------------------------------------ 工具方法

    /** 读某个商品的第一条审核记录（按时间倒序） */
    private Map<String, Object> auditRow(Long productId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM product_audit WHERE product_id = ? ORDER BY audit_time DESC, id DESC LIMIT 1", productId);
        assertFalse(rows.isEmpty(), "商品 " + productId + " 应有审核记录");
        return rows.get(0);
    }

    /** 公开列表里是否包含指定标题（用标题唯一片段做关键词搜索） */
    private boolean publicListContains(String title) {
        // 注意：keyword 不做手工 URL 编码 —— TestRestTemplate 会把 URL 字符串按 URI 模板再编码一次，
        // 先编码过的 % 会被二次转义成 %25，导致关键词永远搜不到东西（本轮实测踩坑）
        ResponseEntity<Map> resp = get("/products?pageNum=1&pageSize=50&keyword=" + title, null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "公开列表查询应成功");
        return findInRecords(data(resp), null, title) != null;
    }

    /** 在分页 records 里找指定 id 的记录（title 传 null 时不校验标题） */
    private Map<?, ?> findInRecords(Object pageData, Long id) {
        return findInRecords(pageData, id, null);
    }

    private Map<?, ?> findInRecords(Object pageData, Long id, String title) {
        Map<?, ?> page = asMap(pageData);
        List<?> records = asList(page.get("records"));
        for (Object item : records) {
            Map<?, ?> map = asMap(item);
            if (id != null && ((Number) map.get("id")).longValue() == id) {
                return map;
            }
            if (id == null && title != null && title.equals(map.get("title"))) {
                return map;
            }
        }
        return null;
    }

    /** 发布一个干净内容商品（直接落 ON_SALE），返回商品 id */
    private Long createProduct(String token, String title) {
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, "P7 集成测试商品描述，九成新，无拆修"), token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布应成功: " + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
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

    /** 从公开分类树里取一个可用分类 id（优选取带子分类的一级分类的第一个子分类） */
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
        HttpEntity<Object> entity = body == null
                ? new HttpEntity<>(headers(token))
                : new HttpEntity<>(body, headers(token));
        return rest.exchange(url(path), HttpMethod.POST, entity, Map.class);
    }

    private ResponseEntity<Map> get(String path, String token) {
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private ResponseEntity<Map> put(String path, Object body, String token) {
        return rest.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(body, headers(token)), Map.class);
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
