package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.TradeCancelRequest;
import com.campus.market.dto.TradeCreateRequest;
import com.campus.market.dto.TradeQuery;
import com.campus.market.dto.TradeVO;

/**
 * 交易服务 —— P11（接口契约 §8.10）。
 *
 * <p>状态机（唯一裁决点是 {@link com.campus.market.enums.TradeStatus} 的 {@code isActive()} / {@code isFinished()}
 * 与 {@code TradeServiceImpl} 的显式流转判定）：
 * <pre>
 * PENDING ──卖家确认──▶ ACCEPTED ──卖家进入交易──▶ TRADING ──任一方完成──▶ COMPLETED（商品同事务 → SOLD）
 *    │                     │                        │
 *    └─────────────────────┴────────────────────────┴──▶ CANCELLED（任一方，终态前）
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
     * 产出：一行 {@code trade}（{@code PENDING}，成交价 = 商品当前价快照）；**不改商品状态**。
     */
    TradeVO create(TradeCreateRequest request);

    /** 我的交易列表（买/卖双向），按创建时间倒序分页，支持 role / status / productId 筛选。 */
    PageResult<TradeVO> listMine(TradeQuery query);

    /** 交易详情（仅参与者可见）。 */
    TradeVO detail(Long tradeId);

    /** 卖家确认：{@code PENDING → ACCEPTED}，同事务把商品 {@code ON_SALE → TRADING}。仅卖家。 */
    TradeVO accept(Long tradeId);

    /** 卖家进入交易（线下交付开始）：{@code ACCEPTED → TRADING}。仅卖家。 */
    TradeVO start(Long tradeId);

    /** 完成交易：{@code TRADING → COMPLETED}，**同事务把商品置 {@code SOLD}**。买卖任一方。 */
    TradeVO complete(Long tradeId);

    /** 取消交易：{@code PENDING/ACCEPTED/TRADING → CANCELLED}。任一方。交易中取消时商品回退 {@code ON_SALE}。 */
    TradeVO cancel(Long tradeId, TradeCancelRequest request);
}
