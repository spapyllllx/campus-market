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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P11 交易申请与交易状态流转 —— 集成测试（真实 HTTP 链路）。
 *
 * <p>覆盖 P11 启动指令 §八交付要求点名的验收项：
 * <ol>
 *   <li><b>发起成功且 trade 落 PENDING</b> → {@link #createTradeHappyPathAndSnapshot}</li>
 *   <li><b>商品 ON_SALE 之外发起 → 409</b>、<b>已有 active 交易再发起 → 409</b>、会话前置校验（不一致 409 / 不存在 410）；
 *       → {@link #createTradeIsGuarded}</li>
 *   <li><b>非参与者 403</b>、非买家发起 403、非卖家执行卖家动作 403 → {@link #createTradeIsGuarded} / {@link #sellerActionsAndCompletion}</li>
 *   <li><b>卖家确认 accept → ACCEPTED 且商品同事务 TRADING</b>、<b>start → TRADING</b>、
 *       <b>complete → COMPLETED 且商品同事务 SOLD</b> → {@link #sellerActionsAndCompletion}</li>
 *   <li><b>状态非法流转（含终态再流转）→ 409</b> → {@link #sellerActionsAndCompletion}</li>
 *   <li><b>cancel → CANCELLED</b>；交易中取消时商品回退 ON_SALE（P11-D2 新增的回退边）
 *       → {@link #cancelFlowAndTradingToOnSaleRollback}</li>
 *   <li><b>我的交易列表（买/卖双向 + role/status/productId 筛选 + 参数校验）</b>、
 *       <b>详情越权 403 / 不存在 410 / 未登录 401</b> → {@link #listDetailAndAccessControl}</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号用 {@code p11t} 前缀，所有断言都用本次运行唯一的 TAG 收敛，不假设"库是空的"。
 * 清理：@AfterAll 按外键顺序物理删除本类产生的交易 / 消息 / 会话 / 商品 / 信誉 / 用户。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TradeFlowTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @org.springframework.beans.factory.annotation.Value("${local.server.port}")
    private int port;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    private static final String TAG = "P11T" + SUFFIX;

    /** 买家（发起会话、发起交易） */
    private final String userA = "p11t" + SUFFIX;
    /** 卖家（发布商品、确认交易） */
    private final String userB = "p11t" + Long.toString(SEED + 7717, 36);
    /** 第三方（非参与方，验证越权 403） */
    private final String userC = "p11t" + Long.toString(SEED + 3391, 36);

    private String tokenA;
    private String tokenB;
    private String tokenC;

    private Long childCategoryId;

    /** 主测商品：走完整条 发起 → 确认 → 开始 → 完成 链路 */
    private Long mainProductId;
    private Long mainConvId;
    private Long mainTradeId;

    /** 取消链路专用商品：验证"交易中取消 → 商品回到在售"（TRADING → ON_SALE） */
    private Long cancelProductId;
    private Long cancelConvId;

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

        // 卖家发一件在售商品 + 买家先建会话（交易必须挂在已存在的会话上）
        mainProductId = createProductAsSeller(TAG + " 交易用显示器", "150.00");
        prepareStatus(mainProductId, "ON_SALE");
        mainConvId = startConversation(tokenA, mainProductId);

        cancelProductId = createProductAsSeller(TAG + " 交易用台灯", "60.00");
        prepareStatus(cancelProductId, "ON_SALE");
        cancelConvId = startConversation(tokenA, cancelProductId);
    }

    // ------------------------------------------------------------------ ② 发起交易（成功 + 快照）

    @Test
    @Order(2)
    void createTradeHappyPathAndSnapshot() {
        ResponseEntity<Map> resp = post("/trades", tradeBody(mainConvId, mainProductId), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发起交易应成功：" + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        mainTradeId = ((Number) vo.get("id")).longValue();

        assertEquals("PENDING", vo.get("status"), "发起后交易状态应为 PENDING");
        assertEquals("待确认", vo.get("statusLabel"), "状态中文应由后端给出（前端不翻译枚举）");
        assertEquals(userId(userA), ((Number) vo.get("buyerId")).longValue(), "买家 = 会话发起方（后端推导）");
        assertEquals(userId(userB), ((Number) vo.get("sellerId")).longValue(), "卖家 = 会话记录的商品发布者（后端推导）");
        assertEquals(userId(userB), ((Number) vo.get("peerId")).longValue(), "买家视角对端是卖家");
        assertEquals("initiated", vo.get("role"), "买家视角 role 应为 initiated");
        assertNotNull(vo.get("tradeNo"), "交易编号应生成");
        assertTrue(String.valueOf(vo.get("tradeNo")).length() <= 32, "交易编号不得超过列宽 32");
        assertEquals(0, new BigDecimal("150.00").compareTo(new BigDecimal(String.valueOf(vo.get("price")))),
                "成交价 = 发起时商品价快照");

        // 买家此刻还不能做任何流转（按钮态由后端给）：只能等待卖家
        assertEquals(Boolean.TRUE, vo.get("canCancel"), "未进终态时可取消");
        assertEquals(Boolean.FALSE, vo.get("canAccept"), "买家不能确认");
        assertEquals(Boolean.FALSE, vo.get("canStart"), "买家不能开始交易");
        assertEquals(Boolean.FALSE, vo.get("canComplete"), "PENDING 不能完成");

        // 库里落了一行 PENDING，且**商品状态没被改动**（发起交易不占用商品状态位）
        assertEquals("PENDING", tradeStatusOf(mainTradeId), "trade 行应为 PENDING");
        assertEquals("ON_SALE", productStatusOf(mainProductId), "发起交易不得改动商品状态");

        // 参数 E 的快照语义：卖家之后改价，本笔交易价格不受影响
        jdbcTemplate.update("UPDATE product SET price = ? WHERE id = ?", new BigDecimal("999.00"), mainProductId);
        Map<?, ?> reread = asMap(data(get("/trades/" + mainTradeId, tokenA)));
        assertEquals(0, new BigDecimal("150.00").compareTo(new BigDecimal(String.valueOf(reread.get("price")))),
                "改价不影响已产生交易的成交价快照");
    }

    // ------------------------------------------------------------------ ③ 发起的硬校验

    @Test
    @Order(3)
    void createTradeIsGuarded() {
        // 非买家发起：卖家自己发起 → 403（seller 不是会话 buyer）
        assertEquals(HttpStatus.FORBIDDEN, post("/trades", tradeBody(mainConvId, mainProductId), tokenB).getStatusCode(),
                "非买家不得发起交易（403）");
        // 第三方 → 403
        assertEquals(HttpStatus.FORBIDDEN, post("/trades", tradeBody(mainConvId, mainProductId), tokenC).getStatusCode(),
                "非会话参与方发起交易应 403");

        // 会话与商品不一致 → 409（双参数交叉校验）
        assertEquals(HttpStatus.CONFLICT, post("/trades", tradeBody(mainConvId, cancelProductId), tokenA).getStatusCode(),
                "请求商品与会话不一致应 409");
        // 会话不存在 → 410
        assertEquals(HttpStatus.GONE, post("/trades", tradeBody(99999999L, mainProductId), tokenA).getStatusCode(),
                "会话不存在应 410");
        // 缺参数 → 400
        assertEquals(HttpStatus.BAD_REQUEST, post("/trades", Map.of("productId", mainProductId), tokenA).getStatusCode(),
                "缺 conversationId 应 400");
        assertEquals(HttpStatus.BAD_REQUEST, post("/trades", Map.of("conversationId", mainConvId), tokenA).getStatusCode(),
                "缺 productId 应 400");
        // 留言超长 → 400
        Map<String, Object> tooLong = tradeBody(mainConvId, mainProductId);
        tooLong.put("remark", "x".repeat(256));
        assertEquals(HttpStatus.BAD_REQUEST, post("/trades", tooLong, tokenA).getStatusCode(), "留言超 255 字应 400");
        // 未登录 → 401
        assertEquals(HttpStatus.UNAUTHORIZED, post("/trades", tradeBody(mainConvId, mainProductId), null).getStatusCode(),
                "匿名发起交易应 401");

        // 已有 active 交易 → 409（主测商品已有一笔 PENDING）
        assertEquals(HttpStatus.CONFLICT, post("/trades", tradeBody(mainConvId, mainProductId), tokenA).getStatusCode(),
                "同一商品已有进行中交易应 409");
        assertEquals(1, tradeCountOfProduct(mainProductId), "库里仍应只有 1 笔该商品的交易");

        // 商品非 ON_SALE → 409：另造一件商品，先建会话再改状态（会话本身要求商品公开，故顺序如此）
        Long draft = createProductAsSeller(TAG + " 会被下架的商品", "30.00");
        prepareStatus(draft, "ON_SALE");
        Long conv = startConversation(tokenA, draft);
        prepareStatus(draft, "OFF_SHELF");
        assertEquals(HttpStatus.CONFLICT, post("/trades", tradeBody(conv, draft), tokenA).getStatusCode(),
                "商品非在售时发起交易应 409");

        // 商品已被（逻辑）删除 → 410：会话还在，但商品读不到（selectByIdForUpdate 显式带 deleted = 0）
        Long gone = createProductAsSeller(TAG + " 将被删除的商品", "20.00");
        prepareStatus(gone, "ON_SALE");
        Long goneConv = startConversation(tokenA, gone);
        jdbcTemplate.update("UPDATE product SET deleted = 1 WHERE id = ?", gone);
        assertEquals(HttpStatus.GONE, post("/trades", tradeBody(goneConv, gone), tokenA).getStatusCode(),
                "商品已被删除时发起交易应 410");
    }

    // ------------------------------------------------------------------ ④ 卖家动作 + 完成 + 终态

    @Test
    @Order(4)
    void sellerActionsAndCompletion() {
        // 买家 / 第三方都不能执行卖家动作
        assertEquals(HttpStatus.FORBIDDEN, post("/trades/" + mainTradeId + "/accept", null, tokenA).getStatusCode(),
                "买家不得确认交易（403）");
        assertEquals(HttpStatus.FORBIDDEN, post("/trades/" + mainTradeId + "/accept", null, tokenC).getStatusCode(),
                "非参与方不得确认交易（403）");

        // 卖家确认：PENDING → ACCEPTED，且商品同事务 ON_SALE → TRADING
        ResponseEntity<Map> accept = post("/trades/" + mainTradeId + "/accept", null, tokenB);
        assertEquals(HttpStatus.OK, accept.getStatusCode(), "卖家确认应成功：" + accept.getBody());
        assertEquals("ACCEPTED", asMap(data(accept)).get("status"), "确认后交易状态应为 ACCEPTED");
        assertEquals("ACCEPTED", tradeStatusOf(mainTradeId), "库中交易状态应为 ACCEPTED");
        assertEquals("TRADING", productStatusOf(mainProductId), "确认后商品必须离开在售、进入交易中（ON_SALE → TRADING）");
        assertNotNull(acceptTimeOf(mainTradeId), "accept_time 应落库");

        // 重复确认 → 409（状态非法流转）
        assertEquals(HttpStatus.CONFLICT, post("/trades/" + mainTradeId + "/accept", null, tokenB).getStatusCode(),
                "对 ACCEPTED 再 accept 应 409");

        // 商品已离开 ON_SALE → 该商品的新交易应被 409 拦下（状态校验这一道保险）
        assertEquals(HttpStatus.CONFLICT, post("/trades", tradeBody(mainConvId, mainProductId), tokenA).getStatusCode(),
                "商品已进入交易中，不得再发起交易（409）");

        // 进入交易：ACCEPTED → TRADING（仅卖家）
        assertEquals(HttpStatus.FORBIDDEN, post("/trades/" + mainTradeId + "/start", null, tokenA).getStatusCode(),
                "买家不得执行 start（403）");
        ResponseEntity<Map> start = post("/trades/" + mainTradeId + "/start", null, tokenB);
        assertEquals(HttpStatus.OK, start.getStatusCode(), "卖家开始交易应成功：" + start.getBody());
        assertEquals("TRADING", asMap(data(start)).get("status"), "开始后交易状态应为 TRADING");
        assertEquals(Boolean.TRUE, asMap(data(start)).get("canComplete"), "TRADING 下任一方可完成");

        // 完成：TRADING → COMPLETED，且商品同事务 TRADING → SOLD（买卖任一方）
        ResponseEntity<Map> complete = post("/trades/" + mainTradeId + "/complete", null, tokenA);
        assertEquals(HttpStatus.OK, complete.getStatusCode(), "买家（任一方）完成交易应成功：" + complete.getBody());
        assertEquals("COMPLETED", asMap(data(complete)).get("status"), "完成后交易状态应为 COMPLETED");
        assertEquals("COMPLETED", tradeStatusOf(mainTradeId), "库中交易状态应为 COMPLETED");
        assertEquals("SOLD", productStatusOf(mainProductId), "交易完成必须同事务把商品置 SOLD");
        assertNotNull(completeTimeOf(mainTradeId), "complete_time 应落库");
        assertEquals(Boolean.FALSE, asMap(data(complete)).get("canCancel"), "终态不可取消");
        assertEquals(Boolean.FALSE, asMap(data(complete)).get("canComplete"), "终态不可再完成");

        // 终态拒绝任何后续流转
        assertEquals(HttpStatus.CONFLICT, post("/trades/" + mainTradeId + "/complete", null, tokenA).getStatusCode(),
                "对 COMPLETED 再 complete 应 409");
        assertEquals(HttpStatus.CONFLICT, post("/trades/" + mainTradeId + "/accept", null, tokenB).getStatusCode(),
                "对 COMPLETED 再 accept 应 409");
        assertEquals(HttpStatus.CONFLICT, post("/trades/" + mainTradeId + "/cancel", null, tokenA).getStatusCode(),
                "对 COMPLETED 再 cancel 应 409");

        // 商品已 SOLD：不得再发起交易（总指令第四十三条）
        assertEquals(HttpStatus.CONFLICT, post("/trades", tradeBody(mainConvId, mainProductId), tokenA).getStatusCode(),
                "已售出商品不得再次发起交易（409）");
    }

    // ------------------------------------------------------------------ ⑤ 取消链路 + TRADING → ON_SALE 回退

    @Test
    @Order(5)
    void cancelFlowAndTradingToOnSaleRollback() {
        // 发起 → 取消（PENDING 态，商品仍在售，不应被改动）
        ResponseEntity<Map> created = post("/trades", tradeBody(cancelConvId, cancelProductId), tokenA);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "第二件商品发起交易应成功");
        Long tradeId = ((Number) asMap(data(created)).get("id")).longValue();

        // 第三方取消 → 403
        assertEquals(HttpStatus.FORBIDDEN, post("/trades/" + tradeId + "/cancel", null, tokenC).getStatusCode(),
                "非参与方取消交易应 403");

        ResponseEntity<Map> cancelled = post("/trades/" + tradeId + "/cancel", Map.of("reason", TAG + " 临时不想买了"),
                tokenA);
        assertEquals(HttpStatus.OK, cancelled.getStatusCode(), "买家取消应成功：" + cancelled.getBody());
        assertEquals("CANCELLED", asMap(data(cancelled)).get("status"), "取消后状态应为 CANCELLED");
        assertEquals("ON_SALE", productStatusOf(cancelProductId), "PENDING 态取消不应改动商品状态");
        assertEquals(TAG + " 临时不想买了", cancelReasonOf(tradeId), "取消原因应落库");
        assertNotNull(cancelTimeOf(tradeId), "cancel_time 应落库");

        // 取消后商品仍在售 → 允许重新发起（不该被"历史已取消的交易"永久阻断）
        ResponseEntity<Map> again = post("/trades", tradeBody(cancelConvId, cancelProductId), tokenA);
        assertEquals(HttpStatus.OK, again.getStatusCode(), "取消后应允许重新发起交易：" + again.getBody());
        Long tradeId2 = ((Number) asMap(data(again)).get("id")).longValue();
        assertNotEquals(tradeId, tradeId2, "重新发起应是一笔新交易");

        // 推进到「交易中」，再取消 → 商品必须回退到在售（P11-D2 新增的 TRADING → ON_SALE 回退边）
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId2 + "/accept", null, tokenB).getStatusCode());
        assertEquals("TRADING", productStatusOf(cancelProductId), "确认后商品应为交易中");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId2 + "/start", null, tokenB).getStatusCode());
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId2 + "/cancel", null, tokenB).getStatusCode(),
                "卖家在交易中取消应成功");
        assertEquals("CANCELLED", tradeStatusOf(tradeId2), "取消后状态应为 CANCELLED");
        assertEquals("ON_SALE", productStatusOf(cancelProductId),
                "交易中取消后商品必须回到在售（否则会永久卡在 TRADING 无法再出售）");
    }

    // ------------------------------------------------------------------ ⑥ 列表 / 详情 / 越权

    @Test
    @Order(6)
    void listDetailAndAccessControl() {
        // 双向：买家与卖家都能看到这笔交易
        assertTrue(containsTrade(recordsOf(get("/trades?pageSize=100", tokenA)), mainTradeId), "买家列表应含该交易");
        assertTrue(containsTrade(recordsOf(get("/trades?pageSize=100", tokenB)), mainTradeId), "卖家列表应含该交易");
        // 第三方看不到别人的交易
        assertTrue(recordsOf(get("/trades?pageSize=100", tokenC)).stream().noneMatch(r ->
                mainTradeId.equals(((Number) ((Map<?, ?>) r).get("id")).longValue())), "第三方列表不得含他人交易");

        // role 筛选
        List<?> initiated = recordsOf(get("/trades?pageSize=100&role=initiated", tokenA));
        assertTrue(initiated.stream().allMatch(r -> "initiated".equals(((Map<?, ?>) r).get("role"))),
                "role=initiated 的结果应全是我发起的");
        List<?> receivedB = recordsOf(get("/trades?pageSize=100&role=received", tokenB));
        assertTrue(receivedB.stream().allMatch(r -> "received".equals(((Map<?, ?>) r).get("role"))),
                "role=received 的结果应全是我收到的");
        // status 筛选
        List<?> completed = recordsOf(get("/trades?pageSize=100&status=COMPLETED", tokenA));
        assertTrue(completed.stream().allMatch(r -> "COMPLETED".equals(((Map<?, ?>) r).get("status"))),
                "status=COMPLETED 的结果应全是已完成");
        assertTrue(containsTrade(completed, mainTradeId), "已完成列表应含主测交易");
        // productId 筛选
        List<?> ofProduct = recordsOf(get("/trades?pageSize=100&productId=" + cancelProductId, tokenA));
        assertTrue(ofProduct.size() >= 2, "该商品名下应有 2 笔交易（一笔已取消、一笔交易中取消）");
        assertTrue(ofProduct.stream().allMatch(r -> cancelProductId.equals(((Number) ((Map<?, ?>) r).get("productId")).longValue())),
                "productId 筛选应只返回该商品的交易");

        // 参数非法 → 400（不静默忽略）
        assertEquals(HttpStatus.BAD_REQUEST, get("/trades?role=whatever", tokenA).getStatusCode(),
                "role 非法值应 400");
        assertEquals(HttpStatus.BAD_REQUEST, get("/trades?status=NOT_A_STATUS", tokenA).getStatusCode(),
                "status 非法值应 400");

        // 详情越权 / 不存在 / 未登录
        assertEquals(HttpStatus.FORBIDDEN, get("/trades/" + mainTradeId, tokenC).getStatusCode(),
                "非参与方看交易详情应 403");
        assertEquals(HttpStatus.GONE, get("/trades/99999999", tokenA).getStatusCode(), "交易不存在应 410");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/trades", null).getStatusCode(), "匿名查我的交易应 401");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/trades/" + mainTradeId, null).getStatusCode(),
                "匿名看交易详情应 401");
        assertEquals(HttpStatus.UNAUTHORIZED, post("/trades/" + mainTradeId + "/accept", null, null).getStatusCode(),
                "匿名执行流转应 401");

        // 详情本身：卖家视角 role=received、canCancel=false（已终态）
        Map<?, ?> detailForB = asMap(data(get("/trades/" + mainTradeId, tokenB)));
        assertEquals("received", detailForB.get("role"), "卖家视角 role 应为 received");
        assertEquals(Boolean.FALSE, detailForB.get("canCancel"), "终态不可取消");
        assertEquals(Boolean.FALSE, detailForB.get("canAccept"), "终态不可确认");
        assertNull(detailForB.get("cancelReason"), "未取消的交易 cancelReason 应为空");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p11t%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p11t%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p11t%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p11t%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p11t%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p11t%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p11t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p11t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p11t%'");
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
        body.put("description", "P11 交易集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenB);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    /** 按商品发起或获取会话（幂等），返回会话 id */
    private Long startConversation(String token, Long productId) {
        ResponseEntity<Map> resp = post("/conversations", Map.of("productId", productId), token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发起会话应成功：" + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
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

    private String tradeStatusOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT status FROM trade WHERE id = ?", String.class, tradeId);
    }

    private String productStatusOf(Long productId) {
        return jdbcTemplate.queryForObject("SELECT status FROM product WHERE id = ?", String.class, productId);
    }

    private Object acceptTimeOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT accept_time FROM trade WHERE id = ?", Object.class, tradeId);
    }

    private Object completeTimeOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT complete_time FROM trade WHERE id = ?", Object.class, tradeId);
    }

    private Object cancelTimeOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT cancel_time FROM trade WHERE id = ?", Object.class, tradeId);
    }

    private String cancelReasonOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT cancel_reason FROM trade WHERE id = ?", String.class, tradeId);
    }

    private int tradeCountOfProduct(Long productId) {
        Integer n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trade WHERE product_id = ?", Integer.class, productId);
        return n == null ? 0 : n;
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, username);
    }

    private List<?> recordsOf(ResponseEntity<Map> resp) {
        return asList(asMap(data(resp)).get("records"));
    }

    private boolean containsTrade(List<?> records, Long id) {
        return records.stream().anyMatch(r -> id.equals(((Number) ((Map<?, ?>) r).get("id")).longValue()));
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
