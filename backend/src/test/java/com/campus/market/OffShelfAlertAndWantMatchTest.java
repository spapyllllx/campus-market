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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 交易下架提醒 + 求购推荐（2026-11-20 迭代十五）—— 集成测试（真实 HTTP 链路 + DB 直查）。
 *
 * <p>覆盖两条新链路（接口契约 §8.10.6 / §4.8）：
 * <ol>
 *   <li><b>下架提醒</b> {@code GET /trades/off-shelf-alerts}：交易进行中（PENDING）商品未下架 →
 *       不提醒；卖家下架后 → 买家（发起方）与卖家（参与方）双方都提醒，且角色名按类型下发；
 *       交易取消（终态）后 → 不再提醒；未登录 401。</li>
 *   <li><b>求购推荐</b> {@code GET /products/want-recommendations}：在售求购帖命中他人同分类
 *       在售出售帖（关键词 XM 型号串）→ 进 matched；同分类未命中 → 进 similar；
 *       本人发布的同分类商品 → 两档都不出现（不能和自己成交）；
 *       无求购帖的用户 → 空列表。</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号用 {@code pwm} 前缀 + 本次运行唯一 TAG，不假设"库是空的"。
 * 商品标题里的型号串 {@code XM<RUN>} 随 SEED 变化，历史运行的数据不会串场。
 * <p><b>清理顺序（外键）</b>：trade → message/conversation → product → user_credit → user。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OffShelfAlertAndWantMatchTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    private static final String TAG = "PWM" + SUFFIX;
    /** 型号串关键词：求购帖与匹配商品共用，随 SEED 变化保证跨运行隔离 */
    private static final String MODEL = "XM" + SUFFIX;

    /** A：买家 / 求购者 */
    private final String userA = "pwma" + SUFFIX;
    /** B：卖家 / 出售者 */
    private final String userB = "pwmb" + Long.toString(SEED + 991, 36);

    private String tokenA;
    private String tokenB;

    private Long childCategoryId;

    private Long alertTradeId;
    private Long alertProductId;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册 A");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册 B");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        childCategoryId = firstChildCategoryId();
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");
    }

    // ------------------------------------------------------------------ ② 下架提醒

    @Test
    @Order(2)
    void offShelfAlertLifecycle() {
        // 前置：B 发布在售商品，A 发起交易（PENDING）
        alertProductId = createProduct(tokenB, "SALE", TAG + " 提醒用机械键盘", "199.00");
        Long convId = startConversation(tokenA, alertProductId);
        alertTradeId = createTrade(convId, alertProductId);
        assertEquals("PENDING", tradeStatusOf(alertTradeId), "前置：交易待确认");

        // 商品未下架 → 提醒列表不含这笔交易
        assertFalse(containsTrade(alertsOf(tokenA), alertTradeId),
                "商品未下架时不应提醒");

        // 卖家下架商品（ON_SALE → OFF_SHELF）
        assertEquals(HttpStatus.OK,
                put("/products/" + alertProductId + "/status", Map.of("status", "OFF_SHELF"), tokenB)
                        .getStatusCode(),
                "卖家下架应成功");

        // 买家（发起方）收到提醒，角色名=买家，交易状态 PENDING
        Map<?, ?> voForBuyer = findTrade(alertsOf(tokenA), alertTradeId);
        assertNotNull(voForBuyer, "商品下架后买家应收到提醒");
        assertEquals("买家", voForBuyer.get("myRoleLabel"), "SALE 交易发起方角色名=买家");
        assertEquals("PENDING", voForBuyer.get("tradeStatus"), "提醒携带交易状态");
        assertNotNull(voForBuyer.get("productTitle"), "提醒携带商品标题");

        // 卖家（参与方）同样收到提醒，角色名=卖家
        Map<?, ?> voForSeller = findTrade(alertsOf(tokenB), alertTradeId);
        assertNotNull(voForSeller, "商品下架后卖家（参与方）也应收到提醒");
        assertEquals("卖家", voForSeller.get("myRoleLabel"), "SALE 商品发布方角色名=卖家");

        // 交易取消（终态）→ 不再提醒
        assertEquals(HttpStatus.OK,
                post("/trades/" + alertTradeId + "/cancel", Map.of("reason", TAG + " 商品下架协商取消"), tokenA)
                        .getStatusCode(),
                "取消交易应成功");
        assertFalse(containsTrade(alertsOf(tokenA), alertTradeId),
                "交易终态后不再提醒");

        // 未登录 → 401（提醒接口是私有接口，不进公开白名单）
        assertEquals(401, code(get("/trades/off-shelf-alerts", null)), "未登录拉取提醒应 401");
    }

    // ------------------------------------------------------------------ ③ 求购推荐

    @Test
    @Order(3)
    void wantRecommendationGroups() {
        // A 发求购帖（标题含型号串 MODEL，B 的出售帖标题同含 MODEL → 关键词命中）
        Long wantId = createProduct(tokenA, "WANT", "求购蓝牙耳机 " + MODEL, "150.00");
        jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", wantId);

        // B 出售：命中商品（标题含 MODEL，同分类）
        Long matchedId = createProduct(tokenB, "SALE", "出售蓝牙耳机 " + MODEL + " 九成新", "129.00");
        jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", matchedId);

        // B 出售：同分类但完全无关（不进 matched，进 similar）
        Long similarId = createProduct(tokenB, "SALE", TAG + " 完全无关的文具盒", "20.00");
        jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", similarId);

        // A 自己发的同分类出售帖 → 两档都不出现（不能和自己成交）
        Long ownId = createProduct(tokenA, "SALE", "自己出的耳机 " + MODEL, "99.00");
        jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", ownId);

        ResponseEntity<Map> resp = get("/products/want-recommendations", tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "求购推荐应成功");
        List<?> groups = asList(data(resp), "推荐分组应为数组");
        assertEquals(1, groups.size(), "A 只有一条在售求购帖 → 一组");
        Map<?, ?> group = (Map<?, ?>) groups.get(0);
        Map<?, ?> want = (Map<?, ?>) group.get("want");
        assertEquals(wantId.longValue(), ((Number) want.get("id")).longValue(), "分组主体=我的求购帖");
        assertEquals("求购", want.get("productTypeLabel"), "类型中文由后端下发");
        assertEquals("期望价", want.get("priceLabel"), "求购价格语义由后端下发");

        List<?> matched = asList(group.get("matched"), "matched 应为数组");
        assertTrue(containsProduct(matched, matchedId), "关键词命中的他人出售帖应进 matched");
        assertFalse(containsProduct(matched, similarId), "未命中关键词的商品不进 matched");
        assertFalse(containsProduct(matched, ownId), "本人发布的商品不进 matched");

        List<?> similar = asList(group.get("similar"), "similar 应为数组");
        assertTrue(containsProduct(similar, similarId), "同分类在售未命中商品应进 similar");
        assertFalse(containsProduct(similar, matchedId), "已进 matched 的商品不重复进 similar");
        assertFalse(containsProduct(similar, ownId), "本人发布的商品不进 similar");

        // matchCount = matched + similar（后端算好下发）
        assertEquals(matched.size() + similar.size(),
                ((Number) group.get("matchCount")).intValue(), "matchCount=两档合计");

        // B 没有求购帖 → 空列表
        ResponseEntity<Map> respB = get("/products/want-recommendations", tokenB);
        assertEquals(HttpStatus.OK, respB.getStatusCode());
        assertTrue(asList(data(respB), "B 的推荐应为空数组").isEmpty(), "无求购帖的用户推荐为空");

        // 未登录 → 401（两段路径不落 /products/{id} 公开白名单）
        assertEquals(401, code(get("/products/want-recommendations", null)), "未登录拉取推荐应 401");
    }

    // ------------------------------------------------------------------ 工具方法

    private List<?> alertsOf(String token) {
        ResponseEntity<Map> resp = get("/trades/off-shelf-alerts", token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "拉取提醒应成功");
        return asList(data(resp), "提醒应为数组");
    }

    private Map<?, ?> findTrade(List<?> rows, Long tradeId) {
        for (Object row : rows) {
            Object id = ((Map<?, ?>) row).get("id");
            if (id != null && ((Number) id).longValue() == tradeId.longValue()) {
                return (Map<?, ?>) row;
            }
        }
        return null;
    }

    private boolean containsTrade(List<?> rows, Long tradeId) {
        return findTrade(rows, tradeId) != null;
    }

    private boolean containsProduct(List<?> rows, Long productId) {
        for (Object row : rows) {
            Object id = ((Map<?, ?>) row).get("id");
            if (id != null && ((Number) id).longValue() == productId.longValue()) {
                return true;
            }
        }
        return false;
    }

    private Long createTrade(Long conversationId, Long productId) {
        ResponseEntity<Map> created = post("/trades", Map.of(
                "conversationId", conversationId,
                "productId", productId,
                "remark", TAG + " 想买这个"), tokenA);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功：" + created.getBody());
        return ((Number) asMap(data(created)).get("id")).longValue();
    }

    private String tradeStatusOf(Long tradeId) {
        return jdbcTemplate.queryForObject("SELECT status FROM trade WHERE id = ?", String.class, tradeId);
    }

    private Long firstChildCategoryId() {
        ResponseEntity<Map> resp = get("/categories/tree", null);
        for (Object node : asList(data(resp), "分类树应为数组")) {
            Object kids = ((Map<?, ?>) node).get("children");
            if (kids instanceof List<?> list && !list.isEmpty()) {
                return ((Number) ((Map<?, ?>) list.get(0)).get("id")).longValue();
            }
        }
        return null;
    }

    /**
     * 发布商品并绕过审核直置 ON_SALE（本测试只关心提醒/推荐链路，审核链路由 P7~P9 测试覆盖）。
     *
     * @param type SALE-出售 / WANT-求购（契约 §4.1 ProductSaveRequest.type）
     */
    private Long createProduct(String token, String type, String title, String price) {
        Map<String, Object> body = new HashMap<>();
        body.put("type", type);
        body.put("categoryId", childCategoryId);
        body.put("title", title);
        body.put("description", "迭代十五集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        Long id = ((Number) asMap(data(resp)).get("id")).longValue();
        jdbcTemplate.update("UPDATE product SET status = 'ON_SALE' WHERE id = ?", id);
        return id;
    }

    private Long startConversation(String token, Long productId) {
        ResponseEntity<Map> resp = post("/conversations", Map.of("productId", productId), token);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发起会话应成功：" + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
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

    private ResponseEntity<Map> put(String path, Object body, String token) {
        return rest.exchange(url(path), HttpMethod.PUT, new HttpEntity<>(body, headers(token)), Map.class);
    }

    private int code(ResponseEntity<Map> response) {
        return ((Number) response.getBody().get("code")).intValue();
    }

    private Object data(ResponseEntity<Map> response) {
        return response.getBody().get("data");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        assertTrue(value instanceof Map<?, ?>, "响应 data 应为对象");
        return (Map<String, Object>) value;
    }

    private List<?> asList(Object value, String desc) {
        assertTrue(value instanceof List<?>, desc);
        return (List<?>) value;
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'pwm%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pwm%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'pwm%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pwm%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'pwm%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pwm%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'pwm%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'pwm%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'pwm%'");
    }
}
