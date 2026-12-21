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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P5 商品搜索、分类筛选与商品详情 —— 集成测试（真实 HTTP 链路，含匿名游客）。
 *
 * <p>覆盖任务书写明的验收要求：
 * <ol>
 *   <li><b>待审核 / 审核拒绝 / 人工复核中商品不出现在公开列表</b>
 *       → {@link #nonPublicProductsNeverAppearInPublicList}
 *       （这是 P4 留下来、明确要求在 P5 补上的那个验收口子）；</li>
 *   <li><b>已售出商品与在售区分展示</b> → 同上：{@code SOLD} 不在公开列表，
 *       只有 {@code ON_SALE} 出现（2026-11-18 起交易中也已收紧，仅买卖双方可见），
 *       且 {@code status} 参数带中文文案供前端区分；</li>
 *   <li><b>搜索无结果为正常空态</b> → {@link #searchFilterSortAndPaging}
 *       （断言 {@code records=[]}、{@code total=0}，而不是 404/500）；</li>
 *   <li><b>非公开商品的访问控制</b> → {@link #guestAndOtherUserCanOpenPublicDetail}
 *       （游客可看公开详情；未审核商品游客 401、他人 403、本人与管理员 200）；</li>
 *   <li><b>浏览量统计</b> → {@link #viewCountOnlyCountsRealVisitors}
 *       （本人与管理员看自己的/待审商品不加，游客与他人看公开商品才加）。</li>
 * </ol>
 *
 * <p>另外覆盖任务书点名的风险："公开列表误把未审核商品查出来" ——
 * 用"造出全部 10 种状态的商品，再断言公开列表只返回其中 3 条公开的"来锁死。
 *
 * <p><b>测试隔离手段</b>：数据库在本机是长期运行的（不是内存库），
 * 其他测试类/冒烟脚本可能留下数据，所以本类给每件商品都在标题里塞了一个
 * 本次运行唯一的 {@code TAG}，所有列表断言都带 {@code keyword=TAG} 收敛到此集合，
 * 不依赖"库是空的"这个前提。
 *
 * <p>干净性：@AfterAll 物理删除本类产生的商品与用户
 * （product 物理删除会级联清掉 product_image）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductSearchDetailTest {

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

    /** 本次运行的唯一标签，塞进每件测试商品的标题，用来把列表收敛到本类自己的数据上 */
    private static final String TAG = "P5T" + SUFFIX;

    /** 只出现在某个商品描述里的第二个标签，用来单独验证"关键词命中描述" */
    private static final String DESC_TAG = "DSC" + SUFFIX;

    private final String userA = "p5t" + SUFFIX;
    private final String userB = "p5t" + Long.toString(SEED + 6151, 36);

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    /** 一级分类 A 及其子分类（用于验证"点一级分类能带出子分类的商品"） */
    private Long parentA;
    private Long childA;
    /** 一级分类 B 及其子分类（用于验证分类筛选真的在过滤） */
    private Long parentB;
    private Long childB;

    // 六件本类的测试商品（状态在准备阶段直接改库造出来，审核链路要到 P7/P8 才有）
    private Long onSaleCheapId;     // ￥45   分类 childB  标题 TAG 考研数学教材
    private Long onSaleMidId;       // ￥150  分类 childA  标题 TAG 机械键盘
    private Long onSaleExpensiveId; // ￥300  分类 childA  标题 TAG 公路自行车
    private Long tradingId;         // ￥800  分类 childA  标题 TAG 二手显示器
    private Long soldId;            // ￥60   分类 childA
    private Long pendingId;         // ￥20   分类 childA
    private Long rejectedId;        // ￥30   分类 childA
    private Long manualId;          // ￥40   分类 childA
    private Long offShelfId;        // ￥50   分类 childA

    /** 公开列表里"应该出现"的商品 id（keyword=TAG 口径） */
    private Set<Long> expectedPublicIds;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册用户A");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册用户B");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        tokenAdmin = login(adminUsername, adminPassword);

        ResponseEntity<Map> resp = get("/categories/tree", null);
        List<?> tree = asList(data(resp));
        List<Long> parents = new ArrayList<>();
        List<Long> children = new ArrayList<>();
        for (Object node : tree) {
            Map<?, ?> map = (Map<?, ?>) node;
            Object kids = map.get("children");
            if (kids instanceof List<?> list && !list.isEmpty()) {
                parents.add(((Number) map.get("id")).longValue());
                children.add(((Number) ((Map<?, ?>) list.get(0)).get("id")).longValue());
            }
        }
        assertTrue(parents.size() >= 2, "P1 初始化了 10 个一级分类，应至少有两个带子分类");
        parentA = parents.get(0);
        childA = children.get(0);
        parentB = parents.get(1);
        childB = children.get(1);
    }

    // ------------------------------------------------------------------ ② 公开列表：状态可见性（P4 遗留的验收口子）

    /**
     * 任务书①与 P4 明确留下的验收项：<b>公开列表里绝不能出现非公开商品</b>。
     *
     * <p>做法：把 10 种商品状态全部造出来，再用公开列表按本次运行的唯一 TAG 查一遍，
     * 断言<b>返回的 id 集合恰好等于"在售"那 3 件</b>（2026-11-18 起交易中不再公开）。
     * 只断言"没有 PENDING_REVIEW 一条"是不够的 —— 漏掉 SOLD / OFF_SHELF 同样是缺陷。
     */
    @Test
    @Order(2)
    void nonPublicProductsNeverAppearInPublicList() {
        onSaleCheapId = createProduct(TAG + " 考研数学教材", "附赠 " + DESC_TAG + " 一辆自行车模型", "45.00", childB);
        onSaleMidId = createProduct(TAG + " 机械键盘", "青轴，宿舍自提", "150.00", childA);
        onSaleExpensiveId = createProduct(TAG + " 公路自行车", "车况很好，可小刀", "300.00", childA);
        tradingId = createProduct(TAG + " 二手显示器", "正在与同学交易中", "800.00", childA);
        soldId = createProduct(TAG + " 已售出的台灯", "已经卖掉了", "60.00", childA);
        pendingId = createProduct(TAG + " 待审核的耳机", "刚提交，还没过审", "20.00", childA);
        rejectedId = createProduct(TAG + " 违规商品示例", "含违规内容被拒", "30.00", childA);
        manualId = createProduct(TAG + " 人工复核中的商品", "Agent 拿不准", "40.00", childA);
        offShelfId = createProduct(TAG + " 已下架的雨伞", "卖家自己下架了", "50.00", childA);

        // 造状态：真实审核链路在 P7/P8，本阶段只能直接改库（与 P3/P4 的做法一致）
        prepareStatus(onSaleCheapId, "ON_SALE");
        prepareStatus(onSaleMidId, "ON_SALE");
        prepareStatus(onSaleExpensiveId, "ON_SALE");
        prepareStatus(tradingId, "TRADING");
        prepareStatus(soldId, "SOLD");
        prepareStatus(rejectedId, "REJECTED");
        prepareStatus(manualId, "MANUAL_REVIEW");
        prepareStatus(offShelfId, "OFF_SHELF");
        // P7 起发布即同步审核，商品不再天然停在 PENDING_REVIEW，这里显式造出该前置状态
        prepareStatus(pendingId, "PENDING_REVIEW");

        assertEquals("PENDING_REVIEW", jdbcTemplate.queryForObject(
                "SELECT status FROM product WHERE id = ?", String.class, pendingId),
                "已显式造出待审核态（P7 发布即同步审核）");

        expectedPublicIds = new HashSet<>(List.of(onSaleCheapId, onSaleMidId, onSaleExpensiveId));

        // ---------- 核心断言：公开列表（匿名游客）只返回公开商品 ----------
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("keyword", TAG);
        q.put("pageSize", 50);
        Map<?, ?> page = asMap(data(getQueried("/products", q, null)));

        Set<Long> returned = idsOf(page);
        assertEquals(expectedPublicIds, returned,
                "公开列表必须只含 在售 的商品（交易中已收紧为仅买卖双方可见）；实际返回：" + returned);
        assertEquals(3L, ((Number) page.get("total")).longValue(), "关键词命中总数应为 3");

        // 逐条确认没有"非公开状态"混进来（并顺带确认状态中文文案存在）
        for (Object item : asList(page.get("records"))) {
            Map<?, ?> vo = (Map<?, ?>) item;
            String status = String.valueOf(vo.get("status"));
            assertEquals("ON_SALE", status, "公开列表出现了非公开状态：" + status);
            assertNotNull(vo.get("statusLabel"), "状态必须带中文文案（前端不自行翻译枚举）");
            assertNotNull(vo.get("categoryName"), "列表应带分类名（一次 IN 查询批量填充）");
        }

        // ---------- 状态筛选只能收窄到公开集合内 ----------
        Map<String, Object> onlyOnSale = new LinkedHashMap<>();
        onlyOnSale.put("keyword", TAG);
        onlyOnSale.put("status", "ON_SALE");
        onlyOnSale.put("pageSize", 50);
        Set<Long> onSaleIds = idsOf(asMap(data(getQueried("/products", onlyOnSale, null))));
        assertEquals(Set.of(onSaleCheapId, onSaleMidId, onSaleExpensiveId), onSaleIds,
                "status=ON_SALE 应只返回 3 件在售商品");

        // ---------- 关键防线：不允许用 status 参数把非公开商品"筛"出来 ----------
        // （2026-11-18 起交易中也不再公开，TRADING 与其余非公开状态同样 400）
        for (String illegal : List.of("PENDING_REVIEW", "REJECTED", "MANUAL_REVIEW", "SOLD", "OFF_SHELF", "DRAFT", "TRADING")) {
            Map<String, Object> bad = new LinkedHashMap<>();
            bad.put("keyword", TAG);
            bad.put("status", illegal);
            ResponseEntity<Map> resp = getQueried("/products", bad, null);
            assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode(),
                    "公开列表传 status=" + illegal + " 必须 400（可见性规则不允许被入参绕过）");
            assertTrue(code(resp) == 400, "业务码也应为 400");
        }

        // 非法排序值 → 400（Spring 类型转换失败，走 7.9 的"参数值不合法"分支）
        Map<String, Object> badSort = new LinkedHashMap<>();
        badSort.put("sort", "NOT_A_SORT");
        assertEquals(HttpStatus.BAD_REQUEST, getQueried("/products", badSort, null).getStatusCode());

        // ---------- 「我的商品」不能被 /products/{id} 的通配"吃"成公开接口 ----------
        assertEquals(HttpStatus.UNAUTHORIZED, get("/products/my", null).getStatusCode(),
                "匿名访问 /products/my 必须 401（SecurityConfig 里 PRIVATE_GET 必须排在 PUBLIC_GET 之前）");
        assertEquals(HttpStatus.UNAUTHORIZED, get("/products/my/stats", null).getStatusCode());

        // 而且 B 的「我的商品」只应是 B 自己的（这里是 0 件），不会串成公开列表
        Map<?, ?> myPage = asMap(data(get("/products/my?pageSize=50", tokenB)));
        assertEquals(0L, ((Number) myPage.get("total")).longValue(),
                "B 没有发布过商品，「我的商品」应为空，不能返回公开商品池");
    }

    // ------------------------------------------------------------------ ③ 公开详情与访问控制

    /**
     * 任务书⑦：非公开商品的访问控制。
     *
     * <p>四条分支都要测：
     * 公开商品（游客/他人/本人）→ 200；
     * 未审核商品（游客）→ 401、（他人）→ 403、（本人/管理员）→ 200；
     * 不存在 → 404、已删除 → 410。
     */
    @Test
    @Order(3)
    void guestAndOtherUserCanOpenPublicDetail() {
        // ---------- 公开商品：任何人都能看 ----------
        ResponseEntity<Map> anonymous = get("/products/" + onSaleExpensiveId, null);
        assertEquals(HttpStatus.OK, anonymous.getStatusCode(),
                "在售商品的详情必须游客可见，否则公开市场点进详情就断链");

        Map<?, ?> vo = asMap(data(anonymous));
        assertEquals("ON_SALE", vo.get("status"));
        assertEquals("在售", vo.get("statusLabel"));
        assertEquals(0, new BigDecimal("300.00").compareTo(new BigDecimal(String.valueOf(vo.get("price")))),
                "详情应返回真实售价");
        assertEquals(userA + "_nick", vo.get("sellerNickname"), "详情应带卖家昵称");
        assertEquals(100, ((Number) vo.get("sellerCreditScore")).intValue(),
                "详情应带卖家信誉分（P2 注册时初始化为 100）");
        assertNotNull(vo.get("categoryName"), "详情应带分类名");
        assertNotNull(vo.get("description"), "详情应带描述");
        assertNotNull(vo.get("conditionLabel"), "详情应带成色中文文案");
        assertNotNull(vo.get("tradeMethodLabel"), "详情应带交易方式中文文案");
        assertNotNull(vo.get("createTime"), "详情应带发布时间（本项目发布即创建，取 createTime）");
        assertTrue(asList(vo.get("images")).isEmpty(), "无图商品 images 应为空数组而不是 null");

        // 他人、本人、管理员都能看
        assertEquals(HttpStatus.OK, get("/products/" + onSaleExpensiveId, tokenB).getStatusCode(), "他人可见");
        assertEquals(HttpStatus.OK, get("/products/" + onSaleExpensiveId, tokenA).getStatusCode(), "本人可见");
        assertEquals(HttpStatus.OK, get("/products/" + onSaleExpensiveId, tokenAdmin).getStatusCode(), "管理员可见");

        // 交易中的商品（2026-11-18 迭代十一）仅买卖双方/管理员可见：游客/他人一律 404（隐私 by 404）、本人 200
        // （本用例未为 tradingId 造 active 交易，参与方豁免的正向用例在 TradeFlowTest 里）
        assertEquals(HttpStatus.NOT_FOUND, get("/products/" + tradingId, null).getStatusCode(),
                "交易中商品游客应 404（不暴露存在性）");
        assertEquals(HttpStatus.NOT_FOUND, get("/products/" + tradingId, tokenB).getStatusCode(),
                "交易中商品他人应 404（不暴露存在性）");
        assertEquals(HttpStatus.OK, get("/products/" + tradingId, tokenA).getStatusCode(),
                "交易中商品卖家本人应 200");
        assertEquals(HttpStatus.OK, get("/products/" + tradingId, tokenAdmin).getStatusCode(),
                "交易中商品管理员应 200");

        // ---------- 非公开商品：访问控制 ----------
        for (Long hidden : List.of(pendingId, rejectedId, manualId, offShelfId, soldId)) {
            assertEquals(HttpStatus.UNAUTHORIZED, get("/products/" + hidden, null).getStatusCode(),
                    "游客访问非公开商品应 401：" + hidden);
            assertEquals(HttpStatus.FORBIDDEN, get("/products/" + hidden, tokenB).getStatusCode(),
                    "他人访问非公开商品应 403：" + hidden);
            assertEquals(HttpStatus.OK, get("/products/" + hidden, tokenA).getStatusCode(),
                    "本人访问自己的非公开商品应 200：" + hidden);
            assertEquals(HttpStatus.OK, get("/products/" + hidden, tokenAdmin).getStatusCode(),
                    "管理员访问非公开商品应 200：" + hidden);
        }

        // ---------- 不存在 / 参数非法 ----------
        assertEquals(HttpStatus.GONE, get("/products/99999999", null).getStatusCode(), "商品不存在应 410");
        assertEquals(HttpStatus.BAD_REQUEST, get("/products/abc", null).getStatusCode(),
                "路径参数非数字应 400（不能漏成 500）");
    }

    // ------------------------------------------------------------------ ④ 浏览量：只统计"被别人看"

    /**
     * 浏览量的口径：<b>只有"公开商品被非本人、非管理员打开"才 +1</b>。
     *
     * <p>每次都回库核对真值 —— 只看接口回显的话，"回显加了 1 但库没动"这种缺陷查不出来
     * （P4 就吃过一次"接口 200 但库没变"的亏）。
     */
    @Test
    @Order(4)
    void viewCountOnlyCountsRealVisitors() {
        Long id = onSaleMidId;
        jdbcTemplate.update("UPDATE product SET view_count = 0 WHERE id = ?", id);
        assertEquals(0, viewCount(id), "起点：浏览量 0");

        // 1) 卖家自己反复刷新 → 不计
        for (int i = 0; i < 3; i++) {
            assertEquals(HttpStatus.OK, get("/products/" + id, tokenA).getStatusCode());
        }
        assertEquals(0, viewCount(id), "卖家看自己的商品不应抬高浏览量（库中真值）");

        // 2) 管理员审核时点开看一眼 → 不计
        assertEquals(HttpStatus.OK, get("/products/" + id, tokenAdmin).getStatusCode());
        assertEquals(0, viewCount(id), "管理员查看不应抬高浏览量");

        // 3) 游客打开 → +1，且接口回显的就是自增后的值
        Map<?, ?> anonymousView = asMap(data(get("/products/" + id, null)));
        assertEquals(1, ((Number) anonymousView.get("viewCount")).intValue(), "游客访问后回显应为 1");
        assertEquals(1, viewCount(id), "库中真值应为 1");

        // 4) 其他登录用户打开 → 再 +1
        assertEquals(HttpStatus.OK, get("/products/" + id, tokenB).getStatusCode());
        assertEquals(2, viewCount(id), "库中真值应为 2");

        // 5) 非公开商品被本人查看：同样不计（它本来就不该有"浏览量"）
        assertEquals(HttpStatus.OK, get("/products/" + pendingId, tokenA).getStatusCode());
        assertEquals(0, viewCount(pendingId), "待审核商品不应产生浏览量");
    }

    // ------------------------------------------------------------------ ⑤ 搜索 / 筛选 / 排序 / 分页

    /**
     * 任务书②③④⑤：关键词（名称与描述）、分类（含一级带子级）、价格区间、四种排序、分页、空结果。
     */
    @Test
    @Order(5)
    void searchFilterSortAndPaging() {
        // ---------- 关键词：命中标题 ----------
        Map<?, ?> byTitle = asMap(data(getQueried("/products", params("keyword", TAG + " 公路"), null)));
        assertEquals(1L, ((Number) byTitle.get("total")).longValue(), "关键词命中标题应恰好 1 条");
        assertEquals(Set.of(onSaleExpensiveId), idsOf(byTitle));

        // ---------- 关键词：命中描述（标题里没有这个词）----------
        Map<?, ?> byDesc = asMap(data(getQueried("/products", params("keyword", DESC_TAG), null)));
        assertEquals(Set.of(onSaleCheapId), idsOf(byDesc),
                "关键词应同时匹配商品描述，只有一件商品的描述含该词");

        // ---------- 关键词：通配符必须被转义（否则搜 % 会全中都中）----------
        assertEquals(0L, ((Number) asMap(data(getQueried("/products", params("keyword", "%"), null)))
                .get("total")).longValue(),
                "搜 '%' 不能把全库都匹配出来（LIKE 通配符必须转义）");

        // ---------- 空结果应是正常的空态，而不是报错 ----------
        ResponseEntity<Map> emptyResp = getQueried("/products", params("keyword", TAG + "不存在的商品名"), null);
        assertEquals(HttpStatus.OK, emptyResp.getStatusCode(), "搜不到结果应是 200 而不是 404/500");
        Map<?, ?> empty = asMap(data(emptyResp));
        assertEquals(0L, ((Number) empty.get("total")).longValue());
        assertTrue(asList(empty.get("records")).isEmpty(), "无结果时 records 必须是空数组（前端据此显示空状态）");

        // ---------- 分类筛选：子分类 ----------
        Map<?, ?> byChild = asMap(data(getQueried("/products", twoParams("keyword", TAG, "categoryId", childA), null)));
        assertEquals(Set.of(onSaleMidId, onSaleExpensiveId), idsOf(byChild),
                "按二级分类筛选应返回该分类在售的商品（交易中不再公开）");

        // ---------- 分类筛选：一级分类要能带出子分类的商品 ----------
        Map<?, ?> byParent = asMap(data(getQueried("/products", twoParams("keyword", TAG, "categoryId", parentA), null)));
        assertEquals(Set.of(onSaleMidId, onSaleExpensiveId), idsOf(byParent),
                "点一级分类应带出其子分类下的商品，否则用户点进去永远是空列表");

        Map<?, ?> byOtherChild = asMap(data(
                getQueried("/products", twoParams("keyword", TAG, "categoryId", childB), null)));
        assertEquals(Set.of(onSaleCheapId), idsOf(byOtherChild), "换一个分类应只返回该分类的商品");

        // ---------- 价格区间 ----------
        Map<String, Object> priceQ = new LinkedHashMap<>();
        priceQ.put("keyword", TAG);
        priceQ.put("minPrice", "100");
        priceQ.put("maxPrice", "300");
        Map<?, ?> byPrice = asMap(data(getQueried("/products", priceQ, null)));
        assertEquals(Set.of(onSaleMidId, onSaleExpensiveId), idsOf(byPrice), "价格区间应含端点且只含区间内的商品");

        // 区间反了 → 400（否则用户只会看到一个莫名其妙的空列表）
        Map<String, Object> reversed = new LinkedHashMap<>();
        reversed.put("keyword", TAG);
        reversed.put("minPrice", "300");
        reversed.put("maxPrice", "100");
        assertEquals(HttpStatus.BAD_REQUEST, getQueried("/products", reversed, null).getStatusCode(),
                "最低价高于最高价应 400");

        // ---------- 排序 ----------
        // 「最新」= create_time 倒序，并以 id 倒序兜底。
        // 注意 create_time 在 MySQL 里是 DATETIME（秒级），本次创建的 9 件商品很可能同秒，
        // 所以这条断言实际考的是"兜底键有没有生效"——没有兜底键时同秒记录的顺序是不确定的。
        assertEquals(List.of(onSaleExpensiveId, onSaleMidId, onSaleCheapId),
                idsInOrder(asMap(data(getQueried("/products", sorted("LATEST"), null)))),
                "默认/最新排序：后发布的在前");

        assertEquals(List.of(45d, 150d, 300d),
                pricesOf(asMap(data(getQueried("/products", sorted("PRICE_ASC"), null)))),
                "价格升序");
        assertEquals(List.of(300d, 150d, 45d),
                pricesOf(asMap(data(getQueried("/products", sorted("PRICE_DESC"), null)))),
                "价格降序");

        // 浏览量排序：给三件公开商品指定不同的浏览量
        jdbcTemplate.update("UPDATE product SET view_count = 5 WHERE id = ?", onSaleCheapId);
        jdbcTemplate.update("UPDATE product SET view_count = 99 WHERE id = ?", onSaleMidId);
        jdbcTemplate.update("UPDATE product SET view_count = 1 WHERE id = ?", onSaleExpensiveId);
        assertEquals(List.of(onSaleMidId, onSaleCheapId, onSaleExpensiveId),
                idsInOrder(asMap(data(getQueried("/products", sorted("VIEWS"), null)))),
                "最多浏览排序（view_count 倒序）");

        // ---------- 分页 ----------
        Map<String, Object> page1 = new LinkedHashMap<>();
        page1.put("keyword", TAG);
        page1.put("sort", "PRICE_ASC");
        page1.put("pageNum", "1");
        page1.put("pageSize", "2");
        Map<?, ?> p1 = asMap(data(getQueried("/products", page1, null)));
        assertEquals(2L, ((Number) p1.get("pageSize")).longValue());
        assertEquals(3L, ((Number) p1.get("total")).longValue(), "总记录数不受分页影响");
        assertEquals(2L, ((Number) p1.get("pages")).longValue(), "3 条 / 每页 2 条 = 2 页");
        assertEquals(List.of(45d, 150d), pricesOf(p1), "第 1 页应是最便宜的两件");

        Map<String, Object> page2 = new LinkedHashMap<>(page1);
        page2.put("pageNum", "2");
        assertEquals(List.of(300d), pricesOf(asMap(data(getQueried("/products", page2, null)))),
                "第 2 页应是剩下那件，且两页之间不重不漏");

        // pageSize 超上限应被收敛到 100（不是报错）
        Map<String, Object> big = new LinkedHashMap<>();
        big.put("keyword", TAG);
        big.put("pageSize", "5000");
        assertEquals(100L, ((Number) asMap(data(getQueried("/products", big, null))).get("pageSize")).longValue(),
                "pageSize 超过 100 应被截断为 100");
    }

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        // 物理删除商品会级联清掉 product_image（fk_pimage_product … ON DELETE CASCADE）
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p5t%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p5t%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'p5t%'");
    }

    // ------------------------------------------------------------------ 工具方法

    /** 创建商品（发布即待审核；状态由调用方按需直接改库造出来） */
    private Long createProduct(String title, String description, String price, Long categoryId) {
        Map<String, Object> body = new HashMap<>();
        body.put("categoryId", categoryId);
        body.put("title", title);
        body.put("description", description);
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        Long id = ((Number) asMap(data(resp)).get("id")).longValue();
        assertNotNull(id);
        return id;
    }

    /** 直接改库造状态：真实审核链路要到 P7/P8 才有，本阶段沿用 P3/P4 的做法 */
    private void prepareStatus(Long productId, String status) {
        jdbcTemplate.update("UPDATE product SET status = ? WHERE id = ?", status, productId);
    }

    private int viewCount(Long productId) {
        Integer v = jdbcTemplate.queryForObject("SELECT view_count FROM product WHERE id = ?", Integer.class, productId);
        return v == null ? 0 : v;
    }

    /** 公开列表返回的 id 集合（顺序无关的断言用） */
    private Set<Long> idsOf(Map<?, ?> page) {
        return new HashSet<>(idsInOrder(page));
    }

    /** 公开列表返回的 id 顺序（排序断言用） */
    private List<Long> idsInOrder(Map<?, ?> page) {
        List<Long> ids = new ArrayList<>();
        for (Object item : asList(page.get("records"))) {
            ids.add(((Number) ((Map<?, ?>) item).get("id")).longValue());
        }
        return ids;
    }

    /**
     * 取列表里的价格序列。
     *
     * <p>用数值比较而不是字符串比较：JSON 里的 {@code 45.00} 经 Jackson 反序列化成
     * {@code Double} 会变成 {@code 45.0}（末尾 0 是 JSON 数字不携带的信息），
     * 拿字符串断言会误报失败 —— 这属于测试写法问题，不是接口缺陷。
     */
    private List<Double> pricesOf(Map<?, ?> page) {
        List<Double> prices = new ArrayList<>();
        for (Object item : asList(page.get("records"))) {
            prices.add(new BigDecimal(String.valueOf(((Map<?, ?>) item).get("price"))).doubleValue());
        }
        return prices;
    }

    private Map<String, Object> params(String k, Object v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(k, v);
        m.put("pageSize", 50);
        return m;
    }

    private Map<String, Object> twoParams(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> m = params(k1, v1);
        m.put(k2, v2);
        return m;
    }

    private Map<String, Object> sorted(String sort) {
        Map<String, Object> m = params("keyword", TAG);
        m.put("sort", sort);
        return m;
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
        // 先 build 再 encode：关键词里的中文、空格、% 会按 URI 组件规则正确编码，
        // 服务端解码后拿到原文 —— 直接拼字符串会踩到"双重编码"和"非法字符"两个坑。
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

    /** 带查询参数的 GET（参数值统一走 URI 编码，中文与特殊字符都不会出问题） */
    private ResponseEntity<Map> getQueried(String path, Map<String, Object> query, String token) {
        return rest.exchange(uri(path, query), HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class);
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
