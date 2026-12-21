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
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6 商品收藏与个人商品管理 —— 集成测试（真实 HTTP 链路）。
 *
 * <p>覆盖任务书与 P6 启动指令点名的验收要求：
 * <ol>
 *   <li><b>防重复收藏</b> → {@link #favoriteIsIdempotentAndCountStaysConsistent}
 *       （重复 POST 不报错、库里只有 1 行、计数不重复累加；重复 DELETE 不把计数减成负数）；</li>
 *   <li><b>非法收藏被拒</b> → {@link #onlyPublicNonOwnProductCanBeFavorited}
 *       （非公开状态 409、自己的商品 409、不存在 410 —— 收藏接口不得成为绕开可见性的旁路）；</li>
 *   <li><b>越权不可达</b> → {@link #ownershipAndLoginAreEnforced}
 *       （未登录 401；只能查自己的收藏，传 userId 也无效；商品被删后收藏行被清理）；</li>
 *   <li><b>「我的收藏」保留失效条目并给出原因</b> → {@link #myFavoritesKeepsUnavailableEntries}；</li>
 *   <li><b>收藏不影响浏览量</b> → {@link #favoriteDoesNotInflateViewCount}
 *       （写操作后的回读必须走 reloadDetail —— P5 关键决策 4 在 P6 的延续）；</li>
 *   <li><b>计数真实落库</b> → 所有计数断言都回库核对
 *       （P4 吃过"接口 200 但库没变"的亏，只看接口回显查不出问题）。</li>
 * </ol>
 *
 * <p><b>测试隔离手段</b>：数据库是本机长期运行的实例，其他测试类/冒烟脚本/并行会话的数据都可能在库里。
 * 因此本类所有账号用 {@code p6t} 前缀（P6 约定），所有断言都用本次运行唯一的 {@code TAG}
 * 或明确的商品 id 收敛，不依赖"库是空的"这个前提。
 *
 * <p>清理：@AfterAll 物理删除本类产生的收藏、商品与用户。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FavoriteTest {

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

    private static final String TAG = "P6T" + SUFFIX;

    /** 收藏人（买家视角） */
    private final String userA = "p6t" + SUFFIX;
    /** 卖家（发布商品的人） */
    private final String userB = "p6t" + Long.toString(SEED + 7717, 36);
    /** 第二个收藏人：用来验证"两个不同用户收藏同一件商品，计数真的累加"。
     *  不能用 B —— B 是这些商品的卖家，收藏自己的商品本来就该 409（这正是参数 C 的规则）。 */
    private final String userC = "p6t" + Long.toString(SEED + 3391, 36);

    private String tokenA;
    private String tokenB;
    private String tokenC;
    private String tokenAdmin;

    private Long childCategoryId;

    /** B 发布的、用来被 A 收藏的商品 */
    private Long publicId;        // ON_SALE，主用
    private Long secondPublicId;  // ON_SALE，用于排序与分页
    private Long toBeSoldId;      // 先 ON_SALE 被收藏，后改 SOLD
    private Long toBeOffShelfId;  // 先 ON_SALE 被收藏，后改 OFF_SHELF
    private Long pendingId;       // PENDING_REVIEW，不可收藏

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册收藏用户");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册卖家用户");
        assertEquals(200, code(post("/auth/register", registerBody(userC), null)), "注册第二个收藏用户");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        tokenC = login(userC, PASSWORD);
        tokenAdmin = login(adminUsername, adminPassword);

        ResponseEntity<Map> resp = get("/categories/tree", null);
        for (Object node : asList(data(resp))) {
            Map<?, ?> map = (Map<?, ?>) node;
            Object kids = map.get("children");
            if (kids instanceof List<?> list && !list.isEmpty()) {
                childCategoryId = ((Number) ((Map<?, ?>) list.get(0)).get("id")).longValue();
                break;
            }
        }
        assertNotNull(childCategoryId, "P1 初始化了 44 条分类，应能取到一个二级分类");
    }

    // ------------------------------------------------------------------ ② 幂等 + 计数一致性

    /**
     * 任务书第 2 条（防重）与启动指令"服务层要处理唯一键冲突"。
     *
     * <p>三件事一起验：① 重复收藏只有 1 行；② 计数只 +1；③ 重复取消不会把计数减成负数。
     * 每步都回库核对真值 —— 只看接口回显的话，"回显对了但库没动"这种缺陷查不出来。
     */
    @Test
    @Order(2)
    void favoriteIsIdempotentAndCountStaysConsistent() {
        publicId = createProductAsSeller(TAG + " 可收藏的机械键盘", "150.00");
        prepareStatus(publicId, "ON_SALE");
        resetFavoriteCount(publicId);

        // ---------- 首次收藏 ----------
        ResponseEntity<Map> first = post("/products/" + publicId + "/favorite", null, tokenA);
        assertEquals(HttpStatus.OK, first.getStatusCode(), "收藏应成功：" + first.getBody());
        Map<?, ?> vo = asMap(data(first));
        assertTrue(Boolean.TRUE.equals(vo.get("favorited")), "返回的 favorited 应为 true");
        assertEquals(1, ((Number) vo.get("favoriteCount")).intValue(), "返回的收藏数应为 1");

        assertEquals(1, favoriteRows(userA, publicId), "库中应恰好 1 行收藏记录");
        assertEquals(1, favoriteCount(publicId), "库中 product.favorite_count 应为 1");

        // ---------- 重复收藏：幂等，不报错、不新增行、计数不变 ----------
        for (int i = 0; i < 3; i++) {
            ResponseEntity<Map> again = post("/products/" + publicId + "/favorite", null, tokenA);
            assertEquals(HttpStatus.OK, again.getStatusCode(),
                    "重复收藏必须返回成功（幂等），不能 409/500：" + again.getBody());
            assertEquals(1, ((Number) asMap(data(again)).get("favoriteCount")).intValue(),
                    "重复收藏不能让计数累加");
        }
        assertEquals(1, favoriteRows(userA, publicId), "重复收藏不得产生第二行");
        assertEquals(1, favoriteCount(publicId), "库中计数应仍为 1");

        // ---------- 别人收藏同一件商品：计数应真实累加 ----------
        assertEquals(HttpStatus.OK, post("/products/" + publicId + "/favorite", null, tokenC).getStatusCode());
        assertEquals(2, favoriteCount(publicId), "两个不同用户收藏，计数应为 2");

        // ---------- 取消收藏 ----------
        ResponseEntity<Map> removed = delete("/products/" + publicId + "/favorite", tokenA);
        assertEquals(HttpStatus.OK, removed.getStatusCode(), "取消收藏应成功：" + removed.getBody());
        assertFalse(Boolean.TRUE.equals(asMap(data(removed)).get("favorited")), "取消后 favorited 应为 false");
        assertEquals(0, favoriteRows(userA, publicId), "A 的收藏行应被物理删除");
        assertEquals(1, favoriteCount(publicId), "取消一个收藏后计数应回到 1");

        // ---------- 重复取消：幂等，且不会把计数减成负数 ----------
        for (int i = 0; i < 3; i++) {
            assertEquals(HttpStatus.OK, delete("/products/" + publicId + "/favorite", tokenA).getStatusCode(),
                    "重复取消收藏必须返回成功（幂等）");
        }
        assertEquals(1, favoriteCount(publicId), "重复取消不能把别人的收藏计数减掉");

        // 极端情况：无人收藏时反复取消，计数不得为负
        assertEquals(HttpStatus.OK, delete("/products/" + publicId + "/favorite", tokenC).getStatusCode());
        assertEquals(0, favoriteCount(publicId));
        assertEquals(HttpStatus.OK, delete("/products/" + publicId + "/favorite", tokenC).getStatusCode());
        assertEquals(0, favoriteCount(publicId), "计数不得被减成负数");

        // ---------- 详情接口应如实回显收藏数 ----------
        Map<?, ?> detail = asMap(data(get("/products/" + publicId, null)));
        assertEquals(0, ((Number) detail.get("favoriteCount")).intValue());
        assertFalse(Boolean.TRUE.equals(detail.get("favorited")), "游客的 favorited 恒为 false（不是 null）");
    }

    // ------------------------------------------------------------------ ③ 可收藏范围

    /**
     * 启动指令参数 B / C：<b>只有公开状态（2026-11-18 起仅「在售」）且非本人</b>的商品可收藏；
     * 交易中商品仅其进行中交易的买卖双方可收藏。
     *
     * <p>这条是"收藏不能成为绕开可见性的旁路"的落点：
     * 待审核 / 审核拒绝 / 人工复核中的商品，普通用户在公开市场里根本看不到，
     * 如果能靠收藏接口把它捞出来（哪怕只捞到"已收藏"这个布尔值），可见性规则就被旁路了。
     */
    @Test
    @Order(3)
    void onlyPublicNonOwnProductCanBeFavorited() {
        pendingId = createProductAsSeller(TAG + " 待审核的耳机", "20.00");
        // P7 起发布即同步审核，商品不再停在 PENDING_REVIEW（本夹具内容会落到 MANUAL_REVIEW），
        // 故这里显式造出"待审核"前置状态
        prepareStatus(pendingId, "PENDING_REVIEW");
        assertEquals("PENDING_REVIEW", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, pendingId));

        Long rejected = createProductAsSeller(TAG + " 被拒商品", "30.00");
        prepareStatus(rejected, "REJECTED");
        Long manual = createProductAsSeller(TAG + " 人工复核商品", "40.00");
        prepareStatus(manual, "MANUAL_REVIEW");
        Long sold = createProductAsSeller(TAG + " 已售出商品", "60.00");
        prepareStatus(sold, "SOLD");
        Long offShelf = createProductAsSeller(TAG + " 已下架商品", "50.00");
        prepareStatus(offShelf, "OFF_SHELF");

        for (Long id : List.of(pendingId, rejected, manual, sold, offShelf)) {
            ResponseEntity<Map> resp = post("/products/" + id + "/favorite", null, tokenA);
            assertEquals(HttpStatus.CONFLICT, resp.getStatusCode(),
                    "非公开状态商品不可收藏（应 409）：" + id + " -> " + resp.getBody());
            assertEquals(0, favoriteRows(userA, id), "被拒的收藏不得留下任何行：" + id);
        }

        // 交易中的商品（2026-11-18 起不再公开）：非参与方不可收藏（409）；
        // 参与方豁免的正向用例在 TradeFlowTest（买家对交易中商品可看详情/收藏）
        Long trading = createProductAsSeller(TAG + " 交易中的自行车", "200.00");
        prepareStatus(trading, "TRADING");
        ResponseEntity<Map> tradingFav = post("/products/" + trading + "/favorite", null, tokenA);
        assertEquals(HttpStatus.CONFLICT, tradingFav.getStatusCode(),
                "交易中商品对非参与方应不可收藏（409）");
        assertEquals(0, favoriteRows(userA, trading), "被拒的收藏不得留下任何行");

        // 自己的商品不能收藏：B 收藏自己在售的商品 → 409
        Long bOwn = createProductAsSeller(TAG + " 卖家自己的台灯", "88.00");
        prepareStatus(bOwn, "ON_SALE");
        ResponseEntity<Map> ownResp = post("/products/" + bOwn + "/favorite", null, tokenB);
        assertEquals(HttpStatus.CONFLICT, ownResp.getStatusCode(), "不能收藏自己发布的商品");
        assertEquals(0, favoriteRows(userB, bOwn), "自己的商品被拒后不得留下收藏行");

        // 不存在的商品 → 410（与详情接口同口径）
        assertEquals(HttpStatus.GONE, post("/products/99999999/favorite", null, tokenA).getStatusCode(),
                "收藏不存在的商品应 410");
        assertEquals(HttpStatus.GONE, delete("/products/99999999/favorite", tokenA).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, post("/products/abc/favorite", null, tokenA).getStatusCode(),
                "路径参数非数字应 400");
    }

    // ------------------------------------------------------------------ ④ 鉴权与归属

    /**
     * 任务书第 3、12、13 条：未登录 401；只能查自己的收藏；商品删除后收藏行被清理。
     *
     * <p>「取消他人收藏」这件事在接口形状上不可达（路径只有 productId，没有 favoriteId），
     * 因此这里换一种更有意义的验证方式：<b>传 userId 参数也拿不到别人的收藏</b>。
     */
    @Test
    @Order(4)
    void ownershipAndLoginAreEnforced() {
        // ---------- 未登录一律 401 ----------
        assertEquals(HttpStatus.UNAUTHORIZED, post("/products/" + publicId + "/favorite", null, null).getStatusCode(),
                "匿名收藏应 401（白名单只放行 GET，写操作必须登录）");
        assertEquals(HttpStatus.UNAUTHORIZED, delete("/products/" + publicId + "/favorite", null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, get("/favorites", null).getStatusCode(), "匿名访问我的收藏应 401");

        // ---------- A 收藏一件，B 查不到 ----------
        assertEquals(HttpStatus.OK, post("/products/" + publicId + "/favorite", null, tokenA).getStatusCode());
        Map<?, ?> bFavorites = asMap(data(get("/favorites?pageSize=50", tokenB)));
        assertEquals(0L, ((Number) bFavorites.get("total")).longValue(), "B 没收藏过任何东西，应为空");

        // 试图用 userId 参数看别人的收藏：接口不接受该参数，B 依然只看到自己的（空）
        Map<String, Object> hack = new LinkedHashMap<>();
        Long aId = jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, userA);
        hack.put("userId", aId);
        hack.put("pageSize", "50");
        Map<?, ?> hacked = asMap(data(getQueried("/favorites", hack, tokenB)));
        assertEquals(0L, ((Number) hacked.get("total")).longValue(),
                "「我的收藏」不得通过任何参数查到他人收藏");

        // 管理员也拿不到别人的收藏：这是"个人数据"而不是"平台数据"。
        // 这里断言"不含 A 刚收藏的那件商品"，而不是断言 total==0 ——
        // admin 是共享的演示账号，并行会话/人工操作可能给它留下收藏数据。
        assertFalse(idsOf(asMap(data(get("/favorites?pageSize=50", tokenAdmin)))).contains(publicId),
                "管理员不应看到普通用户的收藏列表（收藏是个人数据）");

        // ---------- 商品被卖家删除后，收藏行同步清理（逻辑删除不触发 CASCADE）----------
        Long toDelete = createProductAsSeller(TAG + " 将被删除的商品", "66.00");
        prepareStatus(toDelete, "ON_SALE");
        assertEquals(HttpStatus.OK, post("/products/" + toDelete + "/favorite", null, tokenA).getStatusCode());
        assertEquals(1, favoriteRows(userA, toDelete), "删除前应有 1 行收藏");

        // P4 规则：在售商品必须先下架才能删除（这里顺带确认 P6 没有把它放松）
        assertEquals(HttpStatus.CONFLICT, delete("/products/" + toDelete, tokenB).getStatusCode(),
                "在售商品不能直接删除，须先下架");
        prepareStatus(toDelete, "OFF_SHELF");
        assertEquals(HttpStatus.OK, delete("/products/" + toDelete, tokenB).getStatusCode(), "卖家删除自己的商品");
        assertEquals(0, favoriteRows(userA, toDelete),
                "商品被删除后其收藏行必须被清理，否则「我的收藏」会出现空壳条目");

        Map<?, ?> afterDelete = asMap(data(get("/favorites?pageSize=50", tokenA)));
        Set<Long> ids = idsOf(afterDelete);
        assertFalse(ids.contains(toDelete), "已删除的商品不得再出现在我的收藏里");

        assertEquals(HttpStatus.OK, delete("/products/" + publicId + "/favorite", tokenA).getStatusCode());
    }

    // ------------------------------------------------------------------ ⑤ 我的收藏：保留失效条目

    /**
     * 启动指令参数 D：商品后来下架 / 售出时，<b>条目保留并标注状态</b>，不隐藏。
     *
     * <p>同时锁死两件事：
     * <ul>
     *   <li>顺序是"收藏时间倒序"（比较<b>未排序</b>的返回顺序 —— 先 sorted() 再比会把顺序缺陷掩盖掉）；</li>
     *   <li>列表口径不联查相册与卖家信息（避免 N+1），这些字段必须为空。</li>
     * </ul>
     */
    @Test
    @Order(5)
    void myFavoritesKeepsUnavailableEntries() {
        // 清空 A 的历史收藏，让本次断言只针对本方法造的三件商品
        jdbcTemplate.update("DELETE FROM favorite WHERE user_id = "
                + "(SELECT id FROM user WHERE username = ?)", userA);

        toBeOffShelfId = createProductAsSeller(TAG + " 稍后下架的书", "10.00");
        prepareStatus(toBeOffShelfId, "ON_SALE");
        secondPublicId = createProductAsSeller(TAG + " 第二件在售商品", "20.00");
        prepareStatus(secondPublicId, "ON_SALE");
        toBeSoldId = createProductAsSeller(TAG + " 稍后售出的球拍", "30.00");
        prepareStatus(toBeSoldId, "ON_SALE");

        // 依次收藏（顺序 = 收藏时间正序：书 → 第二件 → 球拍）
        assertEquals(HttpStatus.OK, post("/products/" + toBeOffShelfId + "/favorite", null, tokenA).getStatusCode());
        assertEquals(HttpStatus.OK, post("/products/" + secondPublicId + "/favorite", null, tokenA).getStatusCode());
        assertEquals(HttpStatus.OK, post("/products/" + toBeSoldId + "/favorite", null, tokenA).getStatusCode());

        // 收藏之后商品状态变化：球拍被卖掉、书被卖家下架
        prepareStatus(toBeSoldId, "SOLD");
        prepareStatus(toBeOffShelfId, "OFF_SHELF");

        Map<?, ?> page = asMap(data(get("/favorites?pageSize=50", tokenA)));
        assertEquals(3L, ((Number) page.get("total")).longValue(), "三条收藏都应保留，不因商品失效而隐藏");

        // 顺序：后收藏的在前（未排序的返回顺序）
        assertEquals(List.of(toBeSoldId, secondPublicId, toBeOffShelfId), idsInOrder(page),
                "「我的收藏」应按收藏时间倒序");

        Map<Long, Map<?, ?>> byId = new HashMap<>();
        for (Object item : asList(page.get("records"))) {
            Map<?, ?> vo = (Map<?, ?>) item;
            byId.put(((Number) vo.get("id")).longValue(), vo);
        }

        // 在售条目：状态中文文案齐备、无不可用原因、列表口径不联查（images / 卖家信息为空）
        Map<?, ?> onSale = byId.get(secondPublicId);
        assertEquals("在售", onSale.get("statusLabel"));
        assertNull(onSale.get("unavailableReason"), "在售商品不应有 unavailableReason");
        assertNotNull(onSale.get("categoryName"), "列表应带分类名");
        assertTrue(asList(onSale.get("images")).isEmpty(), "列表口径不联查相册，images 应为空数组");
        assertNull(onSale.get("sellerNickname"), "列表口径不联查用户表，sellerNickname 应为空");

        // 已售出条目：保留 + 给出原因
        Map<?, ?> sold = byId.get(toBeSoldId);
        assertEquals("已售出", sold.get("statusLabel"));
        assertNotNull(sold.get("unavailableReason"), "已售出条目必须给出不可交易原因");
        assertFalse("".equals(sold.get("unavailableReason")), "原因不能是空串");

        // 已下架条目：保留 + 给出原因
        Map<?, ?> offShelf = byId.get(toBeOffShelfId);
        assertEquals("已下架", offShelf.get("statusLabel"));
        assertNotNull(offShelf.get("unavailableReason"), "已下架条目必须给出不可交易原因");

        // 这些失效商品依然不得出现在公开市场列表里（P5 的可见性规则没有被 P6 放松）。
        // 注意不能用"公开列表总数=1"来断言：前面的用例也造了 TAGGED 的在售商品，
        // 这里只针对本方法造的三件商品做"在 / 不在"的判断。
        Map<String, Object> publicQuery = new LinkedHashMap<>();
        publicQuery.put("keyword", TAG);
        publicQuery.put("pageSize", "50");
        Set<Long> publicIds = idsOf(asMap(data(getQueried("/products", publicQuery, null))));
        assertTrue(publicIds.contains(secondPublicId), "在售的那件应出现在公开列表");
        assertFalse(publicIds.contains(toBeSoldId), "已售出的商品不得出现在公开列表");
        assertFalse(publicIds.contains(toBeOffShelfId), "已下架的商品不得出现在公开列表");

        // ---------- 分页 ----------
        Map<?, ?> page1 = asMap(data(get("/favorites?pageNum=1&pageSize=2", tokenA)));
        assertEquals(3L, ((Number) page1.get("total")).longValue(), "total 为收藏总数，不受分页影响");
        assertEquals(2L, ((Number) page1.get("pages")).longValue(), "3 条 / 每页 2 条 = 2 页");
        assertEquals(List.of(toBeSoldId, secondPublicId), idsInOrder(page1), "第 1 页应为最近收藏的两条");

        Map<?, ?> page2 = asMap(data(get("/favorites?pageNum=2&pageSize=2", tokenA)));
        assertEquals(List.of(toBeOffShelfId), idsInOrder(page2), "第 2 页应为剩下的那条，两页之间不重不漏");

        // 空收藏：正常空态，不是 404/500
        ResponseEntity<Map> emptyResp = get("/favorites", tokenB);
        assertEquals(HttpStatus.OK, emptyResp.getStatusCode());
        assertEquals(0L, ((Number) asMap(data(emptyResp)).get("total")).longValue());
        assertTrue(asList(asMap(data(emptyResp)).get("records")).isEmpty(), "无收藏时 records 必须是空数组");
    }

    // ------------------------------------------------------------------ ⑥ 收藏不计浏览量

    /**
     * 启动指令执行纪律第 7 条：写操作后的回读必须走 {@code reloadDetail}。
     *
     * <p>判据就是浏览量：收藏 / 取消收藏如果误走对外详情接口，
     * 那么"点一下收藏"会把浏览量 +1（公开商品 + 非本人），这个缺陷只在入库核对时才看得见。
     */
    @Test
    @Order(6)
    void favoriteDoesNotInflateViewCount() {
        Long id = secondPublicId;
        jdbcTemplate.update("UPDATE product SET view_count = 0 WHERE id = ?", id);

        for (int i = 0; i < 3; i++) {
            assertEquals(HttpStatus.OK, post("/products/" + id + "/favorite", null, tokenA).getStatusCode());
            assertEquals(HttpStatus.OK, delete("/products/" + id + "/favorite", tokenA).getStatusCode());
        }
        assertEquals(0, viewCount(id), "收藏 / 取消收藏的回读不得计入浏览量（库中真值）");

        // 对照：真正的"别人看详情"仍应计数，证明上面的 0 不是"计数功能坏了"
        Map<?, ?> detail = asMap(data(get("/products/" + id, tokenA)));
        assertEquals(1, ((Number) detail.get("viewCount")).intValue(), "他人真实浏览详情应 +1");
        assertEquals(1, viewCount(id), "库中真值应为 1");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // 顺序：收藏 → 商品（级联清相册）→ 信誉 → 用户
        jdbcTemplate.update("DELETE FROM favorite WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p6t%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p6t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p6t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p6t%'");
    }

    // ------------------------------------------------------------------ 工具方法

    /**
     * 由卖家 B 发布一件商品，返回商品 id。
     *
     * <p><b>P7 起发布即同步审核</b>：本方法返回时商品已是<b>审核后的终态</b>
     * （内容干净则为 {@code ON_SALE}，命中规则则为 {@code REJECTED / MANUAL_REVIEW}），
     * 不再有"停在待审核"的中间态。需要特定状态时由调用方用 {@link #prepareStatus} 显式造。
     */
    private Long createProductAsSeller(String title, String price) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", childCategoryId);
        body.put("title", title);
        body.put("description", "P6 收藏集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenB);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        return ((Number) asMap(data(resp)).get("id")).longValue();
    }

    /**
     * 直接改库"造"出某个状态：本用例只需"某种非公开状态"作为前置条件，
     * 不验证审核行为本身（审核链路的行为由 P7 的 {@code ProductAuditTest} 验收）。
     */
    private void prepareStatus(Long productId, String status) {
        jdbcTemplate.update("UPDATE product SET status = ? WHERE id = ?", status, productId);
    }

    private void resetFavoriteCount(Long productId) {
        jdbcTemplate.update("UPDATE product SET favorite_count = 0 WHERE id = ?", productId);
    }

    private int favoriteRows(String username, Long productId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM favorite f JOIN user u ON u.id = f.user_id "
                        + "WHERE u.username = ? AND f.product_id = ?", Integer.class, username, productId);
        return n == null ? 0 : n;
    }

    private int favoriteCount(Long productId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT favorite_count FROM product WHERE id = ?", Integer.class, productId);
        return n == null ? 0 : n;
    }

    private int viewCount(Long productId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT view_count FROM product WHERE id = ?", Integer.class, productId);
        return n == null ? 0 : n;
    }

    private Set<Long> idsOf(Map<?, ?> page) {
        return new HashSet<>(idsInOrder(page));
    }

    /** 返回顺序（排序断言用未排序的原始顺序：先 sorted() 再比会掩盖顺序缺陷） */
    private List<Long> idsInOrder(Map<?, ?> page) {
        List<Long> ids = new ArrayList<>();
        for (Object item : asList(page.get("records"))) {
            ids.add(((Number) ((Map<?, ?>) item).get("id")).longValue());
        }
        return ids;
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

    private URI uri(String path, Map<String, Object> query) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(url(path));
        if (query != null) {
            query.forEach((k, v) -> {
                if (v != null) {
                    builder.queryParam(k, v);
                }
            });
        }
        return builder.build().encode().toUri();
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

    private ResponseEntity<Map> getQueried(String path, Map<String, Object> query, String token) {
        return rest.exchange(uri(path, query), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
    }

    private ResponseEntity<Map> post(String path, Object body, String token) {
        HttpEntity<Object> entity = body == null
                ? new HttpEntity<>(headers(token))
                : new HttpEntity<>(body, headers(token));
        return rest.exchange(url(path), HttpMethod.POST, entity, Map.class);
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
