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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P10 平台内沟通 —— 集成测试（真实 HTTP 链路）。
 *
 * <p>覆盖 P10 启动指令 §八交付要求点名的验收项：
 * <ol>
 *   <li><b>会话幂等</b> → {@link #conversationStartIsIdempotentAndMessagingWorks}
 *       （同一买家对同一商品重复发起只返回同一条、库里只有 1 行；撞 uk_conv_product_buyer 不报错）；</li>
 *   <li><b>非法发起被拒</b> → {@link #illegalStartTargetsAreRejected}
 *       （自己的商品 409、非公开状态 409、不存在 410、不存在会话 410、未登录 401）；</li>
 *   <li><b>非参与方越权不可达</b> → 第三方访问会话 403（GET 消息 / 发消息 / 标记已读 均 403）；</li>
 *   <li><b>发消息同事务更新会话摘要</b> → 发消息后 conversation.last_message / last_message_time 立即更新；</li>
 *   <li><b>已读机制</b> → GET 消息只读不改库，显式 POST /read 才把"发给我的"未读置 0；</li>
 *   <li><b>双向会话列表</b> → 买家与卖家都能在"我的会话"看到同一会话，对端信息/未读各自正确；</li>
 *   <li><b>message 表真的能写入（钉死参数 A①）</b> → 发消息后 message 表恰好 1 行，且 update_time 非空
 *       （若缺该列，MyMetaObjectHandler 填充 updateTime 会直接爆 Unknown column 'update_time'）。</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号用 {@code p10t} 前缀，所有断言都用本次运行唯一的 TAG 收敛，不假设"库是空的"。
 * 清理：@AfterAll 物理删除本类产生的消息 / 会话 / 商品 / 信誉 / 用户。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ConversationMessageTest {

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
    private static final String TAG = "P10T" + SUFFIX;

    /** 买家（发起会话的人） */
    private final String userA = "p10t" + SUFFIX;
    /** 卖家（发布商品的人） */
    private final String userB = "p10t" + Long.toString(SEED + 7717, 36);
    /** 第三方（非参与方，用来验证越权 403） */
    private final String userC = "p10t" + Long.toString(SEED + 3391, 36);

    private String tokenA;
    private String tokenB;
    private String tokenC;

    private Long childCategoryId;

    /** setUp 创建、test2 发起会话所用的在售商品 */
    private Long publicProductId;
    /** test2 产出的会话 id，供 test4 复用 */
    private Long convId;
    /** test3 中对「交易中」商品发起的会话（buyer=A, seller=B），供 test4 排序断言复用 */
    private Long tradingConvId;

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

        ResponseEntity<Map> resp = get("/categories/tree", null);
        for (Object node : asList(data(resp))) {
            Map<?, ?> map = (Map<?, ?>) node;
            Object kids = map.get("children");
            if (kids instanceof List<?> list && !list.isEmpty()) {
                childCategoryId = ((Number) ((Map<?, ?>) list.get(0)).get("id")).longValue();
                break;
            }
        }
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");

        // 卖家发一件在售商品，作为沟通的起点
        publicProductId = createProductAsSeller(TAG + " 可沟通的机械键盘", "150.00");
        prepareStatus(publicProductId, "ON_SALE");
    }

    // ------------------------------------------------------------------ ② 幂等 + 发消息 + 同事务 + 参数 A

    @Test
    @Order(2)
    void conversationStartIsIdempotentAndMessagingWorks() {
        // ---------- 首次发起 ----------
        ResponseEntity<Map> first = post("/conversations", Map.of("productId", publicProductId), tokenA);
        assertEquals(HttpStatus.OK, first.getStatusCode(), "发起会话应成功：" + first.getBody());
        Map<?, ?> vo = asMap(data(first));
        convId = ((Number) vo.get("id")).longValue();
        assertEquals(publicProductId, ((Number) vo.get("productId")).longValue(), "会话应绑定该商品");
        assertEquals(userId(userA), ((Number) vo.get("buyerId")).longValue(), "发起方恒为买家");
        assertEquals(userId(userB), ((Number) vo.get("sellerId")).longValue(), "卖家从商品快照而来");
        assertEquals(userId(userB), ((Number) vo.get("peerId")).longValue(), "对端（买家视角）应是卖家");
        assertEquals(0, ((Number) vo.get("unreadCount")).intValue(), "新会话无未读");

        // ---------- 重复发起：幂等，不报错、不新增行、返回同一会话 ----------
        for (int i = 0; i < 3; i++) {
            ResponseEntity<Map> again = post("/conversations", Map.of("productId", publicProductId), tokenA);
            assertEquals(HttpStatus.OK, again.getStatusCode(),
                    "重复发起必须返回成功（幂等），不能 409/500：" + again.getBody());
            assertEquals(convId, ((Number) asMap(data(again)).get("id")).longValue(),
                    "幂等：重复发起应返回同一个会话 id");
        }
        Integer convRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM conversation WHERE product_id = ? AND buyer_id = ?",
                Integer.class, publicProductId, userId(userA));
        assertEquals(1, convRows, "库中应恰好 1 行会话（撞 uk_conv_product_buyer 不新增行）");

        // ---------- 发消息：写 message + 同事务更新会话摘要 ----------
        String text = TAG + " 请问键盘还在吗？";
        ResponseEntity<Map> sent = post("/conversations/" + convId + "/messages",
                Map.of("content", text), tokenA);
        assertEquals(HttpStatus.OK, sent.getStatusCode(), "发消息应成功：" + sent.getBody());
        Map<?, ?> msg = asMap(data(sent));
        assertEquals(text, msg.get("content"));
        assertEquals("TEXT", msg.get("msgType"));
        assertEquals(0, ((Number) msg.get("isRead")).intValue(), "新消息未读");
        assertEquals(userId(userA), ((Number) msg.get("senderId")).longValue());
        assertEquals(userId(userB), ((Number) msg.get("receiverId")).longValue(), "receiver 由后端推导为对端，不收前端值");

        // 【参数 A① 钉死】message 表真的能写入，且 update_time 非空
        Integer msgRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM message WHERE conversation_id = ?", Integer.class, convId);
        assertEquals(1, msgRows, "库中应恰好 1 条消息");
        Object updateTime = jdbcTemplate.queryForObject(
                "SELECT update_time FROM message WHERE conversation_id = ?", Object.class, convId);
        assertNotNull(updateTime, "message.update_time 必须非空（缺列会令 MyMetaObjectHandler 填充爆 Unknown column）");

        // 同事务：会话摘要被更新
        Map<String, Object> convRow = jdbcTemplate.queryForMap(
                "SELECT last_message, last_message_time FROM conversation WHERE id = ?", convId);
        assertEquals(text, convRow.get("last_message"), "会话 last_message 应同步为刚发的消息");
        assertNotNull(convRow.get("last_message_time"), "会话 last_message_time 应被写入");

        // ---------- GET 消息只读不改库（不自动已读） ----------
        ResponseEntity<Map> listResp = get("/conversations/" + convId + "/messages?pageSize=10", tokenA);
        assertEquals(HttpStatus.OK, listResp.getStatusCode());
        Map<?, ?> page = asMap(data(listResp));
        assertEquals(1L, ((Number) page.get("total")).longValue(), "应返回 1 条消息");
        // 时间正序
        List<?> records = asList(page.get("records"));
        assertEquals(text, ((Map<?, ?>) records.get(0)).get("content"));

        // 卖家尚未读：B 在会话列表里的未读应为 1；A 作为发件人未读应为 0
        assertEquals(1, unreadOf(tokenB, convId), "买家发消息后，卖家应有 1 条未读");
        assertEquals(0, unreadOf(tokenA, convId), "发件人自身不应有未读");

        // 2026-11-18 迭代九：未读总数接口（主页红点数据源）与单会话口径一致
        assertEquals(1L, unreadTotalOf(tokenB), "卖家未读总数应为 1");
        assertEquals(0L, unreadTotalOf(tokenA), "发件人未读总数应为 0");

        // 卖家进聊天页「看」消息：GET 是只读接口，看完未读仍应是 1（已读须显式调 /read）
        get("/conversations/" + convId + "/messages?pageSize=10", tokenB);
        assertEquals(1, unreadOf(tokenB, convId), "GET 消息不得自动已读");

        // 卖家显式标记已读 → 未读归零（含未读总数接口）
        assertEquals(HttpStatus.OK, post("/conversations/" + convId + "/read", null, tokenB).getStatusCode());
        assertEquals(0, unreadOf(tokenB, convId), "标记已读后卖家未读应为 0");
        assertEquals(0L, unreadTotalOf(tokenB), "标记已读后卖家未读总数应为 0");

        // ---------- 非参与方 C 一律 403 ----------
        assertEquals(HttpStatus.FORBIDDEN,
                get("/conversations/" + convId + "/messages?pageSize=10", tokenC).getStatusCode(),
                "非参与方读消息应 403");
        assertEquals(HttpStatus.FORBIDDEN,
                post("/conversations/" + convId + "/messages", Map.of("content", "偷看"), tokenC).getStatusCode(),
                "非参与方发消息应 403");
        assertEquals(HttpStatus.FORBIDDEN,
                post("/conversations/" + convId + "/read", null, tokenC).getStatusCode(),
                "非参与方标记已读应 403");
    }

    // ------------------------------------------------------------------ ③ 非法发起被拒

    @Test
    @Order(3)
    void illegalStartTargetsAreRejected() {
        // 自己的商品：B 给自己的在售商品发起 → 409
        Long own = createProductAsSeller(TAG + " 卖家自己的台灯", "88.00");
        prepareStatus(own, "ON_SALE");
        assertEquals(HttpStatus.CONFLICT, post("/conversations", Map.of("productId", own), tokenB).getStatusCode(),
                "不能给自己的商品发起会话（409）");

        // 非公开状态：待审核 / 已拒绝 → 409（沟通不得成为绕过可见性的旁路）
        Long pending = createProductAsSeller(TAG + " 待审核的耳机", "20.00");
        prepareStatus(pending, "PENDING_REVIEW");
        assertEquals(HttpStatus.CONFLICT, post("/conversations", Map.of("productId", pending), tokenA).getStatusCode(),
                "非公开商品不可沟通（409）");
        Long rejected = createProductAsSeller(TAG + " 被拒商品", "30.00");
        prepareStatus(rejected, "REJECTED");
        assertEquals(HttpStatus.CONFLICT, post("/conversations", Map.of("productId", rejected), tokenA).getStatusCode(),
                "被拒商品不可沟通（409）");
        // 交易中（2026-11-18 起不再公开）：非参与方 409；进行中交易的买卖双方可继续沟通。
        // 正向用例必须先在在售时建会话并推进真实交易，否则买家无法成为参与方（交易必须挂在已存在的会话上）。
        Long trading = createProductAsSeller(TAG + " 交易中的自行车", "200.00");
        prepareStatus(trading, "ON_SALE");
        ResponseEntity<Map> tradingStart = post("/conversations", Map.of("productId", trading), tokenA);
        assertEquals(HttpStatus.OK, tradingStart.getStatusCode(), "在售商品应可沟通");
        tradingConvId = ((Number) asMap(data(tradingStart)).get("id")).longValue();
        // 推进真实交易：买家 A 发起 → 卖家 B 确认（商品随之进入 TRADING）
        ResponseEntity<Map> tradeCreated = post("/trades",
                Map.of("conversationId", tradingConvId, "productId", trading), tokenA);
        assertEquals(HttpStatus.OK, tradeCreated.getStatusCode(), "买家发起交易应成功");
        Long tradingTradeId = ((Number) asMap(data(tradeCreated)).get("id")).longValue();
        assertEquals(HttpStatus.OK, post("/trades/" + tradingTradeId + "/accept", null, tokenB).getStatusCode());

        // 商品已进入交易中：非参与方 C 不可沟通（409），参与方 A 幂等回查仍可沟通（200）
        assertEquals(HttpStatus.CONFLICT, post("/conversations", Map.of("productId", trading), tokenC).getStatusCode(),
                "交易中商品对非参与方应不可沟通（409）");
        ResponseEntity<Map> tradingAgain = post("/conversations", Map.of("productId", trading), tokenA);
        assertEquals(HttpStatus.OK, tradingAgain.getStatusCode(),
                "交易中商品买卖双方应可继续沟通");
        assertEquals(tradingConvId, ((Number) asMap(data(tradingAgain)).get("id")).longValue(),
                "参与方重复发起应回查到同一会话（幂等）");

        // 不存在的商品 → 410
        assertEquals(HttpStatus.GONE, post("/conversations", Map.of("productId", 99999999L), tokenA).getStatusCode(),
                "发起不存在商品的会话应 410");

        // 不存在的会话 → 410（消息 / 发消息 / 已读 三种入口）
        assertEquals(HttpStatus.GONE,
                get("/conversations/99999999/messages?pageSize=10", tokenA).getStatusCode(),
                "访问不存在会话的消息应 410");
        assertEquals(HttpStatus.GONE,
                post("/conversations/99999999/messages", Map.of("content", "x"), tokenA).getStatusCode(),
                "向不存在会话发消息应 410");
        assertEquals(HttpStatus.GONE,
                post("/conversations/99999999/read", null, tokenA).getStatusCode(),
                "标记不存在会话已读应 410");

        // 未登录 → 401（这套接口走 authenticated，不进白名单）
        assertEquals(HttpStatus.UNAUTHORIZED, post("/conversations", Map.of("productId", publicProductId), null)
                .getStatusCode(), "匿名发起会话应 401");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/conversations?pageSize=10", null).getStatusCode(),
                "匿名查看我的会话应 401");

        // 参数缺 productId → 400
        assertEquals(HttpStatus.BAD_REQUEST, post("/conversations", Map.of(), tokenA).getStatusCode(),
                "缺 productId 应 400");
    }

    // ------------------------------------------------------------------ ④ 双向会话列表 + 排序 + 已读

    @Test
    @Order(4)
    void bidirectionalListAndOrdering() {
        // 复用 test2 的会话：买家 A 与卖家 B 都能在"我的会话"看到它
        List<?> aConvs = recordsOf(get("/conversations?pageSize=50", tokenA));
        assertTrue(containsConv(aConvs, convId), "买家应在我的会话里看到该会话");
        List<?> bConvs = recordsOf(get("/conversations?pageSize=50", tokenB));
        assertTrue(containsConv(bConvs, convId), "卖家应在我的会话里看到该会话");

        // 对端信息：买家视角 peer 是卖家 B；卖家视角 peer 是买家 A
        Map<?, ?> aConv = findConv(aConvs, convId);
        assertEquals(userId(userB), ((Number) aConv.get("peerId")).longValue(), "买家视角的对端应是卖家");
        assertEquals(userB + "_nick", aConv.get("peerNickname"), "应带对端昵称");
        assertEquals(100, ((Number) aConv.get("peerCreditScore")).intValue(), "无信誉记录默认 100");

        Map<?, ?> bConv = findConv(bConvs, convId);
        assertEquals(userId(userA), ((Number) bConv.get("peerId")).longValue(), "卖家视角的对端应是买家");

        // 排序：后发消息的会话排在前。再造一个会话（C 视角商品由 B 发布），让 B 拥有 2 个会话
        Long secondProduct = createProductAsSeller(TAG + " 排序用的书", "10.00");
        prepareStatus(secondProduct, "ON_SALE");
        // 用 C 作为买家对 secondProduct 发起会话（C 不是 B 的好友，只是第三方买家）
        ResponseEntity<Map> cStart = post("/conversations", Map.of("productId", secondProduct), tokenC);
        assertEquals(HttpStatus.OK, cStart.getStatusCode());
        Long conv2 = ((Number) asMap(data(cStart)).get("id")).longValue();
        post("/conversations/" + conv2 + "/messages", Map.of("content", TAG + " 书还在吗"), tokenC);

        // B 的会话列表按 last_message_time 倒序：conv2 刚发消息排最前，convId 次之，
        // tradingConvId 没有消息（last_message_time 为 NULL）排最后。
        List<?> bOrdered = recordsOf(get("/conversations?pageSize=50", tokenB));
        List<Long> order = new ArrayList<>();
        for (Object o : bOrdered) {
            order.add(((Number) ((Map<?, ?>) o).get("id")).longValue());
        }
        assertEquals(List.of(conv2, convId, tradingConvId), order, "B 的会话列表应按最后消息时间倒序（NULL 排最后）");
    }

    // ------------------------------------------------------------------ ⑤ 消息校验 + 空会话列表

    @Test
    @Order(5)
    void messageValidationAndEmptyList() {
        // 空内容 → 400
        assertEquals(HttpStatus.BAD_REQUEST,
                post("/conversations/" + convId + "/messages", Map.of("content", "   "), tokenA).getStatusCode(),
                "空白内容应 400");
        // 超长 → 400
        String tooLong = "x".repeat(1001);
        assertEquals(HttpStatus.BAD_REQUEST,
                post("/conversations/" + convId + "/messages", Map.of("content", tooLong), tokenA).getStatusCode(),
                "超 1000 字应 400");

        // 空会话列表：C 没有会话（前面只用 C 建过 conv2，这里换一个全新用户验证空态）
        String userD = "p10t" + Long.toString(SEED + 5555, 36);
        assertEquals(200, code(post("/auth/register", registerBody(userD), null)), "注册空会话用户");
        String tokenD = login(userD, PASSWORD);
        ResponseEntity<Map> emptyResp = get("/conversations?pageSize=10", tokenD);
        assertEquals(HttpStatus.OK, emptyResp.getStatusCode());
        Map<?, ?> page = asMap(data(emptyResp));
        assertEquals(0L, ((Number) page.get("total")).longValue(), "无会话时 total 应为 0");
        assertTrue(asList(page.get("records")).isEmpty(), "无会话时 records 应为空数组");

        // 发消息后该行内容确实入库（再钉一次参数 A：update_time 能写）
        assertFalse(messageUpdateTimeIsNull(convId), "message 行 update_time 不应为 NULL");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // 交易先行（trade 通过 conversation/product 间接关联，先删避免外键阻塞）
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p10t%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p10t%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p10t%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p10t%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p10t%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p10t%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p10t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p10t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p10t%'");
    }

    // ------------------------------------------------------------------ 工具方法

    private Long createProductAsSeller(String title, String price) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", childCategoryId);
        body.put("title", title);
        body.put("description", "P10 沟通集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenB);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    private void prepareStatus(Long productId, String status) {
        jdbcTemplate.update("UPDATE product SET status = ? WHERE id = ?", status, productId);
    }

    /** 取某 token 视角下某会话的未读数（走列表接口，回读真实值） */
    private int unreadOf(String token, Long conversationId) {
        for (Object o : recordsOf(get("/conversations?pageSize=200", token))) {
            Map<?, ?> c = (Map<?, ?>) o;
            if (conversationId.equals(((Number) c.get("id")).longValue())) {
                return ((Number) c.get("unreadCount")).intValue();
            }
        }
        return -1;
    }

    /** 2026-11-18 迭代九：未读总数接口（GET /conversations/unread-count） */
    private long unreadTotalOf(String token) {
        ResponseEntity<Map> resp = get("/conversations/unread-count", token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "未读总数接口应 200");
        return ((Number) data(resp)).longValue();
    }

    private boolean messageUpdateTimeIsNull(Long conversationId) {
        return jdbcTemplate.queryForObject(
                "SELECT update_time IS NULL FROM message WHERE conversation_id = ? LIMIT 1",
                Boolean.class, conversationId);
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, username);
    }

    private List<?> recordsOf(ResponseEntity<Map> resp) {
        return asList(asMap(data(resp)).get("records"));
    }

    private boolean containsConv(List<?> records, Long id) {
        return records.stream().anyMatch(r ->
                id.equals(((Number) ((Map<?, ?>) r).get("id")).longValue()));
    }

    private Map<?, ?> findConv(List<?> records, Long id) {
        return (Map<?, ?>) records.stream().filter(r ->
                id.equals(((Number) ((Map<?, ?>) r).get("id")).longValue())).findFirst().orElseThrow();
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
