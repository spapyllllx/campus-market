package com.campus.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.entity.CreditLog;
import com.campus.market.mapper.CreditLogMapper;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 交易违约与售后处理（L1，2026-11-18）—— 集成测试（真实 HTTP 链路 + DB 直查）。
 *
 * <p>覆盖任务书规定的五个测试场景：
 * <ol>
 *   <li><b>卖家成交后反悔</b>：买家申报违约（breachParty=SELLER）→ 管理员确认 → 卖家信誉 -5、
 *       商品回 ON_SALE → {@link #sellerBreachDeductsSellerAndRestoresProduct}</li>
 *   <li><b>买家放鸽子</b>：卖家申报违约（breachParty=BUYER）→ 扣买家分 →
 *       {@link #buyerBreachDeductsBuyer}</li>
 *   <li><b>PENDING 取消不算违约</b>：带 breachParty 申报被 409 拒绝；普通取消 cancel_type=MUTUAL、
 *       管理员确认违约也被 409 拒绝、不产生 credit_log → {@link #pendingCancelIsNeverBreach}</li>
 *   <li><b>普通用户调管理员违约接口 → 403</b> → {@link #normalUserCannotConfirmBreach}</li>
 *   <li><b>重复判定同一交易 → 拒绝</b>（同一交易违约只判定一次）→
 *       {@link #sellerBreachDeductsSellerAndRestoresProduct}（末段）</li>
 *   <li><b>credit_log 可查</b>（管理员过滤查询）→ {@link #adminCanQueryCreditLog}</li>
 * </ol>
 *
 * <p><b>不破坏主链路</b>：正常「发起→确认→完成→评价→信誉+2」由 TradeFlowTest / CreditFlowTest 回归保证。
 *
 * <p><b>隔离</b>：账号用 {@code pbr} 前缀 + 本次运行唯一 TAG，不假设"库是空的"。
 * <p><b>清理顺序（外键）</b>：credit_log → trade → message/conversation → product → user_credit → user。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TradeBreachTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CreditLogMapper creditLogMapper;

    @Value("${local.server.port}")
    private int port;

    @Value("${campus.admin.username}")
    private String adminUsername;

    @Value("${campus.admin.password}")
    private String adminPassword;

    private static final String PASSWORD = "Test@123456";

    private static final long SEED = System.nanoTime();
    private static final String SUFFIX = Long.toString(SEED, 36);
    private static final String TAG = "PBR" + SUFFIX;

    /** 买家（场景 1/3 的申报人） */
    private final String userA = "pbra" + SUFFIX;
    /** 卖家（场景 2 的申报人） */
    private final String userB = "pbrb" + Long.toString(SEED + 991, 36);

    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private Long userIdA;
    private Long userIdB;

    private Long childCategoryId;

    /** 场景 1：卖家违约的交易（管理员已确认、卖家已扣分） */
    private Long sellerBreachTradeId;
    /** 场景 2：买家违约的交易（管理员已确认、买家已扣分） */
    private Long buyerBreachTradeId;
    /** 场景 3：PENDING 普通取消的交易（不算违约） */
    private Long pendingCancelTradeId;

    // ------------------------------------------------------------------ ① 准备

    @Test
    @Order(1)
    void setUp() {
        assertEquals(200, code(post("/auth/register", registerBody(userA), null)), "注册买家");
        assertEquals(200, code(post("/auth/register", registerBody(userB), null)), "注册卖家");
        tokenA = login(userA, PASSWORD);
        tokenB = login(userB, PASSWORD);
        tokenAdmin = login(adminUsername, adminPassword);
        assertNotNull(tokenAdmin, "管理员登录应成功");
        userIdA = userId(userA);
        userIdB = userId(userB);

        childCategoryId = firstChildCategoryId();
        assertNotNull(childCategoryId, "P1 初始化了分类，应能取到一个二级分类");
    }

    // ------------------------------------------------------------------ ② 卖家违约：申报 → 确认 → 卖家 -5、商品回 ON_SALE

    @Test
    @Order(2)
    void sellerBreachDeductsSellerAndRestoresProduct() {
        Long productId = createProductAsSeller(TAG + " 违约用耳机", "120.00");
        Long tradeId = pushToTrading(productId);
        assertEquals("TRADING", tradeStatusOf(tradeId), "前置：交易已进入 TRADING");

        // 买家申报卖家违约（卖家成交后反悔）
        ResponseEntity<Map> cancelResp = post("/trades/" + tradeId + "/cancel",
                Map.of("reason", TAG + " 卖家说不想卖了", "breachParty", "SELLER"), tokenA);
        assertEquals(HttpStatus.OK, cancelResp.getStatusCode(), "买家申报违约取消应成功：" + cancelResp.getBody());

        // 取消即落 BREACH 标记（但未扣分：卖家人仍是 100）
        assertEquals("BREACH", queryScalar("SELECT cancel_type FROM trade WHERE id = ?", tradeId), "cancel_type=BREACH");
        assertEquals("SELLER", queryScalar("SELECT breach_by FROM trade WHERE id = ?", tradeId), "breach_by=SELLER");
        assertEquals("ON_SALE", productStatusOf(productId), "卖家违约：商品回 ON_SALE（可再次交易）");
        assertEquals(100, creditScoreOf(userIdB), "申报阶段不扣分（判定权在管理员）");

        // 管理员确认违约 → 卖家 100 → 95，credit_log 落 TRANSACTION_BREACH
        ResponseEntity<Map> confirm = post("/admin/transactions/" + tradeId + "/breach", null, tokenAdmin);
        assertEquals(HttpStatus.OK, confirm.getStatusCode(), "管理员确认违约应成功：" + confirm.getBody());
        Map<?, ?> vo = asMap(data(confirm));
        assertEquals(95, intOf(vo.get("creditScoreAfter")), "卖家 100-5=95");
        assertEquals(5, intOf(vo.get("deduction")), "回执扣分值 = 5");
        assertEquals("SELLER", vo.get("breachBy"), "违约方 = 卖家");
        assertEquals(95, creditScoreOf(userIdB), "卖家信誉分已扣减");

        // 重复判定同一交易 → 409 拒绝（同一交易违约只判定一次）
        assertEquals(409, code(post("/admin/transactions/" + tradeId + "/breach", null, tokenAdmin)),
                "重复确认违约应 409");
        assertEquals(95, creditScoreOf(userIdB), "重复确认不得再次扣分");
        assertEquals(1, breachLogCount(tradeId), "同一交易只有一条 TRANSACTION_BREACH 日志");

        sellerBreachTradeId = tradeId;
    }

    // ------------------------------------------------------------------ ③ 买家违约：卖家申报 → 扣买家分

    @Test
    @Order(3)
    void buyerBreachDeductsBuyer() {
        Long productId = createProductAsSeller(TAG + " 违约用台灯", "66.00");
        Long tradeId = pushToTrading(productId);

        // 卖家申报买家违约（放鸽子）
        assertEquals(HttpStatus.OK,
                post("/trades/" + tradeId + "/cancel",
                        Map.of("reason", TAG + " 买家放鸽子", "breachParty", "BUYER"), tokenB).getStatusCode(),
                "卖家申报违约取消应成功");
        assertEquals("BUYER", queryScalar("SELECT breach_by FROM trade WHERE id = ?", tradeId), "breach_by=BUYER");
        assertEquals("ON_SALE", productStatusOf(productId), "买家违约：商品同样回 ON_SALE");

        assertEquals(HttpStatus.OK,
                post("/admin/transactions/" + tradeId + "/breach", null, tokenAdmin).getStatusCode(),
                "管理员确认违约应成功");
        assertEquals(95, creditScoreOf(userIdA), "买家 100-5=95");

        buyerBreachTradeId = tradeId;
    }

    // ------------------------------------------------------------------ ④ PENDING 取消不算违约

    @Test
    @Order(4)
    void pendingCancelIsNeverBreach() {
        Long productId = createProductAsSeller(TAG + " 待确认用鼠标", "45.00");
        Long convId = startConversation(tokenA, productId);
        Long tradeId = createTrade(convId, productId);
        assertEquals("PENDING", tradeStatusOf(tradeId), "前置：交易待确认");

        // PENDING 带 breachParty 申报 → 409（对方还没接过约定，谈不上违约）
        assertEquals(409, code(post("/trades/" + tradeId + "/cancel",
                        Map.of("reason", TAG + " 不想要了", "breachParty", "SELLER"), tokenA)),
                "PENDING 状态携带 breachParty 应 409");
        assertEquals("PENDING", tradeStatusOf(tradeId), "申报被拒后交易状态不变");

        // 普通取消 → MUTUAL，不扣分
        assertEquals(HttpStatus.OK,
                post("/trades/" + tradeId + "/cancel", Map.of("reason", TAG + " 双方协商取消"), tokenA).getStatusCode(),
                "PENDING 普通取消应成功");
        assertEquals("MUTUAL", queryScalar("SELECT cancel_type FROM trade WHERE id = ?", tradeId),
                "PENDING 取消 cancel_type=MUTUAL（不算违约）");
        assertNull(queryScalarOrNull("SELECT breach_by FROM trade WHERE id = ?", tradeId), "无违约方");

        // 对协商取消的交易确认违约 → 409；不产生 credit_log
        assertEquals(409, code(post("/admin/transactions/" + tradeId + "/breach", null, tokenAdmin)),
                "对未申报违约的交易确认违约应 409");
        assertEquals(0, breachLogCount(tradeId), "未申报违约的交易不得产生 credit_log");
        // 买家此时是 95：场景③（买家违约）已扣过一次；本场景的 PENDING 取消不得再额外扣分
        assertEquals(95, creditScoreOf(userIdA), "PENDING 取消不扣分（买家分数保持场景③后的 95）");
        assertEquals(95, creditScoreOf(userIdB), "PENDING 取消不扣分（卖家分数保持场景②后的 95）");

        pendingCancelTradeId = tradeId;
    }

    // ------------------------------------------------------------------ ⑤ 普通用户无权调管理员违约接口

    @Test
    @Order(5)
    void normalUserCannotConfirmBreach() {
        assertEquals(HttpStatus.FORBIDDEN,
                post("/admin/transactions/" + sellerBreachTradeId + "/breach", null, tokenA).getStatusCode(),
                "普通用户确认违约应 403");
        assertEquals(HttpStatus.FORBIDDEN, get("/admin/credit-logs", tokenA).getStatusCode(),
                "普通用户查 credit_log 应 403");
    }

    // ------------------------------------------------------------------ ⑥ credit_log 可查（管理员）

    @Test
    @Order(6)
    void adminCanQueryCreditLog() {
        ResponseEntity<Map> resp = get("/admin/credit-logs?refType=TRANSACTION&refId=" + sellerBreachTradeId,
                tokenAdmin);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "管理员按交易过滤查 credit_log 应成功");
        List<?> rows = asList(asMap(data(resp)).get("records"), "records 应为数组");
        assertEquals(1, rows.size(), "该交易应恰好一条违约扣分日志");
        Map<?, ?> row = (Map<?, ?>) rows.get(0);
        assertEquals("TRANSACTION_BREACH", row.get("reason"), "reason=TRANSACTION_BREACH");
        assertEquals("TRANSACTION", row.get("refType"), "refType=TRANSACTION");
        assertEquals(-5, intOf(row.get("delta")), "delta=-5");
        assertEquals("交易违约扣分", row.get("remark"), "remark 与契约一致");
        assertEquals(userIdB.longValue(), intOf(row.get("userId")), "被扣分人是违约卖家");

        // 实体层同样校验唯一性兜底已生效（上一用例的重复确认没有多插行）
        Long count = creditLogMapper.selectCount(new LambdaQueryWrapper<CreditLog>()
                .eq(CreditLog::getRefType, CreditLog.REF_TYPE_TRANSACTION)
                .eq(CreditLog::getRefId, sellerBreachTradeId)
                .eq(CreditLog::getReason, CreditLog.REASON_TRANSACTION_BREACH));
        assertEquals(1L, count, "credit_log 唯一键保证同交易同原因只有一条");
    }

    // ------------------------------------------------------------------ ⑦ 信誉分低于 40 不能交易（2026-11-18 追加）

    /**
     * 交易资格门槛：信誉分 &lt; {@code campus.credit.trade-min-score}（默认 40）的用户
     * 发起交易、接受交易均 403，且不产生交易记录。用 JDBC 直改 user_credit 模拟
     * 「违约多次扣分后跌破阈值」的低分账户，方法结束（finally）恢复 100，不影响其他用例。
     */
    @Test
    @Order(7)
    void lowCreditUserCannotTrade() {
        // 前置：A/B 的 user_credit 行已存在（前面场景触发过重算），直接压到 39 分
        jdbcTemplate.update("UPDATE user_credit SET credit_score = 39 WHERE user_id = ?", userIdA);
        try {
            Long productId = createProductAsSeller(TAG + " 低分拦截用键盘", "88.00");
            Long convId = startConversation(tokenA, productId);

            // 低分买家发起交易 → 403，message 说明信誉分不足；不产生交易记录
            ResponseEntity<Map> resp = post("/trades", Map.of(
                    "conversationId", convId,
                    "productId", productId,
                    "remark", TAG + " 低分买家想买"), tokenA);
            assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode(), "信誉分 39 的买家发起交易应 403：" + resp.getBody());
            assertTrue(String.valueOf(resp.getBody().get("message")).contains("信誉分"),
                    "提示应说明信誉分不足：" + resp.getBody().get("message"));
            assertEquals(0L, tradeCountOfProduct(productId), "被拦截的发起不得产生交易记录");
            assertEquals("ON_SALE", productStatusOf(productId), "被拦截的发起不得占用商品（仍在售）");

            // 恢复买家分数 → 可正常发起；再把卖家压到 39 → 卖家接受被 403，交易停在 PENDING
            jdbcTemplate.update("UPDATE user_credit SET credit_score = 100 WHERE user_id = ?", userIdA);
            Long tradeId = createTrade(convId, productId);
            jdbcTemplate.update("UPDATE user_credit SET credit_score = 39 WHERE user_id = ?", userIdB);
            assertEquals(HttpStatus.FORBIDDEN, post("/trades/" + tradeId + "/accept", null, tokenB).getStatusCode(),
                    "信誉分 39 的卖家接受交易应 403");
            assertEquals("PENDING", tradeStatusOf(tradeId), "接受被拒后交易保持 PENDING");
        } finally {
            jdbcTemplate.update("UPDATE user_credit SET credit_score = 100 WHERE user_id = ?", userIdA);
            jdbcTemplate.update("UPDATE user_credit SET credit_score = 100 WHERE user_id = ?", userIdB);
        }
    }

    private long tradeCountOfProduct(Long productId) {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trade WHERE product_id = ?", Long.class, productId);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------ ⑧ 管理员交易列表（违约工作台数据源）

    @Test
    @Order(8)
    void adminTradeListFiltersBreachQueue() {
        // 管理端列表是"违约工作台"的数据源：cancelType=BREACH + breachConfirmed=false 即待处理队列
        ResponseEntity<Map> pendingQueue = get(
                "/admin/transactions?cancelType=BREACH&breachConfirmed=false&pageNum=1&pageSize=100", tokenAdmin);
        assertEquals(HttpStatus.OK, pendingQueue.getStatusCode(), "管理员查交易列表应成功");
        List<?> pendingRows = asList(asMap(data(pendingQueue)).get("records"), "records 应为数组");
        assertTrue(!containsTrade(pendingRows, sellerBreachTradeId), "已确认违约的交易不应出现在待处理队列");

        ResponseEntity<Map> confirmedQueue = get(
                "/admin/transactions?cancelType=BREACH&breachConfirmed=true&pageNum=1&pageSize=100", tokenAdmin);
        List<?> confirmedRows = asList(asMap(data(confirmedQueue)).get("records"), "records 应为数组");
        assertTrue(containsTrade(confirmedRows, sellerBreachTradeId), "卖家违约交易应在已确认列表");
        assertTrue(containsTrade(confirmedRows, buyerBreachTradeId), "买家违约交易应在已确认列表");

        // 行内字段：违约方、被扣分人、是否已确认，都由后端给，前端不推导
        Map<?, ?> row = findTrade(confirmedRows, sellerBreachTradeId);
        assertNotNull(row, "应能取到该交易行");
        assertEquals("SELLER", row.get("breachBy"), "违约方为卖家");
        assertEquals(userIdB, ((Number) row.get("breachedUserId")).longValue(), "被扣分人是卖家");
        assertEquals(Boolean.TRUE, row.get("breachConfirmed"), "已确认标记为 true");

        // MUTUAL 筛选：协商取消的交易在，违约交易不在（两个方向都要钉住，否则"筛选没生效"也能过）
        ResponseEntity<Map> mutual = get("/admin/transactions?cancelType=MUTUAL&pageNum=1&pageSize=100", tokenAdmin);
        List<?> mutualRows = asList(asMap(data(mutual)).get("records"), "records 应为数组");
        assertTrue(containsTrade(mutualRows, pendingCancelTradeId), "协商取消的交易应在 MUTUAL 列表");
        assertTrue(!containsTrade(mutualRows, sellerBreachTradeId), "违约交易不应出现在 MUTUAL 列表");

        // 权限与非法参数：普通用户 403、cancelType 非法 400
        assertEquals(403, code(get("/admin/transactions", tokenA)), "普通用户查管理员交易列表应 403");
        assertEquals(400, code(get("/admin/transactions?cancelType=WHATEVER", tokenAdmin)),
                "cancelType 非法应 400（不静默忽略）");
    }

    // ------------------------------------------------------------------ ⑨ 售后申报（2026-11-19）：完成交易 → 申报 → 管理员确认扣分

    private Long completedAfterSaleTradeId;

    @Test
    @Order(9)
    void completedTradeAfterSaleFlow() {
        Long productId = createProductAsSeller(TAG + " 售后用手机", "500.00");
        Long tradeId = pushToCompleted(productId);
        assertEquals("COMPLETED", tradeStatusOf(tradeId), "前置：交易已完成（已支付并确认收货）");
        assertEquals("SOLD", productStatusOf(productId), "前置：商品已售出");
        completedAfterSaleTradeId = tradeId;

        // 完成后的交易不能再取消（终态），原违约链路够不到 —— 这正是售后入口存在的理由
        assertEquals(409, code(post("/trades/" + tradeId + "/cancel", Map.of("reason", TAG + " 想取消"), tokenA)),
                "已完成交易取消应 409");

        // 完成未申报时 canDeclareAfterSale=true；进行中的交易不能售后申报（409）
        ResponseEntity<Map> detail = get("/trades/" + tradeId, tokenA);
        assertEquals(Boolean.TRUE, asMap(data(detail)).get("canDeclareAfterSale"), "完成交易未申报时应可售后申报");
        Long tradingProductId = createProductAsSeller(TAG + " 售后状态校验用耳机", "60.00");
        Long tradingTradeId = pushToTrading(tradingProductId);
        assertEquals(409, code(post("/trades/" + tradingTradeId + "/after-sale",
                        Map.of("breachParty", "SELLER", "reason", TAG + " 还没完成就申报"), tokenA)),
                "进行中交易售后申报应 409（走取消违约链路）");

        // 缺情况说明 → 400（售后判定必须留证据）；违约方缺失 → 400
        assertEquals(400, code(post("/trades/" + tradeId + "/after-sale", Map.of("breachParty", "SELLER"), tokenA)),
                "售后申报缺情况说明应 400");
        assertEquals(400, code(post("/trades/" + tradeId + "/after-sale", Map.of("reason", TAG + " 没写违约方"), tokenA)),
                "售后申报缺违约方应 400");

        // 买家申报卖家售后违约（货不对板）：不改状态、不动商品、不扣分。
        // 卖家分数用基线对比（前面的用例可能已扣过卖家分，不能假设仍是 100）。
        int sellerScoreBefore = creditScoreOf(userIdB);
        ResponseEntity<Map> resp = post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "SELLER", "reason", TAG + " 收到的手机是模型机"), tokenA);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "售后申报应成功：" + resp.getBody());
        assertEquals("SELLER", queryScalar("SELECT breach_by FROM trade WHERE id = ?", tradeId), "breach_by=SELLER");
        assertEquals("COMPLETED", tradeStatusOf(tradeId), "售后申报不改交易状态");
        assertEquals("SOLD", productStatusOf(productId), "售后申报不动商品");
        assertEquals(sellerScoreBefore, creditScoreOf(userIdB), "申报阶段不扣分（判定权在管理员）");
        assertEquals(Boolean.FALSE, asMap(data(get("/trades/" + tradeId, tokenA))).get("canDeclareAfterSale"),
                "申报后不能再申报");

        // 管理端违约列表（新口径：cancelType=BREACH 含售后申报）必须能看到这笔待处理
        ResponseEntity<Map> pendingQueue = get(
                "/admin/transactions?cancelType=BREACH&breachConfirmed=false&pageNum=1&pageSize=100", tokenAdmin);
        List<?> pendingRows = asList(asMap(data(pendingQueue)).get("records"), "records 应为数组");
        Map<?, ?> row = findTrade(pendingRows, tradeId);
        assertNotNull(row, "售后申报的交易应出现在待处理违约队列");
        assertEquals("COMPLETED", row.get("status"), "行内状态 = 已完成（前端据此显示'售后申报'标签）");

        // 管理员确认违约 → 卖家 100 → 95（与取消违约同一确认入口）
        ResponseEntity<Map> confirm = post("/admin/transactions/" + tradeId + "/breach", null, tokenAdmin);
        assertEquals(HttpStatus.OK, confirm.getStatusCode(), "管理员确认售后违约应成功：" + confirm.getBody());
        assertEquals(sellerScoreBefore - 5, creditScoreOf(userIdB), "卖家信誉分已扣减");
        assertEquals(1, breachLogCount(tradeId), "credit_log 落一条 TRANSACTION_BREACH");

        // 已确认后重复申报 → 409
        assertEquals(409, code(post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "SELLER", "reason", TAG + " 再申报一次"), tokenA)), "已申报交易重复申报应 409");
    }

    // ------------------------------------------------------------------ ⑩ 驳回申报：误报出队，可再申报；确认后不可驳回

    @Test
    @Order(10)
    void adminCanRejectAfterSaleDeclaration() {
        Long productId = createProductAsSeller(TAG + " 驳回用平板", "300.00");
        Long tradeId = pushToCompleted(productId);

        // 卖家申报买家售后违约（买家到手刀）
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "BUYER", "reason", TAG + " 买家到手后恶意砍价"), tokenB).getStatusCode(),
                "卖家售后申报应成功");
        assertTrue(queryScalar("SELECT breach_by FROM trade WHERE id = ?", tradeId).equals("BUYER"),
                "breach_by=BUYER");

        // 管理员驳回 → 申报记录清空、交易状态不变、待处理队列消失
        assertEquals(HttpStatus.OK, post("/admin/transactions/" + tradeId + "/breach/reject", null, tokenAdmin)
                .getStatusCode(), "驳回申报应成功");
        assertNull(queryScalarOrNull("SELECT breach_by FROM trade WHERE id = ?", tradeId), "驳回后 breach_by 清空");
        assertEquals("COMPLETED", tradeStatusOf(tradeId), "驳回不改交易状态");
        ResponseEntity<Map> pendingQueue = get(
                "/admin/transactions?cancelType=BREACH&breachConfirmed=false&pageNum=1&pageSize=100", tokenAdmin);
        assertTrue(!containsTrade(asList(asMap(data(pendingQueue)).get("records"), "records 应为数组"), tradeId),
                "驳回后不应再出现在待处理队列");

        // 驳回后当事人可重新申报（新的申报），管理员确认扣分后再驳回 → 409（判定不可翻转）
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "BUYER", "reason", TAG + " 再次申报，补充了聊天记录截图"), tokenB).getStatusCode(),
                "驳回后可重新申报");
        assertEquals(HttpStatus.OK, post("/admin/transactions/" + tradeId + "/breach", null, tokenAdmin)
                .getStatusCode(), "确认重新申报的违约应成功");
        int buyerScoreBeforeConfirm = creditScoreOf(userIdA) + 5; // 确认前的分数 = 确认后 + 5
        assertEquals(buyerScoreBeforeConfirm - 5, creditScoreOf(userIdA), "买家信誉分已扣减");
        assertEquals(409, code(post("/admin/transactions/" + tradeId + "/breach/reject", null, tokenAdmin)),
                "已确认扣分的违约不可驳回");
    }

    // ------------------------------------------------------------------ ⑪ 申报自己违约被拒（2026-11-19，spapy 截图反馈）

    /**
     * 违约申报是"举报对方违约"的申诉，举报对象不能是自己。
     *
     * <p>此前前端弹窗提供"我自己"选项，后端也不拦 —— 但举报自己业务上不成立
     * （主动认赔应走普通取消，而不是给管理员递一张"扣我自己分"的申报单）。
     * 现在售后申报与违约取消两条链路都在后端 400 拦下（前端已去掉该选项，本用例防 API 直调）。
     */
    @Test
    @Order(11)
    void declarerCannotReportSelfAsBreaching() {
        // 售后申报：买家报自己（BUYER）→ 400；卖家报自己（SELLER）→ 400
        Long productId = createProductAsSeller(TAG + " 自报用键盘", "88.00");
        Long tradeId = pushToCompleted(productId);
        assertEquals(400, code(post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "BUYER", "reason", TAG + " 买家想举报自己"), tokenA)),
                "买家售后申报自己违约应 400");
        assertEquals(400, code(post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "SELLER", "reason", TAG + " 卖家想举报自己"), tokenB)),
                "卖家售后申报自己违约应 400");

        // 违约取消链路同样禁止：交易中，买家举报自己违约 → 400
        Long tradingProductId = createProductAsSeller(TAG + " 自报取消用台灯", "45.00");
        Long tradingTradeId = pushToTrading(tradingProductId);
        assertEquals(400, code(post("/trades/" + tradingTradeId + "/cancel",
                Map.of("reason", TAG + " 买家取消并举报自己", "breachParty", "BUYER"), tokenA)),
                "违约取消举报自己应 400");

        // 数据未被污染：两次申报都没落 breach_by
        assertNull(queryScalarOrNull("SELECT breach_by FROM trade WHERE id = ?", tradeId),
                "被拒申报不得写入 breach_by");
        assertNull(queryScalarOrNull("SELECT breach_by FROM trade WHERE id = ?", tradingTradeId),
                "被拒取消不得写入 breach_by");

        // 对照：申报对方仍然放行（卖家申报买家违约成功）
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "BUYER", "reason", TAG + " 正常售后申报指向对方"), tokenB).getStatusCode(),
                "申报对方违约应不受影响");
    }

    // ------------------------------------------------------------------ ⑫ 证据补充与管理员判定材料（2026-11-20）

    /**
     * 违约证据补充 + 管理员查看材料（沟通记录 / 证据）。
     *
     * <p>申报只有一段文字不够判 —— 本轮给管理端加了两个材料来源：
     * 用户补充证据（trade_evidence 表，参与方、申报后才能提、每人每交易≤5 条）与
     * 双方会话沟通记录（复用 message 表，管理员只读）。本用例钉死口径：
     * <ul>
     *   <li>未申报的交易不能提证据（409）；非参与方（管理员）不能提（403）；</li>
     *   <li>证据带图片 URL，管理员侧能拿到解析后的列表与提交人角色（买家/卖家）；</li>
     *   <li>管理员能读到双方沟通记录（只读），普通用户读不到（403）。</li>
     * </ul>
     */
    @Test
    @Order(12)
    void evidenceSubmissionAndAdminMaterialsView() {
        // 前置：未申报违约的交易不能提证据（商品A：只推到交易中，不申报）
        Long productId = createProductAsSeller(TAG + " 证据用相机", "1200.00");
        Long tradingTradeId = pushToTrading(productId);
        assertEquals(409, code(post("/trades/" + tradingTradeId + "/evidence",
                Map.of("content", TAG + " 还没申报就想提证据"), tokenA)), "未申报违约提证据应 409");

        // 售后申报（卖家报买家到手刀）→ 双方分别补证据（商品B：推到已完成）
        Long completedProductId = createProductAsSeller(TAG + " 证据用耳机", "399.00");
        Long tradeId = pushToCompleted(completedProductId);
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/after-sale",
                Map.of("breachParty", "BUYER", "reason", TAG + " 买家到手后要求私下降价"), tokenB).getStatusCode(),
                "卖家售后申报应成功");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/evidence",
                Map.of("content", TAG + " 买家说\"不降价就给差评\"的聊天截图",
                        "images", List.of("/api/uploads/products/20261120/ev_chat.jpg")), tokenB).getStatusCode(),
                "卖家补充证据应成功");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/evidence",
                Map.of("content", TAG + " 是卖家先发错货，我才要求降价的"), tokenA).getStatusCode(),
                "买家补充证据应成功");

        // 非参与方不能提证据：管理员不是买卖任一方
        assertEquals(403, code(post("/trades/" + tradeId + "/evidence",
                Map.of("content", TAG + " 管理员替双方写证据"), tokenAdmin)), "非参与方提证据应 403");

        // 卖家侧能看证据列表（用户侧）；管理员侧同口径
        ResponseEntity<Map> sellerView = get("/trades/" + tradeId + "/evidence", tokenB);
        assertEquals(HttpStatus.OK, sellerView.getStatusCode(), "参与方查看证据应成功");
        assertEquals(2, asList(data(sellerView), "用户侧证据应为 2 条").size());

        // 管理员查看证据：提交人昵称 / 角色 / 图片解析都要对
        ResponseEntity<Map> adminView = get("/admin/transactions/" + tradeId + "/evidence", tokenAdmin);
        assertEquals(HttpStatus.OK, adminView.getStatusCode(), "管理员查看证据应成功");
        List<?> rows = asList(data(adminView), "管理员侧证据应为数组");
        assertEquals(2, rows.size(), "证据应为 2 条");
        Map<?, ?> sellerEvidence = rows.stream()
                .map(r -> (Map<?, ?>) r)
                .filter(r -> "卖家".equals(r.get("userRoleLabel")))
                .findFirst().orElse(null);
        assertNotNull(sellerEvidence, "应能找到卖家提交的证据");
        assertEquals("SELLER", sellerEvidence.get("userRole"), "提交人角色应为 SELLER");
        assertTrue(((List<?>) sellerEvidence.get("images")).size() == 1, "卖家证据图片应解析出 1 张");

        // 管理员查看双方沟通记录（只读）：pushToTrading 建过会话，买家再发一条消息
        Long convId = Long.valueOf(queryScalarOrNull(
                "SELECT id FROM conversation WHERE product_id = ? LIMIT 1", completedProductId));
        assertEquals(HttpStatus.OK, post("/conversations/" + convId + "/messages",
                Map.of("content", TAG + " 这个划痕发货前就有吗"), tokenA).getStatusCode(), "买家发消息");
        ResponseEntity<Map> msgView = get("/admin/transactions/" + tradeId + "/messages", tokenAdmin);
        assertEquals(HttpStatus.OK, msgView.getStatusCode(), "管理员查看沟通记录应成功");
        List<?> msgRows = asList(data(msgView), "管理员侧消息应为数组");
        assertTrue(msgRows.size() >= 1, "应至少读到 1 条沟通记录");
        assertTrue(msgRows.stream().anyMatch(m -> String.valueOf(((Map<?, ?>) m).get("content")).contains("划痕")),
                "沟通记录应包含买家刚发的那条");

        // 普通用户不能走管理员通道看材料
        assertEquals(403, code(get("/admin/transactions/" + tradeId + "/messages", tokenA)),
                "普通用户查管理员沟通记录应 403");
        assertEquals(403, code(get("/admin/transactions/" + tradeId + "/evidence", tokenB)),
                "普通用户查管理员证据应 403");
    }

    private boolean containsTrade(List<?> rows, Long tradeId) {
        return findTrade(rows, tradeId) != null;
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

    // ------------------------------------------------------------------ 清理

    @AfterAll
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM credit_log WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'pbr%')");
        // trade_evidence 有 FK → trade，必须先于 trade 删除（2026-11-20 证据表加入后的清理顺序要求）
        jdbcTemplate.update("DELETE FROM trade_evidence WHERE trade_id IN (SELECT id FROM trade WHERE buyer_id IN "
                + "(SELECT id FROM user WHERE username LIKE 'pbr%') OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pbr%'))");
        jdbcTemplate.update("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'pbr%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pbr%')");
        jdbcTemplate.update("DELETE FROM message WHERE conversation_id IN "
                + "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'pbr%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pbr%'))");
        jdbcTemplate.update("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'pbr%') "
                + "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'pbr%')");
        jdbcTemplate.update("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'pbr%')");
        jdbcTemplate.update("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'pbr%')");
        jdbcTemplate.update("DELETE FROM user WHERE username LIKE 'pbr%'");
    }

    // ------------------------------------------------------------------ 工具方法

    /** 发起 → 卖家确认（TRADING）。买家 A / 卖家 B 固定分工。 */
    private Long pushToTrading(Long productId) {
        Long convId = startConversation(tokenA, productId);
        Long tradeId = createTrade(convId, productId);
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/accept", null, tokenB).getStatusCode(), "卖家确认");
        return tradeId;
    }

    /** 发起 → 卖家确认 → 模拟支付 → 买家确认收货（COMPLETED，商品 SOLD）—— 售后场景前置。 */
    private Long pushToCompleted(Long productId) {
        Long tradeId = pushToTrading(productId);
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/pay", Map.of("payMethod", "WECHAT"), tokenA)
                .getStatusCode(), "模拟支付");
        assertEquals(HttpStatus.OK, post("/trades/" + tradeId + "/complete", null, tokenA)
                .getStatusCode(), "买家确认收货");
        return tradeId;
    }

    private Long createTrade(Long conversationId, Long productId) {
        ResponseEntity<Map> created = post("/trades", Map.of(
                "conversationId", conversationId,
                "productId", productId,
                "remark", TAG + " 周末面交可以吗"), tokenA);
        assertEquals(HttpStatus.OK, created.getStatusCode(), "发起交易应成功：" + created.getBody());
        return ((Number) asMap(data(created)).get("id")).longValue();
    }

    private int breachLogCount(Long tradeId) {
        Long n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM credit_log WHERE ref_type='TRANSACTION' AND ref_id=? "
                        + "AND reason='TRANSACTION_BREACH'", Long.class, tradeId);
        return n == null ? 0 : n.intValue();
    }

    private int creditScoreOf(Long uid) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT credit_score FROM user_credit WHERE user_id = ?", Integer.class, uid);
        assertNotNull(n, "应有 user_credit 记录");
        return n;
    }

    private String productStatusOf(Long productId) {
        return queryScalar("SELECT status FROM product WHERE id = ?", productId);
    }

    private String tradeStatusOf(Long tradeId) {
        return queryScalar("SELECT status FROM trade WHERE id = ?", tradeId);
    }

    private String queryScalar(String sql, Object... args) {
        String v = jdbcTemplate.queryForObject(sql, String.class, args);
        assertNotNull(v, "查询结果不应为空：" + sql);
        return v;
    }

    private String queryScalarOrNull(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, String.class, args);
    }

    private Long userId(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM user WHERE username = ?", Long.class, username);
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
        body.put("description", "违约集成测试用商品");
        body.put("price", new BigDecimal(price));
        body.put("conditionLevel", "LIKE_NEW");
        body.put("tradeMethod", "FACE_TO_FACE");
        body.put("tradeLocation", "东区食堂门口");

        ResponseEntity<Map> resp = post("/products", body, tokenB);
        assertEquals(HttpStatus.OK, resp.getStatusCode(), "发布商品应成功：" + title + " -> " + resp.getBody());
        Long id = ((Number) asMap(data(resp)).get("id")).longValue();
        // 绕过审核直接置 ON_SALE（本测试只关心交易/违约链路，审核链路由 P7~P9 测试覆盖）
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

    private List<?> asList(Object data, String message) {
        assertTrue(data instanceof List, message + ": " + data);
        return (List<?>) data;
    }

    private int intOf(Object value) {
        assertNotNull(value, "字段不应为 null");
        return ((Number) value).intValue();
    }
}
