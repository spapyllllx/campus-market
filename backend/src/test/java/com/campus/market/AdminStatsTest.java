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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P15 管理员数据统计 —— 集成测试（真实 HTTP 链路，接口契约 §8.13）。
 *
 * <p>覆盖开工指令 §八 点名的验收点：
 * <ol>
 *   <li><b>统计值与库实况一致</b>（P15 第一验收标准）：先拍基线 → 造四类业务数据
 *       （在售商品 / 转人工商品 / 人工拒绝商品 / 完成交易+双评）→ 断言「接口值 = 直接 SQL 聚合值」，
 *       并验证计数按预期增量变化 → {@link #overviewMatchesDatabaseTruth}</li>
 *   <li><b>信誉分档</b>：直接改 user_credit 制造三个分档，断言分布与均值 = SQL 聚合
 *       （只读权威值，不重算）→ {@link #creditDistributionMatchesDatabase}</li>
 *   <li><b>权限</b>：普通用户 403、未登录 401 → {@link #roleGuardsAreEnforced}</li>
 *   <li><b>无写入入口</b>：POST / PUT 统计接口均不可用（P15 只读）→ {@link #statsHaveNoWriteEntry}</li>
 *   <li><b>字段完备</b>：VO 20 个统计字段全部非 null 且非负 → {@link #overviewFieldsAreComplete}</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号用 {@code p15} 前缀 + 本次运行唯一 TAG，不假设"库是空的"；
 * 计数类断言全部用「基线 → 增量」或「= SQL 实况」，对既有数据不敏感。
 * <p><b>清理顺序（外键）</b>：review → trade → message/conversation → product → user_credit → user。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AdminStatsTest {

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
    private static final String TAG = "P15" + SUFFIX;

    private final String userA = "p15a" + SUFFIX;
    private final String userB = "p15b" + Long.toString(SEED + 8377, 36);

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private Long categoryId;

    /** 基线（造数前） */
    private Map<?, ?> baseline;

    // ------------------------------------------------------------------ ① 准备 + 造数

    @Test
    @Order(1)
    void setUpAndSeedBusinessData() {
        tokenAdmin = login(adminUsername, adminPassword);
        // 基线必须拍在"造数"之前：注册用户 / 发布商品都属于造数，不能先造再拍
        baseline = overviewOf();

        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册用户A");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册用户B");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        categoryId = firstChildCategoryId();
        assertNotNull(categoryId, "应能取到一个二级分类");

        // 商品1（A 卖）：完整描述 + 无图 = 20 分 LOW → PASS → ON_SALE
        publishFullDescription(tokenA, TAG + " 统计用自行车");
        // 商品2（A 卖）：空描述 → MANUAL_REVIEW，保持不动（撑起"待人工审核"计数）
        assertEquals("MANUAL_REVIEW", statusOf(publish(tokenA, TAG + " 统计用吉他", "")),
                "空描述商品应转人工复核");
        // 商品3（A 卖）：空描述 → MANUAL_REVIEW → 管理员拒绝 → REJECTED
        Long product3 = publish(tokenA, TAG + " 统计用滑板", "");
        assertEquals(HttpStatus.OK,
                post("/admin/audits/" + product3 + "/reject", Map.of("comment", TAG + " 信息不全，拒绝"), tokenAdmin)
                        .getStatusCode(),
                "管理员人工拒绝商品3");
        // 商品4（B 卖）：PASS → ON_SALE → 被 A 买走走完交易 → SOLD
        Long product4 = publishFullDescription(tokenB, TAG + " 统计用台灯");
        Long conv4 = startConversation(tokenA, product4);
        Long trade4 = pushToCompleted(conv4, product4, tokenA, tokenB);
        assertEquals("COMPLETED", tradeStatusOf(trade4), "交易须已 COMPLETED");
        // 双向评价：买家 1 星、卖家 5 星
        assertEquals(HttpStatus.OK,
                post("/reviews", reviewBody(trade4, 1, TAG + " 迟到"), tokenA).getStatusCode(), "买家评价");
        assertEquals(HttpStatus.OK,
                post("/reviews", reviewBody(trade4, 5, TAG + " 爽快"), tokenB).getStatusCode(), "卖家评价");
    }

    // ------------------------------------------------------------------ ② 统计值 = 库实况（第一验收标准）

    @Test
    @Order(2)
    void overviewMatchesDatabaseTruth() {
        Map<?, ?> vo = overviewOf();

        // ---- 接口值 = 直接 SQL 聚合（"数字与库实况一致"的正面断言） ----
        assertEquals(sqlCount("SELECT COUNT(*) FROM user"), longOf(vo.get("userTotal")), "userTotal = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0"),
                longOf(vo.get("productTotal")), "productTotal = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 AND status = 'ON_SALE'"),
                longOf(vo.get("productOnSale")), "productOnSale = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 "
                        + "AND status IN ('PENDING_REVIEW','AI_REVIEWING')"),
                longOf(vo.get("productPendingReview")), "productPendingReview = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 AND status = 'MANUAL_REVIEW'"),
                longOf(vo.get("productManualReview")), "productManualReview = 库实况（按商品状态口径）");
        // 2026-11-19（spapy 要求）：出售 / 求购分口径 —— 同样对着库实况断言
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 AND product_type = 'SALE'"),
                longOf(vo.get("saleProductTotal")), "saleProductTotal = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 AND product_type = 'WANT'"),
                longOf(vo.get("wantProductTotal")), "wantProductTotal = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 "
                        + "AND product_type = 'SALE' AND status = 'ON_SALE'"),
                longOf(vo.get("saleOnSale")), "saleOnSale = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product WHERE deleted = 0 "
                        + "AND product_type = 'WANT' AND status = 'ON_SALE'"),
                longOf(vo.get("wantOnSale")), "wantOnSale = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM trade"),
                longOf(vo.get("tradeTotal")), "tradeTotal = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM trade WHERE status = 'COMPLETED'"),
                longOf(vo.get("tradeCompleted")), "tradeCompleted = 库实况");
        // 审核最终结论：人工行看 final_result、未被复核的 AI 行看 audit_result
        String finalResultSql = "SELECT COUNT(*) FROM product_audit WHERE (audit_source = 'MANUAL' "
                + "AND final_result = '%s') OR (audit_source = 'AI' AND manual_reviewed = 0 "
                + "AND audit_result = '%s')";
        assertEquals(sqlCount(String.format(finalResultSql, "PASS", "PASS")),
                longOf(vo.get("auditPassed")), "auditPassed = 库实况（最终结果口径）");
        assertEquals(sqlCount(String.format(finalResultSql, "REJECT", "REJECT")),
                longOf(vo.get("auditRejected")), "auditRejected = 库实况（最终结果口径）");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product_audit WHERE audit_source = 'AI'"),
                longOf(vo.get("aiAuditTotal")), "aiAuditTotal = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product_audit WHERE audit_source = 'AI' AND audit_result = 'PASS'"),
                longOf(vo.get("aiAutoPass")), "aiAutoPass = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product_audit WHERE audit_source = 'AI' AND audit_result = 'REJECT'"),
                longOf(vo.get("aiAutoReject")), "aiAutoReject = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product_audit WHERE audit_source = 'AI' AND audit_result = 'MANUAL_REVIEW'"),
                longOf(vo.get("aiToManual")), "aiToManual = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM product_audit WHERE audit_source = 'MANUAL'"),
                longOf(vo.get("manualReviewCount")), "manualReviewCount = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM review WHERE deleted = 0"),
                longOf(vo.get("reviewTotal")), "reviewTotal = 库实况");
        assertEquals(sqlAvg("SELECT AVG(rating) FROM review WHERE deleted = 0"),
                vo.get("reviewAvgRating"), "reviewAvgRating = 库实况");
        assertEquals(sqlAvg("SELECT AVG(credit_score) FROM user_credit"),
                vo.get("creditAvgScore"), "creditAvgScore = 库实况（直接读权威值）");

        // ---- 本轮造数的增量符合预期（基线 → 现在） ----
        assertEquals(2, longOf(vo.get("userTotal")) - longOf(baseline.get("userTotal")), "新增 2 个用户");
        assertEquals(4, longOf(vo.get("productTotal")) - longOf(baseline.get("productTotal")), "新增 4 个商品");
        assertEquals(1, longOf(vo.get("productOnSale")) - longOf(baseline.get("productOnSale")),
                "净增 1 个在售（商品4 已 SOLD，只剩商品1）");
        assertEquals(1, longOf(vo.get("productManualReview")) - longOf(baseline.get("productManualReview")),
                "商品2 应停在 MANUAL_REVIEW");
        assertEquals(1, longOf(vo.get("tradeTotal")) - longOf(baseline.get("tradeTotal")), "新增 1 笔交易");
        assertEquals(1, longOf(vo.get("tradeCompleted")) - longOf(baseline.get("tradeCompleted")), "新增 1 笔完成交易");
        assertEquals(2, longOf(vo.get("auditPassed")) - longOf(baseline.get("auditPassed")),
                "商品1/4 的 AI PASS 行计入通过（人工未复核）");
        assertEquals(1, longOf(vo.get("auditRejected")) - longOf(baseline.get("auditRejected")),
                "商品3 的人工拒绝行计入拒绝");
        assertEquals(4, longOf(vo.get("aiAuditTotal")) - longOf(baseline.get("aiAuditTotal")),
                "4 次发布各产生一条 AI 审核行");
        assertEquals(2, longOf(vo.get("aiAutoPass")) - longOf(baseline.get("aiAutoPass")),
                "商品1/4 两次 AI 自动通过");
        assertEquals(0, longOf(vo.get("aiAutoReject")) - longOf(baseline.get("aiAutoReject")),
                "本轮没有 AI 直接拒绝");
        assertEquals(2, longOf(vo.get("aiToManual")) - longOf(baseline.get("aiToManual")),
                "商品2/3 两次 AI 转人工");
        assertEquals(1, longOf(vo.get("manualReviewCount")) - longOf(baseline.get("manualReviewCount")),
                "一次人工拒绝动作");
        assertEquals(2, longOf(vo.get("reviewTotal")) - longOf(baseline.get("reviewTotal")), "双向评价 2 条");
    }

    // ------------------------------------------------------------------ ③ 信誉分档（直接读权威值）

    @Test
    @Order(3)
    void creditDistributionMatchesDatabase() {
        Long userIdA = userId(userA);
        Long userIdB = userId(userB);
        // 直接制造三个分档（管理员保持 100）：95 优秀 / 45 一般 —— 分布断言只信 SQL 实况
        jdbcTemplate.update("UPDATE user_credit SET credit_score = 95 WHERE user_id = ?", userIdA);
        jdbcTemplate.update("UPDATE user_credit SET credit_score = 45 WHERE user_id = ?", userIdB);

        Map<?, ?> vo = overviewOf();
        assertEquals(sqlAvg("SELECT AVG(credit_score) FROM user_credit"),
                vo.get("creditAvgScore"), "改档后均值仍 = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM user_credit WHERE credit_score >= 90"),
                longOf(vo.get("creditExcellent")), "优秀档 = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM user_credit WHERE credit_score >= 70 AND credit_score < 90"),
                longOf(vo.get("creditGood")), "良好档 = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM user_credit WHERE credit_score >= 40 AND credit_score < 70"),
                longOf(vo.get("creditMedium")), "一般档 = 库实况");
        assertEquals(sqlCount("SELECT COUNT(*) FROM user_credit WHERE credit_score < 40"),
                longOf(vo.get("creditLow")), "低分档 = 库实况");
        // 四档之和 = 全部信誉行（分档不重不漏）
        assertEquals(longOf(vo.get("userTotal")),
                longOf(vo.get("creditExcellent")) + longOf(vo.get("creditGood"))
                        + longOf(vo.get("creditMedium")) + longOf(vo.get("creditLow")),
                "四档之和应等于用户总数");
    }

    // ------------------------------------------------------------------ ④ 权限

    @Test
    @Order(4)
    void roleGuardsAreEnforced() {
        assertEquals(HttpStatus.FORBIDDEN, get("/admin/stats/overview", tokenA).getStatusCode(),
                "普通用户访问统计接口必须 403");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/admin/stats/overview", null).getStatusCode(),
                "未登录访问统计接口必须 401");
    }

    // ------------------------------------------------------------------ ⑤ 无写入入口

    @Test
    @Order(5)
    void statsHaveNoWriteEntry() {
        ResponseEntity<Map> create = post("/admin/stats/overview", Map.of("userTotal", 0), tokenAdmin);
        assertNotEquals(HttpStatus.OK, create.getStatusCode(), "POST 统计接口必须不可用（P15 只读）");
        ResponseEntity<Map> update = rest.exchange(url("/admin/stats/overview"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("userTotal", 0), headers(tokenAdmin)), Map.class);
        assertNotEquals(HttpStatus.OK, update.getStatusCode(), "PUT 统计接口必须不可用（P15 只读）");
        // 写入被拒后数字没有被改坏
        assertEquals(sqlCount("SELECT COUNT(*) FROM user"), longOf(overviewOf().get("userTotal")),
                "写入尝试不得改坏统计值");
    }

    // ------------------------------------------------------------------ ⑥ 字段完备

    @Test
    @Order(6)
    void overviewFieldsAreComplete() {
        Map<?, ?> vo = overviewOf();
        List<String> counters = List.of("userTotal", "productTotal", "productOnSale", "productPendingReview",
                "productManualReview", "tradeTotal", "tradeCompleted", "auditPassed", "auditRejected",
                "aiAuditTotal", "aiAutoPass", "aiAutoReject", "aiToManual", "manualReviewCount",
                "reviewTotal", "creditExcellent", "creditGood", "creditMedium", "creditLow");
        for (String field : counters) {
            assertNotNull(vo.get(field), "计数字段不得为 null：" + field);
            assertTrue(longOf(vo.get(field)) >= 0, "计数字段不得为负：" + field);
        }
        // 平均值允许 null（无数据），出现则必须是 0~5 / 0~100 的合法值
        if (vo.get("reviewAvgRating") != null) {
            double rating = ((Number) vo.get("reviewAvgRating")).doubleValue();
            assertTrue(rating >= 1.0 && rating <= 5.0, "平均评分应落在 1~5：" + rating);
        }
        if (vo.get("creditAvgScore") != null) {
            double score = ((Number) vo.get("creditAvgScore")).doubleValue();
            assertTrue(score >= 0.0 && score <= 100.0, "信誉均值应落在 0~100：" + score);
        }
        // 无任何隐私字段
        for (String forbidden : List.of("phone", "email", "studentNo", "password")) {
            assertFalse(vo.containsKey(forbidden), "统计总览不得包含隐私字段：" + forbidden);
        }
    }

    // ------------------------------------------------------------------ ③ 商品管理：列表过滤 + 违规下架（2026-11-19 新增板块）

    /**
     * 管理员商品管理（spapy 截图反馈的板块缺口）：已上架的问题商品此前在后台无处置入口。
     */
    @Test
    @Order(3)
    void adminProductListAndOffShelf() {
        // 普通用户访问后台商品接口 → 403（双层鉴权的第二层）
        assertEquals(403, code(get("/admin/products?pageNum=1&pageSize=10", tokenA)),
                "普通用户访问后台商品列表应 403");

        // 造一条在售求购帖 + 一条在售出售帖
        Long wantId = publishWithType(tokenA, TAG + " 管理用求购台灯", TAG + " 想收一盏台灯，预算随意", "WANT");
        assertEquals("ON_SALE", statusOf(wantId), "求购帖应过审在售");
        Long saleId = publishFullDescription(tokenA, TAG + " 管理用出售台灯");

        // 列表 + 类型过滤：求购过滤只命中求购帖，且状态文案是「正在求购」（求购状态换词）
        ResponseEntity<Map> wantList = get("/admin/products?type=WANT&keyword=" + TAG + "&pageNum=1&pageSize=50", tokenAdmin);
        assertEquals(HttpStatus.OK, wantList.getStatusCode());
        Map<?, ?> row = findProduct(asList(asMap(data(wantList)).get("records")), wantId);
        assertNotNull(row, "求购帖应出现在后台商品列表（type=WANT 过滤）");
        assertEquals("正在求购", row.get("statusLabel"), "求购帖在后台也显示「正在求购」");

        // 非管理员下架 → 403
        assertEquals(403, code(post("/admin/products/" + wantId + "/off-shelf",
                Map.of("reason", TAG + " 普通用户想下架"), tokenA)), "普通用户下架应 403");

        // 理由缺失 → 400（@Valid + 服务层双兜底）
        assertEquals(400, code(post("/admin/products/" + wantId + "/off-shelf", Map.of("reason", ""), tokenAdmin)),
                "下架理由为空应 400");

        // 违规下架（求购帖）：ON_SALE → OFF_SHELF，理由回填给发布者
        ResponseEntity<Map> off = post("/admin/products/" + wantId + "/off-shelf",
                Map.of("reason", TAG + " 命中违禁规则，禁止在平台发布"), tokenAdmin);
        assertEquals(HttpStatus.OK, off.getStatusCode(), "管理员下架应成功: " + off.getBody());
        assertEquals("OFF_SHELF", statusOf(wantId), "下架后状态");
        String rejectReason = jdbcTemplate.queryForObject(
                "SELECT reject_reason FROM product WHERE id = ?", String.class, wantId);
        assertTrue(rejectReason != null && rejectReason.contains("管理员下架")
                        && rejectReason.contains("违禁"),
                "下架理由应回填为不可见原因展示给发布者: " + rejectReason);
        assertEquals("WANT", asMap(data(off)).get("productType"), "下架响应应带商品类型");
        assertEquals("已下架", asMap(data(off)).get("statusLabel"), "下架后的状态文案（列表里未下架的求购帖才是「正在求购」）");

        // 重复下架 → 409；交易中的商品 → 409（涉及进行中的交易，不允许一键摘除）
        assertEquals(409, code(post("/admin/products/" + wantId + "/off-shelf",
                Map.of("reason", TAG + " 再下架一次"), tokenAdmin)), "重复下架应 409");
        Long tradingProductId = publishFullDescription(tokenB, TAG + " 管理用交易中台灯");
        Long conv = startConversation(tokenA, tradingProductId);
        Map<String, Object> tradeBody = new HashMap<>();
        tradeBody.put("conversationId", conv);
        tradeBody.put("productId", tradingProductId);
        ResponseEntity<Map> created = post("/trades", tradeBody, tokenA);
        assertEquals(HttpStatus.OK, created.getStatusCode());
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, tokenB).getStatusCode(), "卖家确认");
        assertEquals(409, code(post("/admin/products/" + tradingProductId + "/off-shelf",
                Map.of("reason", TAG + " 交易中想下架"), tokenAdmin)), "交易中商品下架应 409");
        assertEquals("TRADING", statusOf(tradingProductId), "交易中商品状态未被动过");

        // 对照：普通在售出售帖可下架（列表过滤 type=SALE 能看到它）
        ResponseEntity<Map> saleList = get("/admin/products?type=SALE&keyword=" + TAG + "&pageNum=1&pageSize=50", tokenAdmin);
        assertNotNull(findProduct(asList(asMap(data(saleList)).get("records")), saleId),
                "出售帖应出现在 type=SALE 过滤结果");
        assertEquals(HttpStatus.OK, post("/admin/products/" + saleId + "/off-shelf",
                Map.of("reason", TAG + " 测试下架出售帖"), tokenAdmin).getStatusCode(), "出售帖可下架");
    }

    private Map<?, ?> findProduct(List<?> rows, Long productId) {
        for (Object rowObj : rows) {
            Map<?, ?> row = (Map<?, ?>) rowObj;
            Object id = row.get("id");
            if (id != null && ((Number) id).longValue() == productId.longValue()) {
                return row;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM review WHERE trade_id IN "
                + "(SELECT id FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p15%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p15%'))");
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p15%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p15%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p15%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p15%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p15%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p15%')");
        jdbcTemplate.update("DELETE FROM product_audit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p15%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p15%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p15%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p15%'");
    }

    // ------------------------------------------------------------------ 工具方法

    private Map<?, ?> overviewOf() {
        ResponseEntity<Map> resp = get("/admin/stats/overview", tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "管理员查统计总览应成功: " + resp.getBody());
        return asMap(data(resp));
    }

    private long sqlCount(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    /** SQL AVG → 保留 2 位小数的 Double（与后端 round2 口径一致），空集返回 null */
    private Double sqlAvg(String sql) {
        java.math.BigDecimal value = jdbcTemplate.queryForObject(sql, java.math.BigDecimal.class);
        if (value == null) {
            return null;
        }
        double rounded = Math.round(value.doubleValue() * 100.0) / 100.0;
        return rounded;
    }

    private long longOf(Object value) {
        assertNotNull(value, "计数字段不应为 null");
        return ((Number) value).longValue();
    }

    private Long firstChildCategoryId() {
        ResponseEntity<Map> resp = get("/categories/tree", null);
        for (Object node : asList(data(resp))) {
            Object kids = ((Map<?, ?>) node).get("children");
            if (kids instanceof List<?> list && !list.isEmpty()) {
                return ((Number) ((Map<?, ?>) list.get(0)).get("id")).longValue();
            }
        }
        return null;
    }

    /** 发布完整描述商品（无图 = 20 分 LOW → PASS → ON_SALE），返回商品 id */
    private Long publishFullDescription(String token, String title) {
        Long id = publish(token, title, TAG + " 九成新自用闲置，功能完好无维修史，可到校内面交验货");
        assertEquals("ON_SALE", statusOf(id), "完整描述商品应审核通过并在售：" + title);
        return id;
    }

    private Long publish(String token, String title, String description) {
        return publishWithType(token, title, description, null);
    }

    /** 发布商品（可指定类型；null = 缺省 SALE），返回商品 id */
    private Long publishWithType(String token, String title, String description, String type) {
        Map<String, Object> body = new HashMap<>();
        if (type != null) {
            body.put("type", type);
        }
        body.put("categoryId", categoryId);
        body.put("title", title);
        body.put("description", description);
        body.put("price", new BigDecimal("88.00"));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");
        ResponseEntity<Map> resp = post("/products", body, token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    private String statusOf(Long productId) {
        return jdbcTemplate.queryForObject("SELECT status FROM product WHERE id = ?", String.class, productId);
    }

    private Long startConversation(String token, Long productId) {
        ResponseEntity<Map> resp = post("/conversations", Map.of("productId", productId), token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发起会话应成功：" + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    private Long pushToCompleted(Long conversationId, Long productId, String buyerToken, String sellerToken) {
        Map<String, Object> body = new HashMap<>();
        body.put("conversationId", conversationId);
        body.put("productId", productId);
        body.put("remark", TAG + " 周末面交可以吗");
        ResponseEntity<Map> created = post("/trades", body, buyerToken);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功");
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, sellerToken).getStatusCode(), "确认");
        // 2026-11-18 迭代十：完成前置 = 买家模拟支付
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/pay", Map.of("payMethod", "WECHAT"), buyerToken).getStatusCode(), "支付");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/complete", null, buyerToken).getStatusCode(), "完成");
        return tradeId;
    }

    private String tradeStatusOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT status FROM trade WHERE id = ?", String.class, tradeId);
    }

    private Map<String, Object> reviewBody(Long tradeId, int rating, String content) {
        Map<String, Object> body = new HashMap<>();
        body.put("tradeId", tradeId);
        body.put("rating", rating);
        body.put("content", content);
        return body;
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, username);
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

    private List<?> asList(Object data) {
        assertTrue(data instanceof List, "data 应为数组: " + data);
        return (List<?>) data;
    }
}
