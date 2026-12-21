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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 求购 / 需求广场 —— 集成测试（真实 HTTP 链路，2026-11-19）。
 *
 * <p>验收口径直接对应任务书的六个场景：
 * <ol>
 *   <li><b>无图求购帖 → 审核通过 → 出现在求购 tab</b>：{@link #wantWithoutImageGoesLiveInWantTab}</li>
 *   <li><b>带图求购帖正常展示</b>（主图 / 相册）→ {@link #wantWithImageShowsCoverAndAlbum}</li>
 *   <li><b>他人看到求购帖 → 发起沟通 → 会话建立</b>；
 *       <b>供货方发起交易 → 需求方确认 → 支付 → 完成</b>（含"付款/收货按类型换边"的越权守卫）
 *       → {@link #supplierInitiatesTradeAndRequesterConfirms}</li>
 *   <li><b>违规求购（代考）→ REJECT → 不进广场</b> → {@link #illegalWantIsRejectedAndInvisible}</li>
 *   <li><b>出售 / 求购列表互不串</b>（含"不传 type 时默认只返回出售"）→ 上述三个用例里都做了集合断言</li>
 * </ol>
 *
 * <p><b>隔离</b>：账号与标题都带本次运行的唯一 TAG，所有列表断言用 {@code keyword=TAG} 收敛到本类自己的数据，
 * 不假设"库是空的"。清理在 {@link #cleanUp()} 里按外键顺序物理删除。
 *
 * <p><b>为什么这里要真实上传一张 PNG</b>：带图场景若塞一个假的 URL，
 * 只能证明"字段透传"，证明不了"图片通路可用"；而 {@code ImageStorageService} 会校验 magic number，
 * 所以用 {@code ImageIO} 生成一张 2×2 真图再走 multipart。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WantProductFlowTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    private static final String TAG = "WANTT" + SUFFIX;

    /** 需求方：发布求购帖、确认交易、付款、确认收货 */
    private final String userRequester = "wantt" + SUFFIX;
    /** 供货方：看到需求帖、发起会话、发起交易 */
    private final String userSupplier = "wantt" + Long.toString(SEED + 5501, 36);
    /** 违规发布者：验证"违规求购被拒且不进广场" */
    private final String userOffender = "wantt" + Long.toString(SEED + 9173, 36);

    private String tokenRequester;
    private String tokenSupplier;
    private String tokenOffender;

    private Long childCategoryId;

    /** 无图求购帖 */
    private Long wantNoImageId;
    /** 带图求购帖 */
    private Long wantWithImageId;
    private String uploadedImageUrl;
    /** 违规求购帖（代考） */
    private Long illegalWantId;

    private Long conversationId;
    private Long tradeId;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userRequester), null)), "注册需求方");
        assertEquals(200, code(post("/auth/register", registerBody(userSupplier), null)), "注册供货方");
        assertEquals(200, code(post("/auth/register", registerBody(userOffender), null)), "注册违规发布者");

        tokenRequester = login(userRequester);
        tokenSupplier = login(userSupplier);
        tokenOffender = login(userOffender);
        assertNotNull(tokenRequester);
        assertNotNull(tokenSupplier);
        assertNotNull(tokenOffender);

        childCategoryId = firstChildCategoryId();
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");
    }

    // ------------------------------------------------------------------ ② 无图求购帖（核心：图片可选 + 只进求购 tab）

    /**
     * 无图求购：图片 0 张也必须能过审上架，且只出现在「求购」tab。
     *
     * <p>这条用例同时钉住两件事：
     * <ul>
     *   <li><b>图片是选填</b>：若审核器仍按出售口径扣 {@code NO_IMAGE}(20 分)，描述稍短就会进人工复核；</li>
     *   <li><b>列表互不串</b>：{@code type=WANT} 命中、{@code type=SALE} 与不传 type 都不得命中。</li>
     * </ul>
     */
    @Test
    @Order(2)
    void wantWithoutImageGoesLiveInWantTab() {
        Map<String, Object> body = wantBody(TAG + " 求购二手显示器", "想收一台 24 寸左右的二手显示器，预算可谈，宿舍自提", "300.00");
        ResponseEntity<Map> resp = post("/products", body, tokenRequester);
        assertEquals(200, code(resp), "发布求购帖应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        wantNoImageId = ((Number) vo.get("id")).longValue();

        assertEquals("WANT", vo.get("productType"), "类型应为求购");
        assertEquals("求购", vo.get("productTypeLabel"));
        assertEquals("期望价", vo.get("priceLabel"), "求购帖的价格语义是期望价，由后端下发");
        assertEquals("需求方", vo.get("publisherRoleLabel"), "求购帖发布者是需求方");
        assertEquals("ON_SALE", vo.get("status"), "无图求购帖应审核通过并上架");
        assertNull(vo.get("coverImage"), "无图求购帖主图允许为空");

        Set<Long> wantIds = publicIds("WANT");
        assertTrue(wantIds.contains(wantNoImageId), "无图求购帖应出现在求购 tab");

        Set<Long> saleIds = publicIds("SALE");
        assertFalse(saleIds.contains(wantNoImageId), "求购帖不得混进出售 tab");

        Set<Long> defaultIds = publicIds(null);
        assertFalse(defaultIds.contains(wantNoImageId), "不传 type 时默认只返回出售列表（老调用方口径不变）");
    }

    // ------------------------------------------------------------------ ③ 带图求购帖

    @Test
    @Order(3)
    void wantWithImageShowsCoverAndAlbum() {
        uploadedImageUrl = uploadPng(tokenRequester);
        assertNotNull(uploadedImageUrl, "图片上传应返回可访问 URL");

        Map<String, Object> body = wantBody(TAG + " 求购机械键盘", "求购一把 87 键机械键盘，红轴优先，可小刀", "150.00");
        body.put("images", List.of(uploadedImageUrl));

        ResponseEntity<Map> resp = post("/products", body, tokenRequester);
        assertEquals(200, code(resp), "发布带图求购帖应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        wantWithImageId = ((Number) vo.get("id")).longValue();

        assertEquals("ON_SALE", vo.get("status"));
        assertEquals(uploadedImageUrl, vo.get("coverImage"), "主图应自动取相册第一张");
        List<?> images = asList(vo.get("images"));
        assertEquals(1, images.size(), "相册应有 1 张");

        // 列表接口不联查相册，但必须带回主图 —— 卡片靠它渲染
        Map<?, ?> card = findInList("WANT", wantWithImageId);
        assertEquals(uploadedImageUrl, card.get("coverImage"), "求购 tab 的卡片应带主图");
    }

    // ------------------------------------------------------------------ ④ 沟通 + 交易闭环（角色换边）

    /**
     * 求购链路的交易闭环，重点验证<b>角色语义换边</b>：
     * <pre>
     *   供货方（buyer_id）  ：发起会话 → 发起交易 → 等需求方确认
     *   需求方（seller_id） ：确认交易 → 付款 → 确认收货（= COMPLETED）
     * </pre>
     * 若哪天有人把 pay/complete 改回"只允许 buyerId"，这里会立刻红：
     * 供货方付款 403、需求方付款 200 —— 这正是求购场景的正确方向。
     */
    @Test
    @Order(4)
    void supplierInitiatesTradeAndRequesterConfirms() {
        // --- 沟通：供货方主动联系需求方 ---
        ResponseEntity<Map> convResp = post("/conversations", Map.of("productId", wantNoImageId), tokenSupplier);
        assertEquals(200, code(convResp), "供货方应能对求购帖发起会话: " + convResp.getBody());
        Map<?, ?> conv = asMap(data(convResp));
        conversationId = ((Number) conv.get("id")).longValue();

        ResponseEntity<Map> msgResp = post("/conversations/" + conversationId + "/messages",
                Map.of("content", "我有一台 24 寸显示器，九成新，300 可以出"), tokenSupplier);
        assertEquals(200, code(msgResp), "供货方应能在会话内发消息: " + msgResp.getBody());

        // --- 发起交易：只能由会话发起方（= 供货方 = buyer 一侧）发起 ---
        ResponseEntity<Map> tradeResp = post("/trades",
                Map.of("conversationId", conversationId, "productId", wantNoImageId), tokenSupplier);
        assertEquals(200, code(tradeResp), "供货方应能发起交易: " + tradeResp.getBody());
        Map<?, ?> trade = asMap(data(tradeResp));
        tradeId = ((Number) trade.get("id")).longValue();
        assertEquals("PENDING", trade.get("status"), "发起后待需求方确认");
        assertEquals("WANT", trade.get("productType"));
        assertEquals("供货方", trade.get("myRoleLabel"), "供货方在求购交易里是 buyer 一侧，但角色名叫供货方");
        assertEquals("需求方", trade.get("peerRoleLabel"));

        // 需求方发起交易 → 403（他不是会话发起方）
        assertEquals(403, code(post("/trades",
                Map.of("conversationId", conversationId, "productId", wantNoImageId), tokenRequester)),
                "需求方不能抢占发起权");

        // --- 确认：需求方（seller 一侧）确认，商品进入 TRADING ---
        ResponseEntity<Map> acceptResp = post("/trades/" + tradeId + "/accept", null, tokenRequester);
        assertEquals(200, code(acceptResp), "需求方应能确认交易: " + acceptResp.getBody());
        assertEquals("TRADING", asMap(data(acceptResp)).get("status"));

        // --- 付款：必须是需求方（求购场景的付款方），供货方付款要 403 ---
        assertEquals(403, code(post("/trades/" + tradeId + "/pay", Map.of("payMethod", "WECHAT"), tokenSupplier)),
                "供货方不是付款方，不得支付（否则就是供货方倒付钱给需求方）");
        ResponseEntity<Map> payResp = post("/trades/" + tradeId + "/pay", Map.of("payMethod", "WECHAT"), tokenRequester);
        assertEquals(200, code(payResp), "需求方应能支付: " + payResp.getBody());
        assertEquals("PAID", asMap(data(payResp)).get("payStatus"));

        // --- 完成：同样只能是需求方（收货方） ---
        assertEquals(403, code(post("/trades/" + tradeId + "/complete", null, tokenSupplier)),
                "供货方不得确认收货");
        ResponseEntity<Map> completeResp = post("/trades/" + tradeId + "/complete", null, tokenRequester);
        assertEquals(200, code(completeResp), "需求方应能确认收货: " + completeResp.getBody());
        Map<?, ?> completed = asMap(data(completeResp));
        assertEquals("COMPLETED", completed.get("status"));
        assertEquals("需求方", completed.get("myRoleLabel"));
        assertTrue(Boolean.TRUE.equals(completed.get("canReview")), "收货方可去评价");

        // 交易完成后商品置 SOLD，并从求购 tab 消失（与出售链路同一套状态机）
        assertEquals("SOLD", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, wantNoImageId));
        assertFalse(publicIds("WANT").contains(wantNoImageId), "已成交的求购帖不应再出现在广场");
    }

    // ------------------------------------------------------------------ ⑤ 违规求购

    /**
     * 违规求购（代考）必须被审核器拒绝，且不出现在求购 tab。
     *
     * <p>这条是"求购不是审核后门"的证据：求购帖走的是同一条审核链路、同一张违禁词表，
     * 不能因为"只是发个需求"就绕开内容审核。
     */
    @Test
    @Order(5)
    void illegalWantIsRejectedAndInvisible() {
        Map<String, Object> body = wantBody(TAG + " 求购期末代考服务", "需要一个代考，价格好商量", "500.00");
        ResponseEntity<Map> resp = post("/products", body, tokenOffender);
        assertEquals(200, code(resp), "请求本身应成功（审核结论体现在状态里）: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        illegalWantId = ((Number) vo.get("id")).longValue();

        assertEquals("REJECTED", vo.get("status"), "含违禁词「代考」必须被拒");
        String reason = String.valueOf(vo.get("rejectReason"));
        assertTrue(reason.contains("违禁词") || reason.contains("代考"), "拒绝原因应可解释: " + reason);
        assertFalse(publicIds("WANT").contains(illegalWantId), "被拒的求购帖不得进入广场");
    }

    // ------------------------------------------------------------------ ②' 权限：求购帖同样是"别人的帖子看得到、动不了"

    @Test
    @Order(6)
    void wantPostFollowsSameOwnershipRules() {
        // 供货方不能编辑需求方的帖子
        Map<String, Object> body = wantBody(TAG + " 求购台灯", "想收一盏护眼台灯，价格随意", "50.00");
        body.put("type", "WANT");
        assertEquals(403, code(exchange(HttpMethod.PUT, "/products/" + wantWithImageId, body, tokenSupplier)),
                "非本人不得编辑求购帖");

        // 需求方自己可以编辑，且编辑后重新过审
        ResponseEntity<Map> resp = exchange(HttpMethod.PUT, "/products/" + wantWithImageId, body, tokenRequester);
        assertEquals(200, code(resp), "本人应能编辑求购帖: " + resp.getBody());
        assertEquals("WANT", asMap(data(resp)).get("productType"), "编辑不得改变发布类型");

        // 显式改类型 → 409（出售/求购的交易角色语义相反，中途改会让历史交易解释错位）
        Map<String, Object> changeType = wantBody(TAG + " 求购台灯", "想收一盏护眼台灯，价格随意", "50.00");
        changeType.put("type", "SALE");
        assertEquals(409, code(exchange(HttpMethod.PUT, "/products/" + wantWithImageId, changeType, tokenRequester)),
                "不允许把求购帖改成出售帖");
    }

    // ------------------------------------------------------------------ ⑦ 违禁品求购重点审核（2026-11-19 补强）

    /**
     * 求购违禁品必须被拒 —— spapy 实测翻车点：一条标题为"冰毒"的求购帖曾直接过审上架。
     *
     * <p>根因：原违禁词表只有"毒品"这个泛称，没有具体毒品名。词表扩容后，
     * 求购与出售同一张表（"收冰毒"和卖冰毒一样违法）—— 本用例把两种形态都钉住：
     * 求购帖（标题）与出售帖（描述）命中同一具体违禁品词都必须 REJECT。
     */
    @Test
    @Order(7)
    void prohibitedWantIsRejectedImmediately() {
        // 求购侧：标题带具体毒品名
        Map<String, Object> want = wantBody(TAG + " 收冰毒", "长期大量收购，价格好商量，有的私聊", "9999.00");
        ResponseEntity<Map> resp = post("/products", want, tokenOffender);
        assertEquals(200, code(resp), "请求本身应成功（审核结论体现在状态里）: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        Long drugWantId = ((Number) vo.get("id")).longValue();

        assertEquals("REJECTED", vo.get("status"), "违禁品求购必须直接 REJECT，不得转人工更不得上架");
        String reason = String.valueOf(vo.get("rejectReason"));
        assertTrue(reason.contains("违禁词"), "拒绝原因应可解释（命中平台违禁词）: " + reason);
        assertFalse(publicIds("WANT").contains(drugWantId), "违禁求购帖不得进入求购广场");

        // 出售侧：同一张词表（描述带具体毒品名，标题正常），防止只堵求购不堵出售
        Map<String, Object> sale = new LinkedHashMap<>();
        sale.put("categoryId", childCategoryId);
        sale.put("title", TAG + " 全新笔记本电脑转让");
        sale.put("description", "本意是转让笔记本，附赠大麻一包，懂的联系");
        sale.put("price", "3000.00");
        sale.put("conditionLevel", "LIKE_NEW");
        sale.put("tradeMethod", "FACE_TO_FACE");
        sale.put("tradeLocation", "东区图书馆门口");
        ResponseEntity<Map> saleResp = post("/products", sale, tokenOffender);
        assertEquals(200, code(saleResp));
        assertEquals("REJECTED", asMap(data(saleResp)).get("status"),
                "出售侧同样要被扩容后的词表拦下");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM review WHERE trade_id IN (SELECT id FROM trade WHERE product_id IN "
                + "(SELECT id FROM product WHERE title LIKE ?))", TAG + "%");
        jdbcTemplate.update("DELETE FROM trade WHERE product_id IN (SELECT id FROM product WHERE title LIKE ?)", TAG + "%");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN (SELECT id FROM conversation WHERE product_id IN "
                + "(SELECT id FROM product WHERE title LIKE ?))", TAG + "%");
        jdbcTemplate.update("DELETE FROM conversation WHERE product_id IN (SELECT id FROM product WHERE title LIKE ?)", TAG + "%");
        jdbcTemplate.update("DELETE FROM favorite WHERE product_id IN (SELECT id FROM product WHERE title LIKE ?)", TAG + "%");
        jdbcTemplate.update("DELETE FROM product_audit WHERE product_id IN (SELECT id FROM product WHERE title LIKE ?)", TAG + "%");
        jdbcTemplate.update("DELETE FROM agent_audit_log WHERE product_id IN (SELECT id FROM product WHERE title LIKE ?)", TAG + "%");
        jdbcTemplate.update("DELETE FROM product WHERE title LIKE ?", TAG + "%");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN "
                + "(SELECT id FROM user WHERE username LIKE 'wantt%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'wantt%'");
    }

    // ------------------------------------------------------------------ 辅助

    /**
     * 求购帖入参（与出售共用同一个 DTO，只多一个 type）。
     *
     * <p>成色仍必填：求购场景下它表示"对成色的要求"（想要全新 / 不介意使用痕迹），
     * 不是没意义字段，因此不放开必填校验、也不给数据库加可空列。
     */
    private Map<String, Object> wantBody(String title, String description, String price) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "WANT");
        body.put("categoryId", childCategoryId);
        body.put("title", title);
        body.put("description", description);
        body.put("price", price);
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区图书馆门口");
        return body;
    }

    /** 公开列表 id 集合（{@code type} 传 null 表示不带该参数，用于验证"默认只返回出售"） */
    private Set<Long> publicIds(String type) {
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("keyword", TAG);
        query.put("pageSize", 50);
        if (type != null) {
            query.put("type", type);
        }
        ResponseEntity<Map> resp = getQueried("/products", query, null);
        assertEquals(200, code(resp), "公开列表应可访问: " + resp.getBody());
        List<?> records = asList(asMap(data(resp)).get("records"));
        return records.stream()
                .map(r -> ((Number) ((Map<?, ?>) r).get("id")).longValue())
                .collect(Collectors.toSet());
    }

    private Map<?, ?> findInList(String type, Long productId) {
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("keyword", TAG);
        query.put("pageSize", 50);
        query.put("type", type);
        ResponseEntity<Map> resp = getQueried("/products", query, null);
        assertEquals(200, code(resp));
        List<?> records = asList(asMap(data(resp)).get("records"));
        for (Object record : records) {
            Map<?, ?> map = (Map<?, ?>) record;
            if (((Number) map.get("id")).longValue() == productId) {
                return map;
            }
        }
        throw new AssertionError("列表里找不到商品 id=" + productId);
    }

    /** 上传一张真实的 2×2 PNG，返回后端给的 URL */
    private String uploadPng(String token) {
        try {
            BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, 0x3366FF);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);

            MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
            form.add("file", new ByteArrayResource(out.toByteArray()) {
                @Override
                public String getFilename() {
                    return "want-test.png";
                }
            });
            HttpHeaders headers = headers(token);
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);
            ResponseEntity<Map> resp = rest.exchange(url("/products/images"), HttpMethod.POST,
                    new HttpEntity<>(form, headers), Map.class);
            assertEquals(200, code(resp), "图片上传应成功: " + resp.getBody());
            return String.valueOf(asMap(data(resp)).get("url"));
        } catch (Exception e) {
            throw new AssertionError("生成/上传测试图片失败", e);
        }
    }

    private Long firstChildCategoryId() {
        List<Long> children = new ArrayList<>();
        ResponseEntity<Map> resp = get("/categories/tree", null);
        for (Object node : asList(data(resp))) {
            Map<?, ?> map = (Map<?, ?>) node;
            if (map.get("children") instanceof List<?> kids && !kids.isEmpty()) {
                children.add(((Number) ((Map<?, ?>) kids.get(0)).get("id")).longValue());
            }
        }
        return children.isEmpty() ? null : children.get(0);
    }

    private Map<String, Object> registerBody(String username) {
        Map<String, Object> body = new HashMap<>();
        body.put("username", username);
        body.put("password", PASSWORD);
        body.put("nickname", username + "_nick");
        body.put("college", "计算机学院");
        return body;
    }

    private String login(String username) {
        ResponseEntity<Map> resp = post("/auth/login", Map.of("username", username, "password", PASSWORD), null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "登录应成功: " + username);
        return (String) ((Map<?, ?>) data(resp)).get("token");
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api" + path;
    }

    private URI uri(String path, Map<String, Object> query) {
        org.springframework.web.util.UriComponentsBuilder builder =
                org.springframework.web.util.UriComponentsBuilder.fromHttpUrl(url(path));
        query.forEach((k, v) -> {
            if (v != null) {
                builder.queryParam(k, v);
            }
        });
        return builder.build().encode().toUri();
    }

    private HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return headers;
    }

    private ResponseEntity<Map> get(String path, String token) {
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private ResponseEntity<Map> getQueried(String path, Map<String, Object> query, String token) {
        return rest.exchange(uri(path, query), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private ResponseEntity<Map> post(String path, Object body, String token) {
        return exchange(HttpMethod.POST, path, body, token);
    }

    private ResponseEntity<Map> exchange(HttpMethod method, String path, Object body, String token) {
        HttpEntity<Object> entity = body == null
                ? new HttpEntity<>(headers(token))
                : new HttpEntity<>(body, headers(token));
        return rest.exchange(url(path), method, entity, Map.class);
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
