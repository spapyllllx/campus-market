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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3 分类与商品基础集成测试 —— 走真实 HTTP 链路（过滤链 + 控制器 + 服务 + 数据库）。
 *
 * <p>P3 三条硬性测试要求（任务书）与对应用例：
 * <ol>
 *   <li><b>分类名唯一约束生效</b> → {@link #duplicateCategoryNameRejected}</li>
 *   <li><b>删除被商品引用的分类有保护策略</b> → {@link #deleteReferencedCategoryRejected}</li>
 *   <li><b>非管理员不能建分类</b> → {@link #nonAdminCannotCreateCategory}</li>
 * </ol>
 *
 * <p>另覆盖商品基础链路：发布 → 我的列表 → 详情 → 编辑 → 删除，
 * 以及越权防护（他人商品 403）与非法分类（不存在 / 停用）校验。
 *
 * <p><b>状态口径演进（务必连起来读）</b>：
 * P3 发布落 {@code DRAFT} → P4 改为落 {@code PENDING_REVIEW} → <b>P7 起发布即同步审核</b>，
 * 商品在发布请求内就跑完审核并落到终态（本类夹具内容干净，故为 {@code ON_SALE}）。
 * 因此本类中"发布即待审核"的断言已同步为"发布即通过上架"；
 * 凡需要"待审核 / 已下架"这类前置状态的用例，一律用 {@link #prepareStatus} 显式造出来
 * （真实审核链路的行为由 P7 的 {@code ProductAuditTest} 验收）。
 *
 * <p>前提：MySQL 容器在 3308 运行，schema.sql 与 init_data.sql 已执行。
 * 测试数据统一 p3t_ 前缀，@AfterAll 物理清理，不留脏数据。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CategoryProductTest {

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

    /** 纳秒种子转 36 进制，保证多轮跑测试不撞历史数据（用户名 3~20 位限制） */
    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);

    private final String userA = "p3t" + SUFFIX;
    private final String userB = "p3t" + Long.toString(SEED + 104729, 36);

    /** 本测试自建分类的 code 前缀（category 表 code 全局唯一，必须带种子） */
    private final String codePrefix = "p3t" + SUFFIX.substring(0, Math.min(4, SUFFIX.length())) + "_";

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private Long parentCatId;
    private Long childCatId;
    private Long disabledCatId;
    private Long deletableCatId;

    private Long productAId;

    // ------------------------------------------------------------------ ① 准备：登录 + 公开分类树

    @Test
    @Order(1)
    void loginAndPublicTree() {
        // 注册两个普通用户
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册用户A");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册用户B");

        // 登录 A / B / 管理员（管理员密码来自 campus.admin.password 配置，与普通用户口令不同）
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        tokenAdmin = login(adminUsername, adminPassword);

        // 未登录访问公开分类树：P3 白名单应放行
        ResponseEntity<Map> resp = get("/categories/tree", null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "公开分类树必须无需登录可访问");
        List<?> tree = asList(data(resp));
        assertFalse(tree.isEmpty(), "P1 已初始化 44 条分类，公开树不应为空");
        // 一级节点应有 children 字段（空列表而非缺失）
        Map<?, ?> first = (Map<?, ?>) tree.get(0);
        assertTrue(first.containsKey("children"), "树节点应带 children 字段");
    }

    // ------------------------------------------------------------------ ② 管理员创建/修改分类 + 名称唯一

    @Test
    @Order(2)
    void adminCreateCategoryAndUniqueName() {
        // 创建一级分类
        Map<String, Object> parent = categoryBody("测试一级分类" + SUFFIX, codePrefix + "root", 0L, null);
        ResponseEntity<Map> created = post("/admin/categories", parent, tokenAdmin);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "管理员创建一级分类应成功: " + created.getBody());
        parentCatId = idOf(data(created));
        assertNotNull(parentCatId);

        // 同级同名 → 409（分类名唯一约束生效）
        Map<String, Object> dupName = categoryBody("测试一级分类" + SUFFIX, codePrefix + "root2", 0L, null);
        ResponseEntity<Map> dupResp = post("/admin/categories", dupName, tokenAdmin);
        assertEquals(409, code(dupResp), "同级同名分类必须被拒（分类名唯一）");

        // 同名不同级 → 允许（name 唯一性是"同级"口径）
        Map<String, Object> child = categoryBody("测试二级分类" + SUFFIX, codePrefix + "child", parentCatId, null);
        ResponseEntity<Map> childResp = post("/admin/categories", child, tokenAdmin);
        assertEquals(HttpStatus.OK, childResp.getStatusCode(), "不同级同名不冲突，二级创建应成功");
        childCatId = idOf(data(childResp));
        assertNotNull(childCatId);

        // 同级同 code → 409（编码全局唯一）
        Map<String, Object> dupCode = categoryBody("另一个名字" + SUFFIX, codePrefix + "child", 0L, null);
        assertEquals(409, code(post("/admin/categories", dupCode, tokenAdmin)), "分类编码全局唯一");

        // 三级结构禁止：把二级分类当父分类 → 400
        Map<String, Object> grandChild = categoryBody("三级分类" + SUFFIX, codePrefix + "gc", childCatId, null);
        assertEquals(400, code(post("/admin/categories", grandChild, tokenAdmin)), "只允许两级分类");

        // 停用分类（创建时直接 DISABLED）
        Map<String, Object> disabled = categoryBody("停用分类" + SUFFIX, codePrefix + "off", 0L, "DISABLED");
        ResponseEntity<Map> disabledResp = post("/admin/categories", disabled, tokenAdmin);
        assertEquals(HttpStatus.OK, disabledResp.getStatusCode());
        disabledCatId = idOf(data(disabledResp));

        // 修改分类：改名 + 停用
        Map<String, Object> rename = categoryBody("测试一级改名" + SUFFIX, codePrefix + "root", 0L, "ENABLED");
        ResponseEntity<Map> upd = put("/admin/categories/" + parentCatId, rename, tokenAdmin);
        assertEquals(HttpStatus.OK, upd.getStatusCode(), "管理员修改分类应成功");

        // 一个无引用、专门用来测"可删除"的分类
        Map<String, Object> deletable = categoryBody("可删除分类" + SUFFIX, codePrefix + "del", 0L, null);
        ResponseEntity<Map> delResp = post("/admin/categories", deletable, tokenAdmin);
        assertEquals(HttpStatus.OK, delResp.getStatusCode());
        deletableCatId = idOf(data(delResp));
    }

    // ------------------------------------------------------------------ ③ 非管理员不能建分类

    @Test
    @Order(3)
    void nonAdminCannotCreateCategory() {
        Map<String, Object> body = categoryBody("越权分类" + SUFFIX, codePrefix + "hack", 0L, null);

        // 未登录 → 401
        ResponseEntity<Map> anon = post("/admin/categories", body, null);
        assertEquals(HttpStatus.UNAUTHORIZED, anon.getStatusCode(), "未登录创建分类应 401");

        // 普通用户 → 403（两层防护：路径级 hasRole + 方法级 requireAdmin）
        ResponseEntity<Map> user = post("/admin/categories", body, tokenA);
        assertEquals(HttpStatus.FORBIDDEN, user.getStatusCode(), "普通用户创建分类必须 403");
        assertEquals(403, code(user));

        // 普通用户访问公开树没问题，但管理员树（含停用）不行
        assertEquals(HttpStatus.FORBIDDEN, get("/admin/categories/tree", tokenA).getStatusCode());
        assertEquals(HttpStatus.OK, get("/admin/categories/tree", tokenAdmin).getStatusCode());
    }

    // ------------------------------------------------------------------ ④ 删除保护：被引用 / 有子分类 / 正常删除

    @Test
    @Order(4)
    void deleteReferencedCategoryRejected() {
        // 用户 A 在测试二级分类下发布一件商品
        productAId = createProduct(tokenA, childCatId, "测试商品A-" + SUFFIX);
        assertNotNull(productAId, "商品应发布成功");

        // 删除被商品引用的分类 → 409
        ResponseEntity<Map> refResp = delete("/admin/categories/" + childCatId, tokenAdmin);
        assertEquals(409, code(refResp), "被商品引用的分类必须禁止删除: " + refResp.getBody());
        assertTrue(String.valueOf(refResp.getBody()).contains("商品"), "拒绝原因应提示被商品引用");

        // 删除有子分类的一级分类 → 409
        ResponseEntity<Map> parentResp = delete("/admin/categories/" + parentCatId, tokenAdmin);
        assertEquals(409, code(parentResp), "存在子分类的一级分类必须禁止删除");

        // 删除无引用无子分类的分类 → 成功，且公开树中消失
        ResponseEntity<Map> okResp = delete("/admin/categories/" + deletableCatId, tokenAdmin);
        assertEquals(HttpStatus.OK, okResp.getStatusCode(), "无引用分类应可删除");
        assertFalse(treeContainsId(get("/categories/tree", null), deletableCatId),
                "删除后公开树不应再出现该分类");

        // 停用分类不出现在公开树，但管理员树可见
        assertFalse(treeContainsId(get("/categories/tree", null), disabledCatId), "停用分类不应出现在公开树");
        assertTrue(treeContainsId(get("/admin/categories/tree", tokenAdmin), disabledCatId),
                "停用分类应在管理员树可见");
    }

    // ------------------------------------------------------------------ ⑤ 商品 CRUD 全链路

    @Test
    @Order(5)
    void productCrudFlow() {
        // 详情：本人可见，带分类名与状态文案
        ResponseEntity<Map> detail = get("/products/" + productAId, tokenA);
        assertEquals(HttpStatus.OK, detail.getStatusCode());
        Map<?, ?> vo = asMap(data(detail));
        // P7：发布即同步审核 —— 本夹具的商品内容干净（描述含标题实词、价格正常），
        // 审核结论为 PASS，发布返回时商品已直接落在售，不再有"停在待审核"的中间态
        assertEquals("ON_SALE", vo.get("status"), "P7 起发布即同步审核，干净商品发布后直接通过并上架");
        assertEquals("在售", vo.get("statusLabel"), "状态必须带中文文案");
        assertEquals(userA + "_nick", vo.get("sellerNickname"), "详情应带卖家昵称");
        assertNotNull(vo.get("categoryName"), "详情应带分类名");

        // 我的商品列表
        ResponseEntity<Map> myList = get("/products/my?pageNum=1&pageSize=10", tokenA);
        assertEquals(HttpStatus.OK, myList.getStatusCode());
        Map<?, ?> page = asMap(data(myList));
        assertTrue(((Number) page.get("total")).longValue() >= 1, "我的商品列表应有记录");

        // 编辑（P7：编辑即重审，同一事务内重新出结论；本夹具内容仍干净 → 重新通过，仍在售）
        Map<String, Object> upd = productBody(childCatId, "测试商品A-改" + SUFFIX);
        ResponseEntity<Map> updResp = put("/products/" + productAId, upd, tokenA);
        assertEquals(HttpStatus.OK, updResp.getStatusCode(), "本人编辑商品应成功");
        assertEquals("测试商品A-改" + SUFFIX, asMap(data(updResp)).get("title"));

        // 删除（逻辑删除）。P4 删除守卫：在售商品必须先下架，故这里显式造出"已下架"前置状态
        prepareStatus(productAId, "OFF_SHELF");
        assertEquals(HttpStatus.OK, delete("/products/" + productAId, tokenA).getStatusCode());

        // 删除后详情 → 410
        ResponseEntity<Map> gone = get("/products/" + productAId, tokenA);
        assertEquals(HttpStatus.GONE, gone.getStatusCode(), "已删除商品详情应 410");
        productAId = null; // 已删除，无需清理
    }

    // ------------------------------------------------------------------ ⑥ 越权与非法分类

    @Test
    @Order(6)
    void productOwnerOnlyAndCategoryValidation() {
        // A 再发一件商品（挂在二级分类），B 尝试操作
        Long pid = createProduct(tokenA, childCatId, "越权测试商品-" + SUFFIX);

        // B 改 A 的商品 → 403
        ResponseEntity<Map> bUpdate = put("/products/" + pid, productBody(childCatId, "B 篡改"), tokenB);
        assertEquals(HttpStatus.FORBIDDEN, bUpdate.getStatusCode(), "他人编辑商品必须 403");
        assertEquals(403, code(bUpdate));

        // B 删 A 的商品 → 403
        assertEquals(HttpStatus.FORBIDDEN, delete("/products/" + pid, tokenB).getStatusCode());

        // B 看 A 的商品详情 → 403
        // P5 起可见性随状态变化；2026-11-18 起 ON_SALE 任何人可看、TRADING 仅买卖双方/管理员，
        // 其余状态仅本人 / 管理员可见。
        // 这里验的是"非公开商品不外泄"，所以显式造出"待审核"前置状态 ——
        // P7 起发布即同步审核，本夹具商品发布后会直接落到售，不再天然停在待审核。
        prepareStatus(pid, "PENDING_REVIEW");
        assertEquals(HttpStatus.FORBIDDEN, get("/products/" + pid, tokenB).getStatusCode());

        // 管理员可以看（requireOwner 对管理员放行）
        assertEquals(HttpStatus.OK, get("/products/" + pid, tokenAdmin).getStatusCode());

        // 非法分类：不存在 → 410
        assertEquals(410, code(post("/products", productBody(99999999L, "幽灵分类商品"), tokenA)));

        // 停用分类 → 409
        assertEquals(409, code(post("/products", productBody(disabledCatId, "停用分类商品"), tokenA)),
                "停用分类不允许被新商品选择");

        // 价格为负 → 400（@DecimalMin）
        Map<String, Object> negative = productBody(childCatId, "负价商品");
        negative.put("price", -1);
        assertEquals(HttpStatus.BAD_REQUEST, post("/products", negative, tokenA).getStatusCode());

        // 清理本用例商品
        assertEquals(HttpStatus.OK, delete("/products/" + pid, tokenA).getStatusCode());
        productAId = null;
    }

    // ------------------------------------------------------------------ 清理与工具

    @AfterAll
    void cleanUp() {
        // 先删子表引用（商品没有子表外键问题，但保持彻底）
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p3t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p3t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p3t%'");
        // 本测试创建的分类（code 带种子前缀，必能唯一定位）
        jdbcTemplate.update("DELETE FROM category WHERE code LIKE ?", codePrefix + "%");
    }

    private Map<String, Object> registerBody(String username) {
        Map<String, Object> body = new HashMap<>();
        body.put("username", username);
        body.put("password", PASSWORD);
        body.put("nickname", username + "_nick");
        body.put("college", "计算机学院");
        return body;
    }

    private Map<String, Object> categoryBody(String name, String code, Long parentId, String status) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("code", code);
        body.put("parentId", parentId);
        body.put("sortOrder", 999);
        if (status != null) {
            body.put("status", status);
        }
        return body;
    }

    private Map<String, Object> productBody(Long categoryId, String title) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", categoryId);
        body.put("title", title);
        body.put("description", "P3 集成测试商品描述");
        body.put("price", new BigDecimal("88.00"));
        body.put("originalPrice", new BigDecimal("199.00"));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");
        return body;
    }

    private Long createProduct(String token, Long categoryId, String title) {
        ResponseEntity<Map> resp = post("/products", productBody(categoryId, title), token);
        if (resp.getStatusCode() != HttpStatus.OK) {
            return null;
        }
        return idOf(data(resp));
    }

    /**
     * 直接改库"造"出某个商品状态（前置夹具，不是被测行为）。
     *
     * <p><b>P7 起发布即同步审核</b>，商品在发布请求返回时就已经是审核后的终态
     * （本类夹具的内容是干净的，所以会落到 {@code ON_SALE}），
     * 不再存在"停在待审核"的可观察中间态。因此凡需要"待审核 / 已下架"等前置状态的用例，
     * 都只能在这里显式造出来。真实链路的审核行为由 P7 的 {@code ProductAuditTest} 负责验收。
     */
    private void prepareStatus(Long productId, String status) {
        jdbcTemplate.update("UPDATE product SET status = ? WHERE id = ?", status, productId);
    }

    @SuppressWarnings("unchecked")
    private boolean treeContainsId(ResponseEntity<Map> resp, Long id) {
        List<?> tree = asList(data(resp));
        List<Object> stack = new ArrayList<>(tree);
        while (!stack.isEmpty()) {
            Object node = stack.remove(0);
            if (!(node instanceof Map<?, ?> map)) {
                continue;
            }
            if (((Number) map.get("id")).longValue() == id) {
                return true;
            }
            Object children = map.get("children");
            if (children instanceof List<?> list) {
                stack.addAll(list);
            }
        }
        return false;
    }

    private String login(String username, String password) {
        ResponseEntity<Map> resp = post("/auth/login", Map.of("username", username, "password", password), null);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "登录应成功: " + username);
        return (String) ((Map<?, ?>) data(resp)).get("token");
    }

    private Long idOf(Object data) {
        return ((Number) asMap(data).get("id")).longValue();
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

    @SuppressWarnings("unchecked")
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
