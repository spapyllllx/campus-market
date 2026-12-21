package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.AdminBreachVO;
import com.campus.market.dto.AdminTradeQuery;
import com.campus.market.dto.AdminTradeVO;
import com.campus.market.dto.EvidenceCreateRequest;
import com.campus.market.dto.MessageVO;
import com.campus.market.dto.TradeAlertVO;
import com.campus.market.dto.TradeCancelRequest;
import com.campus.market.dto.TradeCreateRequest;
import com.campus.market.dto.TradeEvidenceVO;
import com.campus.market.dto.TradeQuery;
import com.campus.market.dto.TradeVO;

import java.util.List;

/**
 * 交易服务 —— P11（接口契约 §8.10）。
 *
 * <p>状态机（唯一裁决点是 {@link com.campus.market.enums.TradeStatus} 的 {@code isActive()} / {@code isFinished()}
 * 与 {@code TradeServiceImpl} 的显式流转判定；2026-11-18 简化，ACCEPTED 仅为存量兼容）：
 * <pre>
 * PENDING ──卖家确认──▶ TRADING ──买家确认收货──▶ COMPLETED（商品同事务 → SOLD）
 *    │                    │
 *    │        （存量 ACCEPTED 也视同可完成/可取消）
 *    └────────────────────┴──▶ CANCELLED（任一方，终态前）
 *
 * <p><b>2026-11-18 三次决策（发起即占用）</b>：买家发起交易时商品即同事务 {@code ON_SALE → TRADING}
 * （此前发起不改商品状态，导致待确认阶段商品仍在广场公开，实测暴露为可见性缺陷）；
 * 交易取消（任意未终态）时商品回退 {@code ON_SALE}。
 * </pre>
 *
 * <p>权限与一致性一律在实现层硬校验（AUTH-02 / AUTH-05），Controller 零业务判断（总指令第二十九条）。
 */
public interface TradeService {

    /**
     * 发起交易（仅买家）。
     *
     * <p>前置：会话存在、当前用户是会话买家、请求商品与会话绑定的商品一致、
     * 商品处于 {@code ON_SALE}、该商品无进行中交易（并发由商品行锁串行化）。
     * 产出：一行 {@code trade}（{@code PENDING}，成交价 = 商品当前价快照）；
     * **2026-11-18 三次决策：发起即占用 —— 同事务把商品 {@code ON_SALE → TRADING}**。
     */
    TradeVO create(TradeCreateRequest request);

    /** 我的交易列表（买/卖双向），按创建时间倒序分页，支持 role / status / productId 筛选。 */
    PageResult<TradeVO> listMine(TradeQuery query);

    /**
     * 交易下架提醒（2026-11-20 迭代十五，接口契约 §8.10.11）：当前用户参与中
     * （{@code PENDING/ACCEPTED/TRADING}）但商品已被下架（{@code OFF_SHELF}）的交易。
     *
     * <p>给前端的弹窗轮询用（App.vue 30s 轮询一次）：买家/供货方发起交易后商品被
     * 卖家下架、管理员违规下架或举报成立下架时，双方都能第一时间被告知，
     * 而不是等到点进「我的交易」才发现按钮点不动。
     */
    List<TradeAlertVO> listOffShelfAlerts();

    /** 交易详情（仅参与者可见）。 */
    TradeVO detail(Long tradeId);

    /**
     * 卖家确认：{@code PENDING → TRADING}（2026-11-18 起不再经过 ACCEPTED）。
     * 商品在买家发起时已同事务置 TRADING（发起即占用），accept 不再动商品状态。仅卖家。
     */
    TradeVO accept(Long tradeId);

    /**
     * 确认收货（2026-11-18 二次决策，原「完成交易」）：{@code TRADING → COMPLETED}
     * （存量 ACCEPTED 同样放行），**同事务把商品置 {@code SOLD}**。**仅买家**——
     * 卖家的义务在 accept（确认交易）就结束，卖方再点完成只会让买家被动"被完成"，没有业务价值。
     * **2026-11-18 迭代十起要求已支付**：pay_status ≠ PAID → 409「请先完成支付」。
     */
    TradeVO complete(Long tradeId);

    /**
     * 模拟支付（2026-11-18 迭代十）：买家在 TRADING（存量 ACCEPTED）阶段付款。
     * 仅买家；仅 UNPAID 可付（重复支付 409）；金额 = 成交价快照；
     * 写 pay_status=PAID / pay_method / pay_no / pay_time，**交易状态机不变**。
     * 已付款交易被取消时由 cancel 模拟退款（PAID → REFUNDED）。
     */
    TradeVO pay(Long tradeId, com.campus.market.dto.TradePayRequest request);

    /**
     * 取消交易：{@code PENDING/ACCEPTED/TRADING → CANCELLED}。任一方。任意未终态取消均把商品回退 {@code ON_SALE}（发起即占用）。
     *
     * <p><b>违约申报（2026-11-18 L1 新增）</b>：请求携带 {@code breachParty}（BUYER/SELLER）时，
     * 本次取消被标记为「违约取消」（cancel_type=BREACH）并记录违约方；申报**不扣分**，
     * 扣分由管理员确认（{@link #confirmBreach}）后统一触发。
     * 仅 TRADING（存量 ACCEPTED）可申报 —— PENDING（卖家尚未确认）的取消不构成违约，
     * 携带 breachParty 直接 409；不带则按普通协商取消（MUTUAL）处理。
     */
    TradeVO cancel(Long tradeId, TradeCancelRequest request);

    /**
     * 售后违约申报（2026-11-19 新增，契约 §8.10.10）：交易完成后（COMPLETED，买家已支付并确认收货）
     * 任一方可申报"货不对板 / 虚假发货 / 到手刀"等违约情形。申报只写 {@code breach_by / breach_reason}，
     * <b>不改交易状态、不动商品、不扣分</b>；扣分由管理员确认（{@link #confirmBreach}）统一触发。
     * 已申报过（breach_by 非空）的交易重复申报 409；管理员驳回（{@link #rejectBreachDeclaration}）后可再申报。
     */
    TradeVO declareAfterSale(Long tradeId, com.campus.market.dto.TradeAfterSaleRequest request);

    /**
     * 管理员确认交易违约（2026-11-18 L1，2026-11-19 放宽）：接受两类交易 ——
     * ① 已取消（CANCELLED）且 cancel_type=BREACH（取消时申报违约）；② 已完成（COMPLETED）且 breach_by 非空（售后申报）。
     * 确认后对违约方写 credit_log（TRANSACTION_BREACH，delta=-违约扣分配置）并重算其信誉分。
     * 同一交易只允许判定一次（服务层先查 + DB 唯一键兜底，重复 409）。AI 不参与违约判定。
     */
    AdminBreachVO confirmBreach(Long tradeId);

    /**
     * 管理员驳回违约申报（2026-11-19 新增）：判定申报不成立，让误报出队。
     * 清空 {@code breach_by / breach_reason}；若交易是"取消违约"（cancel_type=BREACH）同时置回 MUTUAL
     * （否则驳回后交易仍会被违约列表筛出来，永远挂在待处理队列）。已确认（credit_log 已有记录）的交易不可驳回 409。
     * 驳回后当事人可重新申报（视作新的申报）。
     */
    void rejectBreachDeclaration(Long tradeId);

    /**
     * 管理员交易列表（2026-11-18，违约工作台的数据源）。
     *
     * <p>与用户侧 {@link #listMine} 的本质区别：**不带"我的"约束**，管理员能看全量；
     * 按 {@code status} / {@code cancelType} / {@code breachConfirmed} 筛选。
     * 典型用法：{@code cancelType=BREACH&breachConfirmed=false} 得到"待处理违约申报"队列。
     *
     * <p>返回 {@link AdminTradeVO}（纯事实，不含 can* 之类"当前用户能不能点"的推导）。
     *
     * @param query 查询条件（均可选）
     * @return 分页结果
     */
    PageResult<AdminTradeVO> adminList(AdminTradeQuery query);

    /**
     * 当前用户是否是该商品**进行中（active）交易的参与方**（买家或卖家）。
     *
     * <p>2026-11-18 起交易中（{@code TRADING}）商品不再公开可见，仅买卖双方（+管理员）可见、
     * 可沟通——商品详情、发起会话、收藏三处守卫都用本方法做"参与方"豁免，保证口径唯一。
     */
    boolean isParticipantOfActiveTrade(Long productId, Long userId);

    // ------------------------------------------------------------------ 证据补充与沟通记录（2026-11-20）

    /**
     * 提交违约/售后证据（2026-11-20）：仅交易参与方；仅已申报违约（breach_by 非空）的交易。
     * 文字说明必填 ≤500 字；图片选填 ≤3 张（URL 须先经 /products/images 上传）。
     * 同一人对同一交易最多 5 条（防刷，不设 DB 唯一键）。证据只是判定参考，不改交易状态、不动信誉分。
     */
    TradeEvidenceVO addEvidence(Long tradeId, EvidenceCreateRequest request);

    /**
     * 查看交易的证据列表（2026-11-20）：仅交易参与方（管理员走 {@link #listEvidenceAsAdmin}）。
     * 按提交时间正序（早的先说，符合"补充材料"的时间线直觉）。
     */
    List<TradeEvidenceVO> listEvidenceForCurrentUser(Long tradeId);

    /**
     * 管理员查看交易的证据列表（2026-11-20）：无参与方限制，按提交时间正序。
     * {@code requireAdmin()} 由控制器保证，服务层不再重复校验角色。
     */
    List<TradeEvidenceVO> listEvidenceAsAdmin(Long tradeId);

    /**
     * 管理员查看交易双方此前的会话沟通记录（2026-11-20，只读）。
     *
     * <p>交易由会话发起但 trade 表不落 conversation_id —— 用 (productId, buyerId, sellerId)
     * 三元组定位会话（conversation 有唯一约束）。交易未经会话发起（理论不可能，兜底）或
     * 会话已被删时返回空列表而非 410 —— 管理员需要的是"能继续判定"，而不是被历史数据卡死。
     *
     * <p><b>只读</b>：不标记已读、不给管理员发消息的入口（管理员不是交易参与方，
     * 往会话里插话会破坏"双方沟通"的数据边界）。
     */
    List<MessageVO> adminListMessages(Long tradeId);
}
