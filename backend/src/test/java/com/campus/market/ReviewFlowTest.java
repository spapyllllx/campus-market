package com.campus.market;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P13 交易评价 —— 集成测试（真实 HTTP 链路）。
 * <p>覆盖 P13 开工指令 §三(8) 点名的验收项：
 * <ol>
 *   <li><b>正常互评</b>：买家评、卖家评，各落一行 review（reviewee 由后端推导）→ {@link #reviewHappyPathAndCanReviewSequence}</li>
 *   <li><b>防重复评价</b>：同一人再评同笔交易 → 409（服务层预检 + 唯一键兜底）→ {@link #reviewDuplicationIsRejected}</li>
 *   <li><b>防伪造评价</b>：非参与方评 → 403（reviewee 后端推导后变成"非参与方"）→ {@link #reviewForNonParticipantIsForbidden}</li>
 *   <li><b>防未完成交易评价</b>：交易未 COMPLETED（进行中）→ 409 → {@link #reviewRequiresCompletedTrade}</li>
 *   <li><b>交易不存在</b> → 410 → {@link #reviewRequiresCompletedTrade}</li>
 *   <li><b>rating / content 越界</b>：rating 非 1~5、content > 500 → 400 → {@link #reviewParamValidation}</li>
 *   <li><b>未登录</b> → 401（创建 + 列表）→ {@link #reviewRequiresAuth}</li>
 *   <li><b>我的评价列表</b>：role(written/received) + rating 筛选、分页、恒受"我的"约束（第三方看不到）→ {@link #reviewListFilteringAndScoping}</li>
 *   <li><b>TradeVO 评价标记时序</b>：canReview / reviewedByMe / reviewedByPeer 评前评后正确切换 → {@link #reviewHappyPathAndCanReviewSequence}</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号用 {@code p13} 前缀，所有数据用本次运行唯一 TAG 收敛，不假设"库是空的"。
 * <p><b>清理顺序（外键）</b>：先删 {@code review}，再删 {@code trade}，再删 {@code message}/{@code conversation}，
 * 最后删 {@code product}/{@code user_credit}/{@code user}（review 对 trade/product/user 均无 CASCADE）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReviewFlowTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @org.springframework.beans.factory.annotation.Value("${local.server.port}")
    private int port;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    private static final String TAG = "P13" + SUFFIX;

    /** 买家（发起会话、发起交易、对卖家评价） */
    private final String userA = "p13a" + SUFFIX;
    /** 卖家（发布商品、确认/开始/完成交易、对买家评价） */
    private final String userB = "p13b" + Long.toString(SEED + 7717, 36);
    /** 第三方（非参与方，验证越权 403） */
    private final String userC = "p13c" + Long.toString(SEED + 3391, 36);

    private String tokenA;
    private String tokenB;
    private String tokenC;

    private Long childCategoryId;

    /** 主测商品：走完整条 发起 → 确认 → 开始 → 完成 链路，用于正常互评 + 标记时序 */
    private Long mainProductId;
    private Long mainConvId;
    private Long mainTradeId;

    /** 进行中（TRADING）交易：用于断言 canReview=false（未完成不得评价） */
    private Long inProgressProductId;
    private Long inProgressConvId;
    private Long inProgressTradeId;

    /** 参数校验专用商品：独立 COMPLETED 交易，买家尚未评过，用于 rating/content 越界 + 列表筛选 */
    private Long paramProductId;
    private Long paramConvId;
    private Long paramTradeId;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册买家");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册卖家");
        assertEquals(200, code(post("/auth/register", registerBody(userC), null)), "注册第三方");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        tokenC = login(userC, PASSWORD);
        assertNotNull(tokenA);
        assertNotNull(tokenB);
        assertNotNull(tokenC);

        childCategoryId = firstChildCategoryId();
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");

        // 主测商品：推到 COMPLETED
        mainProductId = createProductAsSeller(TAG + " 评价用显示器", "150.00");
        prepareStatus(mainProductId, "ON_SALE");
        mainConvId = startConversation(tokenA, mainProductId);
        mainTradeId = pushToCompleted(mainConvId, mainProductId, tokenA, tokenB);
        assertEquals("COMPLETED", tradeStatusOf(mainTradeId), "主测交易须已 COMPLETED");

        // 进行中商品：推到 TRADING（不完成），用于 canReview 负向
        inProgressProductId = createProductAsSeller(TAG + " 评价用键盘", "88.00");
        prepareStatus(inProgressProductId, "ON_SALE");
        inProgressConvId = startConversation(tokenA, inProgressProductId);
        inProgressTradeId = pushToTrading(inProgressConvId, inProgressProductId, tokenA, tokenB);
        assertEquals("TRADING", tradeStatusOf(inProgressTradeId), "进行中交易须保持 TRADING");

        // 参数校验专用商品：独立 COMPLETED，买家尚未评过
        paramProductId = createProductAsSeller(TAG + " 评价用台灯", "60.00");
        prepareStatus(paramProductId, "ON_SALE");
        paramConvId = startConversation(tokenA, paramProductId);
        paramTradeId = pushToCompleted(paramConvId, paramProductId, tokenA, tokenB);
        assertEquals("COMPLETED", tradeStatusOf(paramTradeId), "参数校验交易须已 COMPLETED");
        assertEquals(0, reviewCountOfTrade(paramTradeId), "参数校验交易初始应无评价");
    }

    // ------------------------------------------------------------------ ② 正常互评 + TradeVO 评价标记时序

    @Test
    @Order(2)
    void reviewHappyPathAndCanReviewSequence() {
        // 评前：买家视角 canReview=true、reviewedByMe=false、reviewedByPeer=false
        Map<?, ?> before = asMap(data(get("/trades/" + mainTradeId, tokenA)));
        assertEquals(Boolean.TRUE, before.get("canReview"), "COMPLETED 且未评 → canReview=true");
        assertEquals(Boolean.FALSE, before.get("reviewedByMe"), "买家尚未评价 → reviewedByMe=false");
        assertEquals(Boolean.FALSE, before.get("reviewedByPeer"), "卖家尚未评价 → reviewedByPeer=false");

        // 买家对卖家评价（5 星）
        Map<String, Object> buyerReview = new HashMap<>();
        buyerReview.put("tradeId", mainTradeId);
        buyerReview.put("rating", 5);
        buyerReview.put("content", TAG + " 东西很好，交易愉快");
        ResponseEntity<Map> respA = post("/reviews", buyerReview, tokenA);
        assertEquals(HttpStatus.OK, respA.getStatusCode(), "买家评价应成功：" + respA.getBody());
        Map<?, ?> voA = asMap(data(respA));
        assertEquals("written", voA.get("role"), "买家视角 role=written");
        assertEquals(userId(userA), ((Number) voA.get("reviewerId")).longValue(), "reviewer 应为当前用户（后端推导）");
        assertEquals(userId(userB), ((Number) voA.get("revieweeId")).longValue(), "reviewee 应为交易对端 seller（后端推导，前端传值被忽略）");
        assertEquals(userB + "_nick", voA.get("peerNickname"), "peerNickname 应为卖家昵称（对端）");
        assertEquals("P13" + SUFFIX + " 东西很好，交易愉快", voA.get("content"), "评价内容应原样回显");

        // 买家评后：reviewedByMe=true、canReview=false、reviewedByPeer 仍 false（卖家未评）
        Map<?, ?> afterBuyer = asMap(data(get("/trades/" + mainTradeId, tokenA)));
        assertEquals(Boolean.TRUE, afterBuyer.get("reviewedByMe"), "买家已评 → reviewedByMe=true");
        assertEquals(Boolean.FALSE, afterBuyer.get("canReview"), "已评过 → canReview=false");
        assertEquals(Boolean.FALSE, afterBuyer.get("reviewedByPeer"), "卖家尚未评 → reviewedByPeer=false");

        // 卖家对买家评价（4 星）
        Map<String, Object> sellerReview = new HashMap<>();
        sellerReview.put("tradeId", mainTradeId);
        sellerReview.put("rating", 4);
        ResponseEntity<Map> respB = post("/reviews", sellerReview, tokenB);
        assertEquals(HttpStatus.OK, respB.getStatusCode(), "卖家评价应成功：" + respB.getBody());
        Map<?, ?> voB = asMap(data(respB));
        assertEquals("written", voB.get("role"), "卖家视角 role=written");
        assertEquals(userId(userB), ((Number) voB.get("reviewerId")).longValue(), "reviewer 应为当前用户（卖家）");
        assertEquals(userId(userA), ((Number) voB.get("revieweeId")).longValue(), "reviewee 应为交易对端 buyer（后端推导）");

        // 双方都评后：买家视角 reviewedByPeer=true
        Map<?, ?> afterBoth = asMap(data(get("/trades/" + mainTradeId, tokenA)));
        assertEquals(Boolean.TRUE, afterBoth.get("reviewedByPeer"), "卖家已评 → 买家视角 reviewedByPeer=true");
        assertEquals(Boolean.TRUE, afterBoth.get("reviewedByMe"), "买家已评 → reviewedByMe=true");
        assertEquals(Boolean.FALSE, afterBoth.get("canReview"), "双方已评 → canReview=false");

        assertEquals(2, reviewCountOfTrade(mainTradeId), "主测交易应落两行 review（买卖双方各一）");
    }

    // ------------------------------------------------------------------ ③ 防重复评价

    @Test
    @Order(3)
    void reviewDuplicationIsRejected() {
        Map<String, Object> body = new HashMap<>();
        body.put("tradeId", mainTradeId);
        body.put("rating", 3);
        // 买家再评 → 409
        assertEquals(HttpStatus.CONFLICT, post("/reviews", body, tokenA).getStatusCode(), "买家重复评价应 409");
        // 卖家再评 → 409
        assertEquals(HttpStatus.CONFLICT, post("/reviews", body, tokenB).getStatusCode(), "卖家重复评价应 409");
        assertEquals(2, reviewCountOfTrade(mainTradeId), "重复评价不应新增行，仍只有 2 行");
    }

    // ------------------------------------------------------------------ ④ 防伪造（非参与方）

    @Test
    @Order(4)
    void reviewForNonParticipantIsForbidden() {
        Map<String, Object> body = new HashMap<>();
        body.put("tradeId", mainTradeId);
        body.put("rating", 5);
        // 第三方即使伪造 revieweeId 也无效：服务端推导后发现其非参与方 → 403
        body.put("revieweeId", userId(userA));
        assertEquals(HttpStatus.FORBIDDEN, post("/reviews", body, tokenC).getStatusCode(),
                "非参与方评价应 403（防伪造）");
        assertEquals(0, reviewCountOfUser(userId(userC)), "第三方不应产生任何评价行");
    }

    // ------------------------------------------------------------------ ⑤ 防未完成交易评价 + 交易不存在

    @Test
    @Order(5)
    void reviewRequiresCompletedTrade() {
        // 进行中（TRADING）交易 → 409（比 isFinished() 更严：只认 COMPLETED）
        Map<String, Object> inProg = new HashMap<>();
        inProg.put("tradeId", inProgressTradeId);
        inProg.put("rating", 5);
        assertEquals(HttpStatus.CONFLICT, post("/reviews", inProg, tokenA).getStatusCode(),
                "进行中交易评价应 409（仅 COMPLETED 可评）");
        assertEquals(0, reviewCountOfTrade(inProgressTradeId), "进行中交易不应产生评价");

        // 交易不存在 → 410
        Map<String, Object> gone = new HashMap<>();
        gone.put("tradeId", 99999999L);
        gone.put("rating", 5);
        assertEquals(HttpStatus.GONE, post("/reviews", gone, tokenA).getStatusCode(), "交易不存在应 410");
    }

    // ------------------------------------------------------------------ ⑥ 参数校验（rating / content / 缺参）

    @Test
    @Order(6)
    void reviewParamValidation() {
        // rating 越界：0 / 6 → 400
        assertEquals(HttpStatus.BAD_REQUEST, post("/reviews", reviewBody(paramTradeId, 0, "x"), tokenA).getStatusCode(),
                "rating=0 应 400");
        assertEquals(HttpStatus.BAD_REQUEST, post("/reviews", reviewBody(paramTradeId, 6, "x"), tokenA).getStatusCode(),
                "rating=6 应 400");
        // content 超 500 字 → 400（不静默截断）
        assertEquals(HttpStatus.BAD_REQUEST,
                post("/reviews", reviewBody(paramTradeId, 3, "x".repeat(501)), tokenA).getStatusCode(),
                "content 超 500 字应 400");
        // 缺 tradeId → 400
        Map<String, Object> noTrade = new HashMap<>();
        noTrade.put("rating", 5);
        assertEquals(HttpStatus.BAD_REQUEST, post("/reviews", noTrade, tokenA).getStatusCode(), "缺 tradeId 应 400");
        // 越界参数不得落库
        assertEquals(0, reviewCountOfTrade(paramTradeId), "参数校验失败不应产生评价行");

        // 合法评价：买家给 paramTrade 3 星（用于后续列表筛选）
        ResponseEntity<Map> ok = post("/reviews", reviewBody(paramTradeId, 3, TAG + " 参数校验专用评价"), tokenA);
        assertEquals(HttpStatus.OK, ok.getStatusCode(), "合法评价应成功：" + ok.getBody());
        assertEquals(1, reviewCountOfTrade(paramTradeId), "paramTrade 此时应恰有 1 行评价");
    }

    // ------------------------------------------------------------------ ⑦ 未登录 401

    @Test
    @Order(7)
    void reviewRequiresAuth() {
        Map<String, Object> body = new HashMap<>();
        body.put("tradeId", mainTradeId);
        body.put("rating", 5);
        assertEquals(HttpStatus.UNAUTHORIZED, post("/reviews", body, null).getStatusCode(), "匿名创建评价应 401");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/reviews", null).getStatusCode(), "匿名查看评价列表应 401");
    }

    // ------------------------------------------------------------------ ⑧ 我的评价列表：role/rating 筛选、分页、越界隔离

    @Test
    @Order(8)
    void reviewListFilteringAndScoping() {
        // 买家视角：我发表的 2 条（mainTrade 5★ + paramTrade 3★）
        List<?> written = recordsOf(get("/reviews?pageSize=100&role=written", tokenA));
        assertEquals(2, written.size(), "买家发表的应恰有 2 条");
        assertTrue(written.stream().allMatch(r -> "written".equals(((Map<?, ?>) r).get("role"))),
                "role=written 结果必须全是我发表的");

        // rating 筛选（叠加 role=written）
        List<?> only5 = recordsOf(get("/reviews?pageSize=100&role=written&rating=5", tokenA));
        assertEquals(1, only5.size(), "rating=5 仅 1 条");
        assertEquals(5, ((Number) ((Map<?, ?>) only5.get(0)).get("rating")).intValue(), "rating=5 命中 mainTrade 评价");
        List<?> only3 = recordsOf(get("/reviews?pageSize=100&role=written&rating=3", tokenA));
        assertEquals(1, only3.size(), "rating=3 仅 1 条");
        assertEquals(3, ((Number) ((Map<?, ?>) only3.get(0)).get("rating")).intValue(), "rating=3 命中 paramTrade 评价");

        // 非法 rating → 400
        assertEquals(HttpStatus.BAD_REQUEST, get("/reviews?role=written&rating=9", tokenA).getStatusCode(),
                "rating 非法值应 400");
        // 非法 role → 400
        assertEquals(HttpStatus.BAD_REQUEST, get("/reviews?role=whatever", tokenA).getStatusCode(),
                "role 非法值应 400");

        // 买家视角：我收到的 1 条（卖家对 mainTrade 的 4★ 评价，reviewee=买家）
        List<?> received = recordsOf(get("/reviews?pageSize=100&role=received", tokenA));
        assertEquals(1, received.size(), "买家收到的应恰有 1 条");
        assertEquals("received", ((Map<?, ?>) received.get(0)).get("role"), "role=received");
        assertEquals(4, ((Number) ((Map<?, ?>) received.get(0)).get("rating")).intValue(), "收到的是卖家 4★ 评价");

        // 卖家视角：我发表的 1 条（对 mainTrade 的 4★）；我收到的是买家对 mainTrade(5★) + paramTrade(3★) 两条
        assertEquals(1, recordsOf(get("/reviews?pageSize=100&role=written", tokenB)).size(), "卖家发表的应 1 条");
        assertEquals(2, recordsOf(get("/reviews?pageSize=100&role=received", tokenB)).size(),
                "卖家收到的应 2 条（买家分别评了 mainTrade 5★ 与 paramTrade 3★）");

        // 分页：pageSize=1 → 两页各 1 条（排序 create_time DESC, id DESC）
        List<?> page1 = recordsOf(get("/reviews?pageSize=1&pageNum=1&role=written", tokenA));
        List<?> page2 = recordsOf(get("/reviews?pageSize=1&pageNum=2&role=written", tokenA));
        assertEquals(1, page1.size(), "第一页应 1 条");
        assertEquals(1, page2.size(), "第二页应 1 条");
        assertTrue(!((Number) ((Map<?, ?>) page1.get(0)).get("id")).equals(
                (Number) ((Map<?, ?>) page2.get(0)).get("id")), "两页不应是同一行");

        // 越界隔离：第三方看不到任何评价（恒受"我的"约束）
        List<?> thirdList = recordsOf(get("/reviews?pageSize=100", tokenC));
        assertTrue(thirdList.isEmpty(), "第三方评价列表必须为空（不得越界看他人评价）");
        assertEquals(0, ((Number) asMap(data(get("/reviews?pageSize=1&pageNum=1", tokenC))).get("total")).intValue(),
                "第三方 total 应为 0");
    }

    // ------------------------------------------------------------------ ⑨ 进行中交易的 canReview 负向

    @Test
    @Order(9)
    void inProgressTradeHasNoReviewButton() {
        Map<?, ?> vo = asMap(data(get("/trades/" + inProgressTradeId, tokenA)));
        assertEquals(Boolean.FALSE, vo.get("canReview"), "进行中交易 → canReview=false");
        assertEquals(Boolean.FALSE, vo.get("reviewedByMe"), "进行中交易 reviewedByMe=false");
        assertEquals(Boolean.FALSE, vo.get("reviewedByPeer"), "进行中交易 reviewedByPeer=false");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // 先删 review（对 trade/product/user 无 CASCADE）
        jdbcTemplate.update("DELETE FROM review WHERE trade_id IN "
                + "(SELECT id FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13%'))");
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p13%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p13%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p13%'");
    }

    // ------------------------------------------------------------------ 工具方法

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
        body.put("description", "P13 评价集成测试用商品");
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

    /** 发起 → 确认 → 开始 → 完成，返回交易 id（推到 COMPLETED） */
    private Long pushToCompleted(Long conversationId, Long productId, String buyerToken, String sellerToken) {
        ResponseEntity<Map> created = post("/trades", tradeBody(conversationId, productId), buyerToken);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功");
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, sellerToken).getStatusCode(), "确认");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/start", null, sellerToken).getStatusCode(), "开始");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/complete", null, buyerToken).getStatusCode(), "完成");
        return tradeId;
    }

    /** 发起 → 确认 → 开始，返回交易 id（停在 TRADING，不完成） */
    private Long pushToTrading(Long conversationId, Long productId, String buyerToken, String sellerToken) {
        ResponseEntity<Map> created = post("/trades", tradeBody(conversationId, productId), buyerToken);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功");
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, sellerToken).getStatusCode(), "确认");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/start", null, sellerToken).getStatusCode(), "开始");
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

    private int reviewCountOfTrade(Long tradeId) {
        Integer n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM review WHERE trade_id = ?", Integer.class, tradeId);
        return n == null ? 0 : n;
    }

    private int reviewCountOfUser(Long userId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review WHERE reviewer_id = ? OR reviewee_id = ?", Integer.class, userId, userId);
        return n == null ? 0 : n;
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, username);
    }

    private List<?> recordsOf(ResponseEntity<Map> resp) {
        return asList(asMap(data(resp)).get("records"));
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
