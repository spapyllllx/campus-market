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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 举报功能（商品举报，2026-11-18）—— 集成测试（真实 HTTP 链路 + DB 直查）。
 *
 * <p>覆盖的规则（对应接口契约 §8.15）：
 * <ol>
 *   <li><b>举报不立刻下架</b>：提交后记录 PENDING，商品仍 ON_SALE → {@link #reportProductIsPendingNotOffShelf}</li>
 *   <li><b>不能举报自己的商品</b> → 403 → {@link #cannotReportOwnProduct}</li>
 *   <li><b>重复举报同一商品</b> → 409（uk 兜底）→ {@link #duplicateReportRejected}</li>
 *   <li><b>非法入参</b>：reasonType 非法 400、商品不存在 410 → {@link #invalidInputRejected}</li>
 *   <li><b>普通用户碰管理端</b>：列表 / 处理均 403 → {@link #normalUserCannotUseAdminApi}</li>
 *   <li><b>管理员处理成立</b>：ACCEPT → 记录 ACCEPTED + 商品 OFF_SHELF；重复处理 409 →
 *       {@link #adminAcceptOffShelfProduct}</li>
 *   <li><b>管理员驳回</b>：REJECT → 记录 REJECTED + 商品状态不变 → {@link #adminRejectKeepsProduct}</li>
 * </ol>
 *
 * <p><b>与违约模块的边界</b>：举报不改信誉分（只有交易违约才扣分，见 {@code TradeBreachTest}），
 * 本测试也断言"处理成立后违约用的 credit_log 不应新增"，防止两条链路互相串。
 *
 * <p><b>隔离与清理</b>：账号用 {@code prp} 前缀 + 本次运行唯一 SUFFIX；
 * 清理顺序（外键）：report → product → user_credit → user。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReportFlowTest {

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
    private static final String TAG = "PRP" + SUFFIX;

    /** 举报人 */
    private final String userReporter = "prpa" + SUFFIX;
    /** 卖家（商品所有者） */
    private final String userSeller = "prpb" + Long.toString(SEED + 977, 36);
    /** 第二个举报人（用于"驳回"场景，避免撞 uk_report_reporter_target） */
    private final String userReporter2 = "prpc" + Long.toString(SEED + 1733, 36);

    private String tokenReporter;
    private String tokenSeller;
    private String tokenReporter2;
    private String tokenAdmin;

    private Long userIdReporter;
    private Long userIdSeller;

    private Long childCategoryId;

    /** 场景①：被举报并最终"成立"的商品 */
    private Long reportedProductId;
    private Long pendingReportId;

    /** 场景⑦：被举报但"驳回"的商品 */
    private Long rejectedProductId;
    private Long rejectedReportId;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userReporter), null)), "注册举报人");
        assertEquals(200, code(post("/auth/register", registerBody(userSeller), null)), "注册卖家");
        assertEquals(200, code(post("/auth/register", registerBody(userReporter2), null)), "注册举报人2");

        tokenReporter = login(userReporter, PASSWORD);
        tokenSeller = login(userSeller, PASSWORD);
        tokenReporter2 = login(userReporter2, PASSWORD);
        tokenAdmin = login(adminUsername, adminPassword);
        assertNotNull(tokenAdmin, "管理员登录应成功");

        userIdReporter = userId(userReporter);
        userIdSeller = userId(userSeller);

        childCategoryId = firstChildCategoryId();
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");

        reportedProductId = createProductAsSeller(TAG + " 被举报的显卡", "888.00");
        rejectedProductId = createProductAsSeller(TAG + " 被误报的台灯", "30.00");
    }

    // ------------------------------------------------------------------ ② 举报不立刻下架

    @Test
    @Order(2)
    void reportProductIsPendingNotOffShelf() {
        ResponseEntity<Map> resp = post("/reports", reportBody(reportedProductId, "FAKE_INFO",
                "标题写全新未拆，实际有明显使用痕迹"), tokenReporter);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "举报应成功：" + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        pendingReportId = ((Number) vo.get("id")).longValue();

        assertEquals("PENDING", vo.get("status"), "新举报状态应为 PENDING");
        assertEquals("待处理", vo.get("statusLabel"), "状态中文由后端下发");
        assertEquals("FAKE_INFO", vo.get("reasonType"), "原因类型回显");
        assertEquals("虚假信息", vo.get("reasonTypeLabel"), "原因中文由后端下发");
        assertEquals(reportedProductId, ((Number) vo.get("targetId")).longValue(), "举报对象是商品");
        assertEquals("PRODUCT", vo.get("targetType"), "当前只支持商品举报");

        // 关键：举报不改变商品状态 —— 否则任何人都能一键下架别人的商品
        assertEquals("ON_SALE", productStatus(reportedProductId), "举报提交后商品仍在售");
    }

    // ------------------------------------------------------------------ ③ 不能举报自己的商品

    @Test
    @Order(3)
    void cannotReportOwnProduct() {
        ResponseEntity<Map> resp = post("/reports", reportBody(reportedProductId, "OTHER", "自测"), tokenSeller);
        assertEquals(403, code(resp), "卖家举报自己的商品应 403：" + resp.getBody());
        assertTrue(String.valueOf(resp.getBody().get("message")).contains("自己"),
                "文案应说清为什么不行：" + resp.getBody().get("message"));
    }

    // ------------------------------------------------------------------ ④ 重复举报

    @Test
    @Order(4)
    void duplicateReportRejected() {
        ResponseEntity<Map> resp = post("/reports", reportBody(reportedProductId, "PROHIBITED", "再报一次"), tokenReporter);
        assertEquals(409, code(resp), "同一人对同一商品重复举报应 409：" + resp.getBody());
        assertEquals(1, reportCount(reportedProductId), "DB 里该商品只有一条举报（uk 兜底）");
    }

    // ------------------------------------------------------------------ ⑤ 非法入参

    @Test
    @Order(5)
    void invalidInputRejected() {
        assertEquals(400, code(post("/reports", reportBody(reportedProductId, "NOT_A_REASON", null), tokenReporter)),
                "reasonType 非法应 400（不静默映射成 OTHER）");
        assertEquals(410, code(post("/reports", reportBody(999999999L, "OTHER", "不存在"), tokenReporter)),
                "商品不存在应 410");
        assertEquals(400, code(post("/reports", reportBody(null, "OTHER", "缺商品ID"), tokenReporter)),
                "缺 productId 应 400");
    }

    // ------------------------------------------------------------------ ⑥ 普通用户碰管理端

    @Test
    @Order(6)
    void normalUserCannotUseAdminApi() {
        assertEquals(403, code(get("/admin/reports", tokenReporter)), "普通用户查举报列表应 403");
        assertEquals(403, code(post("/admin/reports/" + pendingReportId + "/handle",
                Map.of("action", "ACCEPT"), tokenReporter)), "普通用户处理举报应 403");
        // 越权未生效：举报仍是待处理、商品仍在售
        assertEquals("PENDING", reportStatus(pendingReportId), "越权请求不得改动记录");
        assertEquals("ON_SALE", productStatus(reportedProductId), "越权请求不得下架商品");
    }

    // ------------------------------------------------------------------ ⑦ 管理员处理成立

    @Test
    @Order(7)
    void adminAcceptOffShelfProduct() {
        // 待处理队列里能查到（status=PENDING 筛选）
        ResponseEntity<Map> listResp = get("/admin/reports?status=PENDING&pageNum=1&pageSize=50", tokenAdmin);
        assertEquals(HttpStatus.OK, listResp.getStatusCode(), "管理员查待处理列表应成功");
        assertTrue(containsReport(asList(asMap(data(listResp)).get("records"), "records 应为数组"), pendingReportId),
                "待处理队列应包含刚提交的举报");

        // 按原因筛选也生效
        ResponseEntity<Map> filtered = get("/admin/reports?status=PENDING&reasonType=FAKE_INFO&pageNum=1&pageSize=50", tokenAdmin);
        assertTrue(containsReport(asList(asMap(data(filtered)).get("records"), "records 应为数组"), pendingReportId),
                "reasonType=FAKE_INFO 应命中该举报");

        int creditLogBefore = creditLogCount();

        ResponseEntity<Map> resp = post("/admin/reports/" + pendingReportId + "/handle",
                Map.of("action", "ACCEPT", "note", "图文严重不符，已核实"), tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "管理员处理举报应成功：" + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        assertEquals("ACCEPTED", vo.get("status"), "举报应变为 ACCEPTED");
        assertEquals("举报成立", vo.get("statusLabel"), "状态中文由后端下发");
        assertEquals("OFF_SHELF", vo.get("productStatus"), "商品应已下架");
        assertEquals("OFF_SHELF", productStatus(reportedProductId), "DB 中商品状态为 OFF_SHELF");

        // 举报不改信誉分：credit_log 不应新增（扣分只属于交易违约链路）
        assertEquals(creditLogBefore, creditLogCount(), "举报处理不应写 credit_log");

        // 重复处理应被拒绝（处理结果不可翻转）
        assertEquals(409, code(post("/admin/reports/" + pendingReportId + "/handle",
                Map.of("action", "REJECT"), tokenAdmin)), "已处理的举报不能再处理");
        assertEquals("ACCEPTED", reportStatus(pendingReportId), "重复处理不得翻转状态");
    }

    // ------------------------------------------------------------------ ⑧ 管理员驳回

    @Test
    @Order(8)
    void adminRejectKeepsProduct() {
        ResponseEntity<Map> create = post("/reports", reportBody(rejectedProductId, "PRICE_FRAUD", "怀疑虚标原价"),
                tokenReporter2);
        assertEquals(HttpStatus.OK, create.getStatusCode(), "第二个举报人提交应成功（不同人各自可报）");
        rejectedReportId = ((Number) asMap(data(create)).get("id")).longValue();

        assertEquals("ON_SALE", productStatus(rejectedProductId), "提交举报后商品仍在售");

        ResponseEntity<Map> resp = post("/admin/reports/" + rejectedReportId + "/handle",
                Map.of("action", "REJECT", "note", "价格与原价一致，举报不成立"), tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "驳回应成功：" + resp.getBody());
        assertEquals("REJECTED", asMap(data(resp)).get("status"), "举报应变为 REJECTED");
        assertEquals("ON_SALE", productStatus(rejectedProductId), "驳回后商品状态不变");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void tearDown() {
        try {
            jdbcTemplate.update("DELETE FROM report WHERE reporter_id IN (?, ?, ?)",
                    userIdReporter, userIdSeller, userId(userReporter2));
            jdbcTemplate.update("DELETE FROM product WHERE id IN (?, ?)", reportedProductId, rejectedProductId);
            jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (?, ?, ?)",
                    userIdReporter, userIdSeller, userId(userReporter2));
            jdbcTemplate.update("DELETE FROM user WHERE username IN (?, ?, ?)",
                    userReporter, userSeller, userReporter2);
        } catch (Exception ignored) {
            // 清理失败不影响测试结论，但会在下次运行时被 SUFFIX 隔离掉
        }
    }

    // ------------------------------------------------------------------ 辅助

    private String productStatus(Long productId) {
        return jdbcTemplate.queryForObject("SELECT status FROM product WHERE id = ?", String.class, productId);
    }

    private String reportStatus(Long reportId) {
        return jdbcTemplate.queryForObject("SELECT status FROM report WHERE id = ?", String.class, reportId);
    }

    private int reportCount(Long productId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM report WHERE target_id = ? AND target_type = 'PRODUCT' "
                        + "AND reporter_id = ?", Integer.class, productId, userIdReporter);
        return count == null ? 0 : count;
    }

    private int creditLogCount() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM credit_log", Integer.class);
        return count == null ? 0 : count;
    }

    private boolean containsReport(List<?> rows, Long reportId) {
        for (Object row : rows) {
            Object id = ((Map<?, ?>) row).get("id");
            if (id != null && ((Number) id).longValue() == reportId) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> reportBody(Long productId, String reasonType, String description) {
        Map<String, Object> body = new HashMap<>();
        if (productId != null) {
            body.put("productId", productId);
        }
        body.put("reasonType", reasonType);
        if (description != null) {
            body.put("description", description);
        }
        return body;
    }

    private Long firstChildCategoryId() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id FROM category WHERE parent_id IS NOT NULL AND deleted = 0 ORDER BY id LIMIT 1");
        if (rows.isEmpty()) {
            return null;
        }
        return ((Number) rows.get(0).get("id")).longValue();
    }

    private Long userId(String username) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM user WHERE username = ? AND deleted = 0", Long.class, username);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private Long createProductAsSeller(String title, String price) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", childCategoryId);
        body.put("title", title);
        body.put("description", "举报集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenSeller);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        Long id = ((Number) asMap(data(resp)).get("id")).longValue();
        // 绕过 AI 审核直接置 ON_SALE（审核链路由 P7~P9 测试覆盖，本测试只关心举报链路）
        jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", id);
        return id;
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
        return (String) asMap(data(resp)).get("token");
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

    private ResponseEntity<Map> get(String path, String token) {
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private ResponseEntity<Map> post(String path, Object body, String token) {
        HttpEntity<Object> entity = body == null
                ? new HttpEntity<>(headers(token))
                : new HttpEntity<>(body, headers(token));
        return rest.exchange(url(path), HttpMethod.POST, entity, Map.class);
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

    private List<?> asList(Object data, String message) {
        assertTrue(data instanceof List, message + ": " + data);
        return (List<?>) data;
    }
}
