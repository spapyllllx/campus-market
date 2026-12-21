package com.campus.market;

import com.campus.market.service.CreditService;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P14 用户信誉分 —— 集成测试（真实 HTTP 链路 + 服务层直调）。
 *
 * <p>覆盖 P14 的核心承诺：
 * <ol>
 *   <li><b>交易终态驱动统计</b>：完成 / 取消后双方 {@code completedTrades} / {@code cancelledTrades} /
 *       {@code totalTrades} 正确 → {@link #creditStatsFollowTradeTerminalStates}</li>
 *   <li><b>评分→分数映射</b>：1星 -2、5星 +2 → {@link #creditScoreDeltasByRating}</li>
 *   <li><b>好评修复扣分 & clamp 上限</b>：扣分后好评把分修回来，但永远不会超过 100 → {@link #goodReviewRepairsDeductionButNeverExceeds100}</li>
 *   <li><b>全量重算的幂等与自愈</b>（P14-D1 的核心论据）：人为把分数改坏后重算能回到正确值，
 *       重复重算结果恒定 → {@link #recalculateIsIdempotentAndSelfHealing}</li>
 *   <li><b>未登录</b> → 401 → {@link #creditDetailRequiresAuth}</li>
 *   <li><b>用户不存在</b> → 410 → {@link #creditDetailForMissingUser}</li>
 *   <li><b>没有任何写入入口</b>：POST / PUT 信誉接口均不可用（契约级保证"只能由后端计算"）
 *       → {@link #creditHasNoWriteEntry}</li>
 *   <li><b>不含隐私字段</b>：明细只暴露统计，不带手机号 / 邮箱 / 学号 → {@link #creditDetailExposesNoPrivateField}</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号用 {@code p14} 前缀 + 本次运行唯一 TAG，不假设"库是空的"。
 * <p><b>清理顺序（外键）</b>：review → trade → message/conversation → product → user_credit → user。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CreditFlowTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 直接调服务层，用于验证"重算"本身的幂等与自愈（不需要业务动作触发） */
    @Autowired
    private CreditService creditService;

    @Value("${local.server.port}")
    private int port;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    private static final String TAG = "P14" + SUFFIX;

    /** 买家：发起会话与交易、对卖家评价 */
    private final String userA = "p14a" + SUFFIX;
    /** 卖家：发布商品、确认/开始/完成/取消交易、对买家评价 */
    private final String userB = "p14b" + Long.toString(SEED + 7717, 36);

    private String tokenA;
    private String tokenB;

    private Long childCategoryId;

    /** 交易①：走完 发起 → 确认 → 开始 → 完成（COMPLETED） */
    private Long completedTradeId;
    /** 交易②：进行中后取消（CANCELLED） */
    private Long cancelledTradeId;

    private Long userIdA;
    private Long userIdB;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册买家");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册卖家");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        assertNotNull(tokenA);
        assertNotNull(tokenB);
        userIdA = userId(userA);
        userIdB = userId(userB);

        childCategoryId = firstChildCategoryId();
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");

        // 交易①：COMPLETED
        Long product1 = createProductAsSeller(TAG + " 信誉用显示器", "150.00");
        prepareStatus(product1, "ON_SALE");
        Long conv1 = startConversation(tokenA, product1);
        completedTradeId = pushToCompleted(conv1, product1, tokenA, tokenB);
        assertEquals("COMPLETED", tradeStatusOf(completedTradeId), "交易①须已 COMPLETED");

        // 交易②：TRADING 后取消 → CANCELLED
        Long product2 = createProductAsSeller(TAG + " 信誉用键盘", "88.00");
        prepareStatus(product2, "ON_SALE");
        Long conv2 = startConversation(tokenA, product2);
        cancelledTradeId = pushToTrading(conv2, product2, tokenA, tokenB);
        assertEquals(HttpStatus.OK,
                post("/trades/" + cancelledTradeId + "/cancel", Map.of("reason", TAG + " 卖家临时有事"), tokenB)
                        .getStatusCode(), "取消交易②");
        assertEquals("CANCELLED", tradeStatusOf(cancelledTradeId), "交易②须已 CANCELLED");
    }

    // ------------------------------------------------------------------ ② 交易终态 → 统计字段

    @Test
    @Order(2)
    void creditStatsFollowTradeTerminalStates() {
        // 买家与卖家都参与了交易①（完成）与交易②（取消）
        for (Long uid : List.of(userIdA, userIdB)) {
            Map<?, ?> vo = creditOf(uid);
            assertEquals(1, intOf(vo.get("completedTrades")), "完成交易数应为 1（uid=" + uid + "）");
            assertEquals(1, intOf(vo.get("cancelledTrades")), "取消交易数应为 1（uid=" + uid + "）");
            // total_trades 口径：不含已取消 → 两笔交易里只有未取消那笔计入
            assertEquals(1, intOf(vo.get("totalTrades")), "累计交易数不含已取消，应为 1（uid=" + uid + "）");
            assertEquals(100, intOf(vo.get("creditScore")), "尚未收到评价 → 分数保持基准 100（uid=" + uid + "）");
            assertEquals(0, intOf(vo.get("receivedReviews")), "尚未收到评价（uid=" + uid + "）");
            assertNull(vo.get("averageRating"), "未收到评价时平均分应为 null（uid=" + uid + "）");
        }
    }

    // ------------------------------------------------------------------ ③ 评分 → 分数映射

    @Test
    @Order(3)
    void creditScoreDeltasByRating() {
        // 买家评卖家 1 星 → 卖家 100 - 2 = 98
        assertEquals(HttpStatus.OK,
                post("/reviews", reviewBody(completedTradeId, 1, TAG + " 迟到很久，体验差"), tokenA).getStatusCode(),
                "买家评价卖家");
        Map<?, ?> seller = creditOf(userIdB);
        assertEquals(98, intOf(seller.get("creditScore")), "1 星 = -2 → 100-2=98");
        assertEquals(1, intOf(seller.get("receivedReviews")), "收到 1 条评价");
        assertEquals(1, intOf(seller.get("totalRating")), "评分总和 = 1");
        assertEquals(1, intOf(seller.get("badReviews")), "1 星计入差评");
        assertEquals(0, intOf(seller.get("goodReviews")), "无好评");
        assertEquals(1.0, ((Number) seller.get("averageRating")).doubleValue(), 0.001, "平均分 = 1.0");

        // 卖家评买家 5 星 → 买家 100 + 2 = 102 → clamp 到 100（好评不能把分刷过满分）
        assertEquals(HttpStatus.OK,
                post("/reviews", reviewBody(completedTradeId, 5, TAG + " 爽快，好评"), tokenB).getStatusCode(),
                "卖家评价买家");
        Map<?, ?> buyer = creditOf(userIdA);
        assertEquals(100, intOf(buyer.get("creditScore")), "5 星 = +2，但基准已是满分 → clamp 100（不会刷到 102）");
        assertEquals(1, intOf(buyer.get("goodReviews")), "5 星计入好评");
        assertEquals(5.0, ((Number) buyer.get("averageRating")).doubleValue(), 0.001, "平均分 = 5.0");

        // 评价别人不影响自己的分数：买家的分数不会因为"自己发出 1 星评价"而变化
        assertEquals(100, intOf(creditOf(userIdA).get("creditScore")), "评价人不因自己发出的评价而改变分数");
    }

    // ------------------------------------------------------------------ ④ 好评修复扣分（+2 在有历史时才可见）

    @Test
    @Order(4)
    void goodReviewRepairsDeductionButNeverExceeds100() {
        // 卖家当前 98（上一用例的 1 星）。再造一笔 COMPLETED 交易，买家给 5 星 → 98 + 2 = 100
        Long product3 = createProductAsSeller(TAG + " 信誉用台灯", "60.00");
        prepareStatus(product3, "ON_SALE");
        Long conv3 = startConversation(tokenA, product3);
        Long trade3 = pushToCompleted(conv3, product3, tokenA, tokenB);
        assertEquals("COMPLETED", tradeStatusOf(trade3), "交易③须已 COMPLETED");

        assertEquals(HttpStatus.OK,
                post("/reviews", reviewBody(trade3, 5, TAG + " 这次很准时"), tokenA).getStatusCode(),
                "买家对卖家 5 星");

        Map<?, ?> seller = creditOf(userIdB);
        assertEquals(100, intOf(seller.get("creditScore")), "98 + 2 = 100（好评修复了此前的扣分）");
        assertEquals(2, intOf(seller.get("receivedReviews")), "共收到 2 条评价");
        assertEquals(6, intOf(seller.get("totalRating")), "评分总和 = 1 + 5 = 6");
        assertEquals(1, intOf(seller.get("goodReviews")), "好评 1 条");
        assertEquals(1, intOf(seller.get("badReviews")), "差评 1 条");
        assertEquals(3.0, ((Number) seller.get("averageRating")).doubleValue(), 0.001, "平均分 = 6/2 = 3.0");

        // 再给好评也不会超过 100
        creditService.recalculate(userIdB);
        assertEquals(100, creditScoreOf(userIdB), "分数上限为 100，重算后仍是 100");
    }

    // ------------------------------------------------------------------ ⑤ 全量重算：幂等 + 自愈

    @Test
    @Order(5)
    void recalculateIsIdempotentAndSelfHealing() {
        int correct = creditScoreOf(userIdB);
        assertTrue(correct > 0, "前置：卖家应已有可验证的分数");

        // 模拟漂移：绕过服务层直接把分数改坏（真实场景 = 并发 / 重试 / 历史数据补录造成的错误累加）
        jdbcTemplate.update("UPDATE user_credit SET credit_score = 55 WHERE user_id = ?", userIdB);
        assertEquals(55, creditScoreOf(userIdB), "漂移值已写入");

        // 重算一次 → 自愈（不读上一次的分数，只看事实表）
        creditService.recalculate(userIdB);
        assertEquals(correct, creditScoreOf(userIdB),
                "重算应自愈：从漂移值 55 回到按 review 事实表算出的 " + correct);

        // 再重算一次 → 结果恒定（幂等）
        creditService.recalculate(userIdB);
        assertEquals(correct, creditScoreOf(userIdB), "重复重算结果必须一致（幂等）");

        // 统计字段同样被重算覆盖（把 received_reviews 改坏后应恢复）
        int expectedReviews = intOf(creditOf(userIdB).get("receivedReviews"));
        jdbcTemplate.update("UPDATE user_credit SET received_reviews = 999 WHERE user_id = ?", userIdB);
        creditService.recalculate(userIdB);
        assertEquals(expectedReviews, intOf(creditOf(userIdB).get("receivedReviews")),
                "统计字段同样由事实表重算覆盖");
    }

    // ------------------------------------------------------------------ ⑥ 未登录

    @Test
    @Order(6)
    void creditDetailRequiresAuth() {
        assertEquals(HttpStatus.UNAUTHORIZED, get("/users/" + userIdB + "/credit", null).getStatusCode(),
                "未登录查信誉明细应 401");
    }

    // ------------------------------------------------------------------ ⑦ 用户不存在

    @Test
    @Order(7)
    void creditDetailForMissingUser() {
        ResponseEntity<Map> resp = get("/users/99999999/credit", tokenA);
        assertEquals(410, code(resp), "用户不存在应 410（业务码），实际：" + resp.getBody());
    }

    // ------------------------------------------------------------------ ⑧ 无写入入口 + 无隐私字段

    @Test
    @Order(8)
    void creditHasNoWriteEntry() {
        // 信誉分只能由后端计算：不存在任何 POST / PUT 入口
        ResponseEntity<Map> create = post("/users/" + userIdB + "/credit", Map.of("creditScore", 0), tokenA);
        assertNotEquals(HttpStatus.OK, create.getStatusCode(), "POST 信誉接口必须不可用（无写入入口）");
        ResponseEntity<Map> update = rest.exchange(url("/users/" + userIdB + "/credit"), HttpMethod.PUT,
                new HttpEntity<>(Map.of("creditScore", 0), headers(tokenA)), Map.class);
        assertNotEquals(HttpStatus.OK, update.getStatusCode(), "PUT 信誉接口必须不可用（无写入入口）");

        // 顺带证明"改资料也不能改信誉分"：PUT /users/{id} 是本人或管理员，但对他人是 403
        ResponseEntity<Map> hackOther = rest.exchange(url("/users/" + userIdB), HttpMethod.PUT,
                new HttpEntity<>(Map.of("nickname", "hacked"), headers(tokenA)), Map.class);
        assertEquals(HttpStatus.FORBIDDEN, hackOther.getStatusCode(), "改他人资料应 403");
    }

    @Test
    @Order(9)
    void creditDetailExposesNoPrivateField() {
        Map<?, ?> vo = creditOf(userIdB);
        // 只有 10 个统计 / 展示字段，绝不能带出隐私
        for (String forbidden : List.of("phone", "email", "studentNo", "student_no", "password", "realName")) {
            assertFalse(vo.containsKey(forbidden), "信誉明细不得包含隐私字段：" + forbidden);
        }
        assertEquals(userB + "_nick", vo.get("nickname"), "只应暴露昵称");
        assertTrue(vo.containsKey("creditScore") && vo.containsKey("averageRating")
                        && vo.containsKey("goodReviews") && vo.containsKey("badReviews")
                        && vo.containsKey("completedTrades"),
                "应包含分数与统计字段");
    }

    // ------------------------------------------------------------------ ⑩ 加分/扣分明细（2026-11-19，spapy 要求新增）

    /**
     * 信誉分变动明细：仅本人或管理员可查，内容 = 评价加减分（当前事实推导）+ credit_log 调分。
     *
     * <p>前置：Order(3) 已给卖家留下一条 1★（-2）、给买家留下一条 5★（+2）评价。
     */
    @Test
    @Order(10)
    void creditChangeLogsVisibleToSelfAndBlockedToOthers() {
        // 本人可查，且能看到自己那条评价的加减分
        ResponseEntity<Map> resp = get("/users/" + userIdA + "/credit-logs", tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "本人查自己的信誉明细应 200: " + resp.getBody());
        List<?> logs = asList(data(resp));
        assertEquals(1, logs.size(), "买家应有 1 条明细（5★ +2）");
        Map<?, ?> entry = asMap(logs.get(0));
        assertEquals("REVIEW", entry.get("source"), "来源应为交易评价");
        assertEquals("交易评价", entry.get("sourceLabel"));
        assertEquals(2, intOf(entry.get("delta")), "5★ = +2");
        assertEquals(5, intOf(entry.get("rating")), "评价星级随条目返回");
        assertNotNull(entry.get("createTime"), "明细必须带时间");

        // 卖家侧同样能查：1★(-2)（Order3）与 5★(+2)（Order4 修复用例）两条都要在，
        // 同一秒内创建的记录排序不假设先后（后端按 时间 desc + ID desc 兜底），只按内容断言
        ResponseEntity<Map> respB = get("/users/" + userIdB + "/credit-logs", tokenB);
        assertEquals(HttpStatus.OK, respB.getStatusCode());
        List<?> logsB = asList(data(respB));
        assertEquals(2, logsB.size(), "卖家应有 2 条评价明细");
        assertTrue(logsB.stream().anyMatch(l -> intOf(asMap(l).get("delta")) == -2
                && intOf(asMap(l).get("rating")) == 1), "应包含 1★ = -2 的条目");
        assertTrue(logsB.stream().anyMatch(l -> intOf(asMap(l).get("delta")) == 2
                && intOf(asMap(l).get("rating")) == 5), "应包含 5★ = +2 的条目");

        // 他人不可查 → 403；未登录 → 401
        assertEquals(403, code(get("/users/" + userIdA + "/credit-logs", tokenB)), "他人查信誉明细应 403");
        assertEquals(401, code(get("/users/" + userIdA + "/credit-logs", null)), "未登录查信誉明细应 401");

        // 不含隐私字段
        for (String forbidden : List.of("phone", "email", "studentNo", "password")) {
            assertFalse(entry.containsKey(forbidden), "信誉明细条目不得包含隐私字段：" + forbidden);
        }
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM review WHERE trade_id IN "
                + "(SELECT id FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p14%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p14%'))");
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p14%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p14%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p14%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p14%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p14%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p14%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p14%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p14%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p14%'");
    }

    // ------------------------------------------------------------------ 工具方法

    private Map<?, ?> creditOf(Long userId) {
        ResponseEntity<Map> resp = get("/users/" + userId + "/credit", tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "查信誉明细应成功：" + resp.getBody());
        return asMap(data(resp));
    }

    private int creditScoreOf(Long userId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT credit_score FROM user_credit WHERE user_id = ?", Integer.class, userId);
        assertNotNull(n, "应有 user_credit 记录");
        return n;
    }

    private int intOf(Object value) {
        assertNotNull(value, "字段不应为 null");
        return ((Number) value).intValue();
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

    private Long createProductAsSeller(String title, String price) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", childCategoryId);
        body.put("title", title);
        body.put("description", "P14 信誉集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenB);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    private Long startConversation(String token, Long productId) {
        ResponseEntity<Map> resp = post("/conversations", Map.of("productId", productId), token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发起会话应成功：" + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    private Long pushToCompleted(Long conversationId, Long productId, String buyerToken, String sellerToken) {
        ResponseEntity<Map> created = post("/trades", tradeBody(conversationId, productId), buyerToken);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功");
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, sellerToken).getStatusCode(), "确认");
        // 2026-11-18 迭代十：完成前置 = 买家模拟支付
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/pay", Map.of("payMethod", "WECHAT"), buyerToken).getStatusCode(), "支付");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/complete", null, buyerToken).getStatusCode(), "完成");
        return tradeId;
    }

    private Long pushToTrading(Long conversationId, Long productId, String buyerToken, String sellerToken) {
        ResponseEntity<Map> created = post("/trades", tradeBody(conversationId, productId), buyerToken);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功");
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, sellerToken).getStatusCode(), "确认");
        return tradeId;
    }

    private void prepareStatus(Long productId, String status) {
        jdbcTemplate.update("UPDATE product SET status = ? WHERE id = ?", status, productId);
    }

    private Map<String, Object> tradeBody(Long conversationId, Long productId) {
        Map<String, Object> body = new HashMap<>();
        body.put("conversationId", conversationId);
        body.put("productId", productId);
        body.put("remark", TAG + " 周末面交可以吗");
        return body;
    }

    private Map<String, Object> reviewBody(Long tradeId, int rating, String content) {
        Map<String, Object> body = new HashMap<>();
        body.put("tradeId", tradeId);
        body.put("rating", rating);
        body.put("content", content);
        return body;
    }

    private String tradeStatusOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT status FROM trade WHERE id = ?", String.class, tradeId);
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
