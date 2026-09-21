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

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4 商品发布、编辑、删除与图片 —— 集成测试（真实 HTTP 链路）。
 *
 * <p><b>P7 更新</b>：发布 / 编辑 / 重新申请上架会在同一事务内跑一次同步审核并<b>直接落终态</b>
 * （接口契约 §8.7、P7 开工指令参数 A）—— {@code PENDING_REVIEW} 与 {@code AI_REVIEWING}
 * 是事务内的瞬时态，HTTP 层永远观察不到。本类夹具内容干净（规则引擎 0 风险分），
 * 因此发布 / 编辑 / 重新申请返回的状态都是 {@code ON_SALE}；
 * {@code REJECTED / MANUAL_REVIEW} 分支与"未通过审核不公开"由 {@code ProductAuditTest} 锁定。
 *
 * <p>覆盖任务书列出的四条硬性测试要求：
 * <ol>
 *   <li><b>发布走完整审核链路 + 参数校验齐备</b> → {@link #publishSyncAuditsToTerminalState}
 *       <br>原 P4 断言"发布即待审核且不公开"；P7 起改为"发布即同步审核落终态"，
 *       干净夹具 → PASS → {@code ON_SALE}（公开可见）。"未审核不公开"由
 *       {@code ProductAuditTest} 用 REJECTED / MANUAL_REVIEW / 人造待审核态锁定。</li>
 *   <li><b>非本人不能编辑 / 删除他人商品</b> → {@link #ownerOnlyOnWriteOperations}</li>
 *   <li><b>上传非图片文件被拒</b> → {@link #imageUploadValidation}（含"伪造 Content-Type"这种硬骨头）</li>
 *   <li><b>价格为负数被拒</b> → {@link #publishSyncAuditsToTerminalState}</li>
 * </ol>
 *
 * <p>另外覆盖 P4 新增的状态规则：编辑重审、下架 / 重新申请上架、删除状态守卫、相册全量替换。
 *
 * <p>前提：MySQL 容器在 3308 运行。测试数据统一 {@code p4t} 前缀，@AfterAll 物理清理
 * （product 物理删除会级联删掉 product_image），上传的图片文件也一并删除。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductPublishImageTest {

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

    /** 与 campus.upload.url-prefix 默认值一致；用于从 URL 反推磁盘文件做清理 */
    private static final String URL_PREFIX = "/api/uploads";

    private static final String PASSWORD = "Test@123456";

    /** 一张真实的 1x1 透明 PNG（能被魔术字节校验认出是真图） */
    private static final byte[] PNG_1X1 = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);

    private final String userA = "p4t" + SUFFIX;
    private final String userB = "p4t" + Long.toString(SEED + 7919, 36);

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private Long categoryId;

    /** 主商品：发布 / 详情 / 图片 / 编辑重审 都在它身上做 */
    private Long mainProductId;
    /** 状态流转专用商品 */
    private Long statusProductId;
    /** 删除规则专用商品 */
    private Long deleteProductId;

    /** 本轮实际上传成功的图片 URL，@AfterAll 用来删磁盘文件 */
    private final List<String> uploadedUrls = new ArrayList<>();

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
        assertNotNull(categoryId, "应从公开分类树中取到一个可用分类（P1 已初始化 44 条）");
    }

    // ------------------------------------------------------------------ ② 发布即同步审核 + 参数校验

    @Test
    @Order(2)
    void publishSyncAuditsToTerminalState() {
        ResponseEntity<Map> resp = post("/products", productBody(categoryId, "P4 发布测试商品-" + SUFFIX), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功: " + resp.getBody());
        Map<?, ?> vo = asMap(data(resp));
        mainProductId = ((Number) vo.get("id")).longValue();

        // P7 同步审核：本夹具内容干净（规则引擎 0 风险分），发布直接落终态 ON_SALE
        assertEquals("ON_SALE", vo.get("status"), "P7：发布即同步审核，干净内容直接落为在售");
        assertEquals("在售", vo.get("statusLabel"), "状态必须带中文文案");

        // 库中的真值（不只看接口回显，避免"回显对了、落库错了"这类假通过）
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, mainProductId),
                "库中商品状态必须落为 ON_SALE（PENDING_REVIEW 只是事务内瞬时态，HTTP 层不可见）");
        assertNotNull(jdbcTemplate.queryForObject(
                "SELECT publish_time FROM product WHERE id = ?", LocalDateTime.class, mainProductId),
                "审核通过落终态时必须写 publish_time");

        // 审核通过即进入公开市场：他人与管理员都可见
        assertEquals(HttpStatus.OK, get("/products/" + mainProductId, tokenB).getStatusCode(),
                "审核通过的商品应公开可见（原 P4 的 403 等价证据已随同步审核失效）");
        assertEquals(HttpStatus.OK, get("/products/" + mainProductId, tokenAdmin).getStatusCode(),
                "管理员应能看到商品");

        // 价格为负 → 400
        Map<String, Object> negative = productBody(categoryId, "P4 负价商品-" + SUFFIX);
        negative.put("price", -1);
        assertEquals(HttpStatus.BAD_REQUEST, post("/products", negative, tokenA).getStatusCode(),
                "价格为负数必须被拒");

        // 必填项缺失（无标题）→ 400
        Map<String, Object> noTitle = productBody(categoryId, "");
        assertEquals(HttpStatus.BAD_REQUEST, post("/products", noTitle, tokenA).getStatusCode(),
                "商品名称为空必须被拒");

        // 分类不存在 → 410
        assertEquals(410, code(post("/products", productBody(99999999L, "幽灵分类-" + SUFFIX), tokenA)));

        // 我的商品分组统计：在售计数至少为 1（同步审核 PASS 直接到在售）
        ResponseEntity<Map> stats = get("/products/my/stats", tokenA);
        assertEquals(HttpStatus.OK, stats.getStatusCode(), "我的商品分组统计应可用");
        Map<?, ?> counts = asMap(data(stats));
        assertTrue(((Number) counts.get("ON_SALE")).longValue() >= 1, "在售分组计数应 >= 1");
        assertNotNull(counts.get("DRAFT"), "统计应包含全部状态键（无记录为 0），前端无需判空");
    }

    // ------------------------------------------------------------------ ③ 图片上传与校验

    @Test
    @Order(3)
    void imageUploadValidation() {
        // 1) 非图片文件（声明 text/plain）→ 400
        ResponseEntity<Map> textResp = uploadImage("/products/images", tokenA, "readme.txt", "text/plain",
                "这不是图片".getBytes());
        assertEquals(HttpStatus.BAD_REQUEST, textResp.getStatusCode(), "上传 txt 必须被拒");

        // 2) 伪造 Content-Type：内容仍是一段文本，却声明 image/png → 靠魔术字节识破
        ResponseEntity<Map> fakeResp = uploadImage("/products/images", tokenA, "fake.png", "image/png",
                "我其实不是 PNG".getBytes());
        assertEquals(HttpStatus.BAD_REQUEST, fakeResp.getStatusCode(), "伪装成 png 的文本必须被拒");
        assertTrue(String.valueOf(fakeResp.getBody()).contains("有效的图片"),
                "拒绝原因应指出文件内容不是有效图片: " + fakeResp.getBody());

        // 3) 未登录上传 → 401
        assertEquals(HttpStatus.UNAUTHORIZED,
                uploadImage("/products/images", null, "a.png", "image/png", PNG_1X1).getStatusCode(),
                "未登录不允许上传图片");

        // 4) 真实 PNG → 成功并返回可访问 URL
        ResponseEntity<Map> okResp = uploadImage("/products/images", tokenA, "ok.png", "image/png", PNG_1X1);
        assertEquals(HttpStatus.OK, okResp.getStatusCode(), "上传真实 PNG 应成功: " + okResp.getBody());
        String url1 = String.valueOf(asMap(data(okResp)).get("url"));
        assertTrue(url1.startsWith("/api/uploads/products/"), "返回的 URL 应是本站上传地址：" + url1);
        uploadedUrls.add(url1);

        // 5) 非法/外链图片地址写进商品 → 400
        Map<String, Object> withExternal = productBody(categoryId, "P4 外链图片-" + SUFFIX);
        withExternal.put("images", List.of("https://evil.example.com/a.png"));
        assertEquals(400, code(post("/products", withExternal, tokenA)),
                "非本系统上传的图片地址必须被拒");

        // 6) 把上传好的图片挂到商品（编辑 = 全量替换相册）
        Map<String, Object> edit = productBody(categoryId, "P4 发布测试商品-带图-" + SUFFIX);
        edit.put("images", List.of(url1));
        ResponseEntity<Map> editResp = put("/products/" + mainProductId, edit, tokenA);
        assertEquals(HttpStatus.OK, editResp.getStatusCode(), "编辑商品带图应成功: " + editResp.getBody());

        Map<?, ?> detail = asMap(data(get("/products/" + mainProductId, tokenA)));
        assertEquals(url1, detail.get("coverImage"), "相册非空且未显式指定主图时，第一张自动成为主图");
        List<?> images = asList(detail.get("images"));
        assertEquals(1, images.size(), "详情应返回 1 张相册图");

        // 7) 追加图片接口（POST /products/{id}/images）→ 相册变 2 张
        ResponseEntity<Map> append = uploadImage("/products/" + mainProductId + "/images", tokenA,
                "second.png", "image/png", PNG_1X1);
        assertEquals(HttpStatus.OK, append.getStatusCode(), "追加图片应成功: " + append.getBody());
        List<?> afterAppend = asList(asMap(data(append)).get("images"));
        assertEquals(2, afterAppend.size(), "追加后相册应有 2 张图");
        afterAppend.forEach(item -> uploadedUrls.add(String.valueOf(((Map<?, ?>) item).get("url"))));

        // 8) 非本人给他人商品传图 → 403
        assertEquals(HttpStatus.FORBIDDEN,
                uploadImage("/products/" + mainProductId + "/images", tokenB, "x.png", "image/png", PNG_1X1)
                        .getStatusCode(),
                "不能给他人商品上传图片");
    }

    // ------------------------------------------------------------------ ④ 越权 + 编辑重审

    @Test
    @Order(4)
    void ownerOnlyOnWriteOperations() {
        Map<String, Object> body = productBody(categoryId, "B 篡改-" + SUFFIX);

        // B 改 / 删 / 改状态 A 的商品 → 全 403
        assertEquals(HttpStatus.FORBIDDEN, put("/products/" + mainProductId, body, tokenB).getStatusCode(),
                "他人编辑商品必须 403");
        assertEquals(HttpStatus.FORBIDDEN, delete("/products/" + mainProductId, tokenB).getStatusCode(),
                "他人删除商品必须 403");
        Map<String, Object> offShelf = new LinkedHashMap<>();
        offShelf.put("status", "OFF_SHELF");
        assertEquals(HttpStatus.FORBIDDEN,
                put("/products/" + mainProductId + "/status", offShelf, tokenB).getStatusCode(),
                "他人变更商品状态必须 403");

        // 编辑重审规则（P4 定"编辑即重审"、P7 接手落终态）：先把商品人为置为在售 + 写入拒绝原因，
        // 再编辑 —— 应重跑审核并清空历史拒绝原因；夹具内容干净 → 重审 PASS → 直接回到在售
        prepareStatus(mainProductId, "ON_SALE");
        jdbcTemplate.update("UPDATE product SET reject_reason = ? WHERE id = ?", "历史拒绝原因", mainProductId);

        ResponseEntity<Map> editResp = put("/products/" + mainProductId,
                productBody(categoryId, "P4 编辑后重审-" + SUFFIX), tokenA);
        assertEquals(HttpStatus.OK, editResp.getStatusCode(), "本人编辑应成功");

        Map<?, ?> vo = asMap(data(editResp));
        assertEquals("ON_SALE", vo.get("status"), "干净内容被编辑后重审应直接 PASS 回到在售");
        assertNull(vo.get("rejectReason"), "重新提交后应清空历史拒绝原因（注意：updateById 清不掉，靠 UpdateWrapper）");
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, mainProductId), "库中状态也必须是在售");
        assertNull(jdbcTemplate.queryForObject(
                "SELECT reject_reason FROM product WHERE id = ?", String.class, mainProductId),
                "库中拒绝原因必须被真正清空（null，而不是留着旧值）");
    }

    // ------------------------------------------------------------------ ⑤ 状态流转 + 删除守卫

    @Test
    @Order(5)
    void statusTransitionAndDeleteRules() {
        statusProductId = createProduct("P4 状态流转-" + SUFFIX);
        deleteProductId = createProduct("P4 删除规则-" + SUFFIX);
        assertNotNull(statusProductId);
        assertNotNull(deleteProductId);
        // P7：发布即同步审核，干净内容直接落 ON_SALE
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, statusProductId),
                "发布经同步审核应直接落为在售");

        Map<String, Object> toOffShelf = new LinkedHashMap<>();
        toOffShelf.put("status", "OFF_SHELF");
        Map<String, Object> toPending = new LinkedHashMap<>();
        toPending.put("status", "PENDING_REVIEW");
        Map<String, Object> toOnSale = new LinkedHashMap<>();
        toOnSale.put("status", "ON_SALE");

        // 在售商品不允许卖家直接"送审"：PENDING_REVIEW 只能由下架后的重新申请上架触发
        // （否则审核入口就不止审核链路一处，总指令第四十三条的"唯一上架入口"会被绕开）
        assertEquals(400, code(put("/products/" + statusProductId + "/status", toPending, tokenA)),
                "在售商品不允许直接置回待审核");

        // 在售 → 下架：允许（卖家自主动作，不触发审核）
        prepareStatus(statusProductId, "ON_SALE");
        ResponseEntity<Map> offResp = put("/products/" + statusProductId + "/status", toOffShelf, tokenA);
        assertEquals(HttpStatus.OK, offResp.getStatusCode(), "在售商品下架应成功: " + offResp.getBody());
        assertEquals("OFF_SHELF", asMap(data(offResp)).get("status"), "下架后状态应为 OFF_SHELF");
        assertEquals("OFF_SHELF", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, statusProductId));

        // 已下架 → 重新申请上架：允许 —— 触发重审（P7），干净内容直接落回在售
        ResponseEntity<Map> reResp = put("/products/" + statusProductId + "/status", toPending, tokenA);
        assertEquals(HttpStatus.OK, reResp.getStatusCode(), "已下架商品重新申请上架应成功: " + reResp.getBody());
        assertEquals("ON_SALE", asMap(data(reResp)).get("status"), "重新申请上架重审通过应落回在售");
        assertEquals("ON_SALE", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, statusProductId),
                "库中状态必须是 ON_SALE（重审在同一事务内完成）");

        // 关键防线（P4 定、P7 仍成立）：不允许把待审核直接改成在售（否则等于绕过整套审核）
        prepareStatus(statusProductId, "PENDING_REVIEW");
        assertEquals(400, code(put("/products/" + statusProductId + "/status", toOnSale, tokenA)),
                "禁止把审核中的商品直接置为在售");

        // 删除守卫：在售必须先下架
        prepareStatus(deleteProductId, "ON_SALE");
        ResponseEntity<Map> onSaleDelete = delete("/products/" + deleteProductId, tokenA);
        assertEquals(409, code(onSaleDelete), "在售商品不允许直接删除");
        assertTrue(String.valueOf(onSaleDelete.getBody()).contains("下架"), "提示应引导先下架");

        // 交易中 / 已售出：编辑与删除都锁死
        prepareStatus(deleteProductId, "TRADING");
        assertEquals(409, code(delete("/products/" + deleteProductId, tokenA)), "交易中商品不允许删除");
        assertEquals(409, code(put("/products/" + deleteProductId,
                productBody(categoryId, "改交易中商品"), tokenA)), "交易中商品不允许编辑");

        prepareStatus(deleteProductId, "SOLD");
        assertEquals(409, code(delete("/products/" + deleteProductId, tokenA)), "已售出商品不允许删除");

        // 下架态可以删除
        prepareStatus(deleteProductId, "OFF_SHELF");
        assertEquals(HttpStatus.OK, delete("/products/" + deleteProductId, tokenA).getStatusCode(),
                "已下架商品应可删除");
        assertEquals(HttpStatus.GONE, get("/products/" + deleteProductId, tokenA).getStatusCode(),
                "已删除商品详情应 410");
        deleteProductId = null;

        // 待审核态可删除（等价于发布者撤回申请）
        assertEquals(HttpStatus.OK, delete("/products/" + statusProductId, tokenA).getStatusCode(),
                "待审核商品应可删除（撤回申请）");
        statusProductId = null;
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() throws IOException {
        // 物理删除商品会级联清掉 product_image（fk_pimage_product ... ON DELETE CASCADE）
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p4t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p4t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p4t%'");

        // 删掉本轮上传的图片文件，避免 uploads/ 越堆越多
        Path root = Paths.get("uploads").toAbsolutePath().normalize();
        for (String url : uploadedUrls) {
            if (url == null || !url.startsWith(URL_PREFIX + "/")) {
                continue;
            }
            Path file = root.resolve(url.substring((URL_PREFIX + "/").length()));
            Files.deleteIfExists(file);
        }
        // 顺带清掉本轮留下的空日期目录（删不掉说明还有别的文件，忽略即可）
        try (var dirs = Files.list(root.resolve("products"))) {
            dirs.filter(Files::isDirectory).forEach(dir -> {
                try (var files = Files.list(dir)) {
                    if (files.findAny().isEmpty()) {
                        Files.deleteIfExists(dir);
                    }
                } catch (IOException ignored) {
                    // 目录清理是尽力而为，失败不影响测试结论
                }
            });
        } catch (IOException ignored) {
            // products 目录可能根本不存在（本类没有成功上传过任何文件）
        }
    }

    // ------------------------------------------------------------------ 工具方法

    /**
     * 直接改库来"造"出某个前置状态（沿用 P3~P6 的做法，待 P11 换真实链路后清理）。
     * P7 起发布即同步审核直接落终态，"待审核 / 交易中"这类中间态只能这样显式造出来。
     */
    private void prepareStatus(Long productId, String status) {
        jdbcTemplate.update("UPDATE product SET status = ? WHERE id = ?", status, productId);
    }

    private Long createProduct(String title) {
        ResponseEntity<Map> resp = post("/products", productBody(categoryId, title), tokenA);
        if (resp.getStatusCode() != HttpStatus.OK) {
            return null;
        }
        return ((Number) asMap(data(resp)).get("id")).longValue();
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

    private Map<String, Object> productBody(Long categoryId, String title) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", categoryId);
        body.put("title", title);
        body.put("description", "P4 集成测试商品描述");
        body.put("price", new BigDecimal("88.00"));
        body.put("originalPrice", new BigDecimal("199.00"));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");
        return body;
    }

    /** multipart 上传：以 Resource 作为 part 值，Spring 才会按 multipart/form-data 发送 */
    private ResponseEntity<Map> uploadImage(String path, String token, String filename,
                                            String contentType, byte[] bytes) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.parseMediaType(contentType));
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        body.add("file", new HttpEntity<>(resource, partHeaders));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        if (token != null) {
            headers.set("Authorization", "Bearer " + token);
        }
        return rest.exchange(url(path), HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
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

    private ResponseEntity<Map> delete(String path, String token) {
        return rest.exchange(url(path), HttpMethod.DELETE, new HttpEntity<>(headers(token)), Map.class);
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
