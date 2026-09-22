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
 * P9 管理员审核工作台与人工复核 —— 集成测试（真实 HTTP 链路，接口契约 §8.8）。
 *
 * <p>覆盖 P9 任务书与开工指令 §八 点名的验收点：
 * <ol>
 *   <li><b>待复核队列</b>：转人工的商品出现在 {@code /admin/audits/pending}，
 *       且把「AI 为什么判人工」的完整依据（结论 / 风险分 / 风险等级 / 风险类型 / 原因 /
 *       审核器版本 / 调用是否成功 / 卖家信誉分）一并带出；</li>
 *   <li><b>Agent 日志只读追溯</b>：{@code /admin/audits/{id}/logs} 能拿到历次审核记录
 *       （规则引擎 {@code raw_output} 为 null、{@code success=1}）；</li>
 *   <li><b>人工复核通过（三分支之一）</b>：{@code MANUAL_REVIEW → APPROVED →（同事务）ON_SALE}，
 *       商品进公开市场；</li>
 *   <li><b>人工复核拒绝（三分支之二）</b>：转 {@code REJECTED}，{@code reject_reason} =
 *       复核意见原文，卖家在「我的商品」里看得到，且不公开；</li>
 *   <li><b>{@code product_audit} 回填</b>：新增一行 {@code audit_source=MANUAL}
 *       （{@code final_result} / {@code manual_reviewed=1} / {@code reviewer_id}），
 *       原 AI 行只把 {@code manual_reviewed} 置 1、结论不被改写；</li>
 *   <li><b>人工复核不写 {@code agent_audit_log}</b>（§6.12 语义）：动作前后该表行数不变；</li>
 *   <li><b>非法流转被真值表拒绝</b>：对不在 {@code MANUAL_REVIEW} 的商品复核 → 409；</li>
 *   <li><b>权限</b>：非管理员 403、未登录 401（含路径级 + 方法级双层）；</li>
 *   <li><b>{@code GET /products/{id}/audits} 放宽</b>：管理员可查他人商品的审核记录（P9 起）。</li>
 * </ol>
 *
 * <p>前提：MySQL 容器在 3308 运行。测试数据统一 {@code p9t} 前缀，{@code @AfterAll} 物理清理
 * （product 物理删除 → product_audit / agent_audit_log 级联清理）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AdminAuditTest {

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

    private final String userA = "p9t" + SUFFIX;
    private final String userB = "p9t" + Long.toString(SEED + 7919, 36);

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private Long categoryId;
    private Long adminId;

    /** 待复核 → 人工通过 的商品 */
    private Long approveId;
    /** 待复核 → 人工拒绝 的商品 */
    private Long rejectId;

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

        adminId = jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, adminUsername);
        assertNotNull(adminId, "管理员账号应存在");
    }

    // ------------------------------------------------------------------ ② 待复核队列与权限

    @Test
    @Order(2)
    void pendingListShowsManualReviewProductWithFullRiskDetail() {
        String title = "P9 待复核商品-" + SUFFIX;
        // 空描述 + 无图 → INCOMPLETE_INFO(20) + NO_IMAGE(20) = 40 分 → MEDIUM → MANUAL_REVIEW
        approveId = publishManualReviewProduct(title);
        assertEquals("MANUAL_REVIEW", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, approveId));

        ResponseEntity<Map> resp = get("/admin/audits/pending?pageNum=1&pageSize=50&keyword=" + title, tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "管理员应能查待复核队列: " + resp.getBody());
        Map<?, ?> item = findItemByProductId(data(resp), approveId);
        assertNotNull(item, "转人工的商品必须出现在待复核队列里");

        assertEquals(title, item.get("title"));
        assertEquals("MANUAL_REVIEW", item.get("status"));
        assertNotNull(item.get("statusLabel"), "状态必须带中文文案（枚举成对返回）");
        assertNotNull(item.get("categoryName"), "应联查分类名");
        assertEquals(userA + "_nick", item.get("sellerNickname"), "应带卖家昵称");
        assertEquals(100, ((Number) item.get("sellerCreditScore")).intValue(), "应带卖家信誉分（默认 100）");
        assertNotNull(item.get("auditTime"), "应带进入复核的时间");
        assertNull(item.get("rejectReason"), "转人工不是拒绝，rejectReason 应为空");

        // 最近一次审核结论（product_audit）
        assertEquals("MANUAL_REVIEW", item.get("auditResult"));
        assertEquals("AI", item.get("auditSource"));
        assertNotNull(item.get("auditSourceLabel"));
        assertNotNull(item.get("auditComment"), "应带中文审核摘要");

        // 风险明细（agent_audit_log）—— 复核判断的直接输入
        assertEquals("rule-engine-v1", item.get("agentVersion"));
        int score = ((Number) item.get("riskScore")).intValue();
        assertTrue(score >= 30 && score <= 69, "中等风险分应落在 30~69，实际 " + score);
        assertEquals("MEDIUM", item.get("riskLevel"));
        assertNotNull(item.get("riskLevelLabel"));
        List<?> riskTypes = asList(item.get("riskTypes"));
        assertTrue(riskTypes.contains("INCOMPLETE_INFO") && riskTypes.contains("NO_IMAGE"),
                "风险类型应含 INCOMPLETE_INFO 与 NO_IMAGE，实际 " + riskTypes);
        assertFalse(asList(item.get("reasons")).isEmpty(), "应带可解释的审核原因");
        assertEquals(1, ((Number) item.get("success")).intValue(), "规则引擎调用应成功");
        assertNotNull(item.get("durationMs"), "应带审核耗时");

        // 关键词筛选真的生效：不匹配的关键词必须搜不到
        ResponseEntity<Map> miss = get("/admin/audits/pending?pageNum=1&pageSize=50&keyword=P9不存在的关键词" + SUFFIX,
                tokenAdmin);
        assertEquals(0, ((Number) asMap(data(miss)).get("total")).longValue(), "不匹配的关键词应返回空页");

        // 权限：普通用户 403（不是 401 —— 已登录但角色不够）、未登录 401
        assertEquals(HttpStatus.FORBIDDEN, get("/admin/audits/pending", tokenB).getStatusCode(),
                "普通用户访问管理员审核接口必须 403");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/admin/audits/pending", null).getStatusCode(),
                "未登录访问管理员审核接口必须 401");
        assertEquals(HttpStatus.FORBIDDEN, get("/admin/audits/history", tokenB).getStatusCode(),
                "普通用户查审核历史必须 403");
    }

    // ------------------------------------------------------------------ ③ Agent 日志只读

    @Test
    @Order(3)
    void agentLogsAreReadableForTraceability() {
        ResponseEntity<Map> resp = get("/admin/audits/" + approveId + "/logs", tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "管理员应能查 Agent 审核日志: " + resp.getBody());
        List<?> logs = asList(data(resp));
        assertEquals(1, logs.size(), "发布触发一次审核，应有 1 条 Agent 日志");

        Map<?, ?> log = asMap(logs.get(0));
        assertEquals("rule-engine-v1", log.get("agentVersion"));
        assertEquals("MANUAL_REVIEW", log.get("result"));
        assertNotNull(log.get("riskScore"));
        assertEquals("MEDIUM", log.get("riskLevel"));
        assertFalse(asList(log.get("riskTypes")).isEmpty());
        assertFalse(asList(log.get("reasons")).isEmpty());
        assertEquals(1, ((Number) log.get("success")).intValue());
        // 规则引擎无原始输出（AI 版才有）——这正是"provider 可切换、语义不变"的落点
        assertNull(log.get("rawOutput"), "规则引擎的 raw_output 应为 null");

        assertEquals(HttpStatus.FORBIDDEN, get("/admin/audits/" + approveId + "/logs", tokenB).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, get("/admin/audits/" + approveId + "/logs", null).getStatusCode());
        assertEquals(HttpStatus.GONE, get("/admin/audits/99999999/logs", tokenAdmin).getStatusCode(),
                "不存在的商品应返回 410");
    }

    // ------------------------------------------------------------------ ④ 人工复核通过

    @Test
    @Order(4)
    void approveMovesProductOnSaleAndBackfillsManualAuditRow() {
        long logsBefore = count("SELECT COUNT(*) FROM agent_audit_log WHERE product_id = ?", approveId);

        ResponseEntity<Map> resp = post("/admin/audits/" + approveId + "/approve",
                Map.of("comment", "人工核对：描述确实缺失，但商品本身合规"), tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "人工通过应成功: " + resp.getBody());
        assertEquals("已人工复核通过，商品已上架到公开市场", resp.getBody().get("message"),
                "提示文案必须由后端给出（前端不得自行拼接）");

        Map<?, ?> result = asMap(data(resp));
        assertEquals("ON_SALE", result.get("productStatus"));
        assertEquals("在售", result.get("productStatusLabel"));
        assertEquals("PASS", result.get("finalResult"));
        assertNotNull(result.get("auditRecordId"), "应回传新落的 product_audit 行 id");
        assertEquals(adminId, ((Number) result.get("reviewerId")).longValue());
        assertEquals(1, ((Number) result.get("manualReviewed")).intValue());

        // 商品侧：终态 + 上架时间 + 拒绝原因被清空（复用 PASS 分支的落终态写法）
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, approveId));
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM product WHERE id = ?", java.time.LocalDateTime.class, approveId),
                "人工通过必须写 publish_time");
        assertNull(jdbcTemplate.queryForObject(
                "SELECT reject_reason FROM product WHERE id = ?", String.class, approveId));

        // 留痕：新增 MANUAL 行 + 原 AI 行只置 manual_reviewed
        assertEquals(2, count("SELECT COUNT(*) FROM product_audit WHERE product_id = ?", approveId),
                "人工动作应新增一行（一行 = 一次审核动作）");
        Map<String, Object> manualRow = jdbcTemplate.queryForMap(
                "SELECT * FROM product_audit WHERE product_id = ? AND audit_source = 'MANUAL'", approveId);
        assertEquals("PASS", manualRow.get("audit_result"));
        assertEquals("PASS", manualRow.get("final_result"), "人工行即终裁：final_result 落在 MANUAL 行上");
        assertEquals(1, ((Number) manualRow.get("manual_reviewed")).intValue());
        assertEquals(adminId, ((Number) manualRow.get("reviewer_id")).longValue());
        assertTrue(String.valueOf(manualRow.get("audit_comment")).startsWith("人工复核通过："),
                "复核意见应带前缀，实际 " + manualRow.get("audit_comment"));
        assertEquals(((Number) result.get("auditRecordId")).longValue(),
                ((Number) manualRow.get("id")).longValue(), "返回的 auditRecordId 应是这一行");

        Map<String, Object> aiRow = jdbcTemplate.queryForMap(
                "SELECT * FROM product_audit WHERE product_id = ? AND audit_source = 'AI'", approveId);
        assertEquals(1, ((Number) aiRow.get("manual_reviewed")).intValue(),
                "原 AI 行应被标记为已经过人工复核");
        assertNull(aiRow.get("final_result"), "AI 的原始结论不得被改写（final_result 属人工行）");
        assertEquals("MANUAL_REVIEW", aiRow.get("audit_result"), "AI 原本判的就是人工复核，必须保留");

        // 人工复核不是 Agent 调用：agent_audit_log 行数不变
        assertEquals(logsBefore, count("SELECT COUNT(*) FROM agent_audit_log WHERE product_id = ?", approveId),
                "人工复核不得写 agent_audit_log（§6.12 语义）");

        // 可见性：通过后进公开市场
        String title = "P9 待复核商品-" + SUFFIX;
        assertTrue(publicListContains(title), "人工通过后商品必须出现在公开列表");
        assertEquals(HttpStatus.OK, get("/products/" + approveId, tokenB).getStatusCode(),
                "人工通过后他人应能查看详情");

        // 已复核的商品不该再留在待复核队列
        ResponseEntity<Map> pending = get("/admin/audits/pending?pageNum=1&pageSize=50&keyword=" + title, tokenAdmin);
        assertEquals(0, ((Number) asMap(data(pending)).get("total")).longValue(),
                "复核完成的商品不应再出现在待复核队列");
    }

    // ------------------------------------------------------------------ ⑤ 人工复核拒绝

    @Test
    @Order(5)
    void rejectMovesProductRejectedAndSellerSeesReason() {
        String title = "P9 待复核拒绝商品-" + SUFFIX;
        rejectId = publishManualReviewProduct(title);

        // 拒绝必须给原因：空白 → 400（reject_reason 是卖家唯一能看到的解释）
        assertEquals(HttpStatus.BAD_REQUEST,
                post("/admin/audits/" + rejectId + "/reject", Map.of(), tokenAdmin).getStatusCode(),
                "不填拒绝原因应 400");
        assertEquals(HttpStatus.BAD_REQUEST,
                post("/admin/audits/" + rejectId + "/reject", Map.of("comment", "   "), tokenAdmin).getStatusCode(),
                "空白原因应 400");

        String reason = "人工复核：商品描述缺失且无实物图，无法确认信息来源，请补充后重新提交";
        ResponseEntity<Map> resp = post("/admin/audits/" + rejectId + "/reject",
                Map.of("comment", reason), tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "人工拒绝应成功: " + resp.getBody());
        assertEquals("已人工复核拒绝，商品未通过审核", resp.getBody().get("message"));

        Map<?, ?> result = asMap(data(resp));
        assertEquals("REJECTED", result.get("productStatus"));
        assertEquals("REJECT", result.get("finalResult"));
        assertEquals("拒绝，违规", result.get("finalResultLabel"));

        // 商品侧：拒绝原因 = 管理员填写的原文
        assertEquals("REJECTED", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, rejectId));
        assertEquals(reason, jdbcTemplate.queryForObject(
                "SELECT reject_reason FROM product WHERE id = ?", String.class, rejectId),
                "reject_reason 应写复核意见原文");

        // 卖家在「我的商品」看得到拒绝原因
        Map<?, ?> mine = findInRecords(data(get("/products/my?pageNum=1&pageSize=50", tokenA)), rejectId);
        assertNotNull(mine, "我的商品应包含被拒绝的商品");
        assertEquals("REJECTED", mine.get("status"));
        assertEquals(reason, mine.get("rejectReason"), "卖家应看到复核意见原文");

        // 不公开
        assertFalse(publicListContains(title), "人工拒绝的商品不得进入公开列表");
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + rejectId, tokenB).getStatusCode());

        // 留痕：MANUAL 行 REJECT + final_result REJECT + reviewer_id 回填
        Map<String, Object> manualRow = jdbcTemplate.queryForMap(
                "SELECT * FROM product_audit WHERE product_id = ? AND audit_source = 'MANUAL'", rejectId);
        assertEquals("REJECT", manualRow.get("audit_result"));
        assertEquals("REJECT", manualRow.get("final_result"));
        assertEquals(1, ((Number) manualRow.get("manual_reviewed")).intValue());
        assertEquals(adminId, ((Number) manualRow.get("reviewer_id")).longValue());
        assertEquals("人工复核拒绝：" + reason, manualRow.get("audit_comment"));
    }

    // ------------------------------------------------------------------ ⑥ 非法流转与角色守卫

    @Test
    @Order(6)
    void illegalTransitionAndRoleGuardsAreEnforced() {
        // approveId 此刻是 ON_SALE：真值表里没有 ON_SALE → APPROVED，必须 409 而不是静默改状态
        assertEquals(HttpStatus.CONFLICT,
                post("/admin/audits/" + approveId + "/approve", Map.of("comment", "重复复核"), tokenAdmin)
                        .getStatusCode(),
                "对不在人工复核队列的商品复核应 409");
        assertEquals(HttpStatus.CONFLICT,
                post("/admin/audits/" + approveId + "/reject", Map.of("comment", "重复复核"), tokenAdmin)
                        .getStatusCode());
        // 状态没有被改坏
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, approveId));

        // 不存在的商品 → 410
        assertEquals(HttpStatus.GONE,
                post("/admin/audits/99999999/approve", Map.of(), tokenAdmin).getStatusCode());

        // 权限：普通用户 403、未登录 401
        assertEquals(HttpStatus.FORBIDDEN,
                post("/admin/audits/" + rejectId + "/approve", Map.of(), tokenB).getStatusCode(),
                "普通用户不得执行人工复核");
        assertEquals(HttpStatus.UNAUTHORIZED,
                post("/admin/audits/" + rejectId + "/approve", Map.of(), null).getStatusCode(),
                "未登录不得执行人工复核");
    }

    // ------------------------------------------------------------------ ⑦ audits 放宽管理员 + 审核历史

    @Test
    @Order(7)
    void auditsEndpointAllowsAdminAndHistoryListsManualRows() {
        // §8.7.7 放宽：管理员可查他人商品的审核记录（P9 起）；他人仍 403、未登录仍 401
        assertEquals(HttpStatus.OK, get("/products/" + approveId + "/audits", tokenAdmin).getStatusCode(),
                "管理员应能查他人商品的审核记录（P9 放宽）");
        assertEquals(HttpStatus.OK, get("/products/" + approveId + "/audits", tokenA).getStatusCode(),
                "所有者仍可查");
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + approveId + "/audits", tokenB).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, get("/products/" + approveId + "/audits", null).getStatusCode());

        // 审核历史：人工行可筛出来，并带复核人昵称
        ResponseEntity<Map> resp = get(
                "/admin/audits/history?pageNum=1&pageSize=50&auditSource=MANUAL&manualReviewed=1", tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "管理员应能查审核历史: " + resp.getBody());
        Map<?, ?> row = findHistoryByProductId(data(resp), approveId);
        assertNotNull(row, "审核历史应包含人工复核行");
        assertEquals("MANUAL", row.get("auditSource"));
        assertEquals("人工审核", row.get("auditSourceLabel"));
        assertEquals("PASS", row.get("finalResult"));
        assertEquals(1, ((Number) row.get("manualReviewed")).intValue());
        assertNotNull(row.get("reviewerNickname"), "应联查复核人昵称");

        // 关键词按名称快照筛选
        ResponseEntity<Map> byKeyword = get(
                "/admin/audits/history?pageNum=1&pageSize=50&keyword=P9 待复核商品-" + SUFFIX, tokenAdmin);
        assertTrue(((Number) asMap(data(byKeyword)).get("total")).longValue() >= 1,
                "按名称快照关键词应能搜到审核历史");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // product 物理删除 → product_audit / agent_audit_log / product_image 级联清理
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p9t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p9t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p9t%'");
    }

    // ------------------------------------------------------------------ 工具方法

    /** 发布一个"空描述 + 无图"的商品，稳定触发 40 分 → MANUAL_REVIEW（与 p8_smoke 同路径） */
    private Long publishManualReviewProduct(String title) {
        ResponseEntity<Map> resp = post("/products", body(categoryId, title, ""), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        assertEquals("MANUAL_REVIEW", vo.get("status"), "空描述 + 无图应转人工复核");
        return ((Number) vo.get("id")).longValue();
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    /** 待复核队列里按 productId 找条目（该 VO 的主键字段叫 productId，不叫 id） */
    private Map<?, ?> findItemByProductId(Object pageData, Long productId) {
        for (Object item : asList(asMap(pageData).get("records"))) {
            Map<?, ?> map = asMap(item);
            if (((Number) map.get("productId")).longValue() == productId) {
                return map;
            }
        }
        return null;
    }

    /** 审核历史里按 productId 找一行（取第一条匹配 —— 列表按 audit_time 倒序） */
    private Map<?, ?> findHistoryByProductId(Object pageData, Long productId) {
        for (Object item : asList(asMap(pageData).get("records"))) {
            Map<?, ?> map = asMap(item);
            if (((Number) map.get("productId")).longValue() == productId) {
                return map;
            }
        }
        return null;
    }

    /** 公开列表里是否包含指定标题（用标题唯一片段做关键词搜索） */
    private boolean publicListContains(String title) {
        ResponseEntity<Map> resp = get("/products?pageNum=1&pageSize=50&keyword=" + title, null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "公开列表查询应成功");
        return findInRecords(data(resp), null, title) != null;
    }

    private Map<?, ?> findInRecords(Object pageData, Long id, String title) {
        for (Object item : asList(asMap(pageData).get("records"))) {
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

    private Map<?, ?> findInRecords(Object pageData, Long id) {
        return findInRecords(pageData, id, null);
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

    private Long pickUsableCategoryId() {
        List<?> tree = asList(data(get("/categories/tree", null)));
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
