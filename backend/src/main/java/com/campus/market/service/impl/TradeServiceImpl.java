package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.AdminBreachVO;
import com.campus.market.dto.AdminTradeQuery;
import com.campus.market.dto.AdminTradeVO;
import com.campus.market.dto.EvidenceCreateRequest;
import com.campus.market.dto.MessageVO;
import com.campus.market.dto.TradeAlertVO;
import com.campus.market.dto.TradeCancelRequest;
import com.campus.market.dto.TradeCreateRequest;
import com.campus.market.dto.TradeEvidenceVO;
import com.campus.market.dto.TradePayRequest;
import com.campus.market.dto.TradeQuery;
import com.campus.market.dto.TradeVO;
import com.campus.market.entity.Conversation;
import com.campus.market.entity.Message;
import com.campus.market.entity.Product;
import com.campus.market.entity.Review;
import com.campus.market.entity.Trade;
import com.campus.market.entity.TradeEvidence;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.BreachParty;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
import com.campus.market.enums.TradeCancelType;
import com.campus.market.enums.TradePayStatus;
import com.campus.market.enums.TradeStatus;
import com.campus.market.mapper.ConversationMapper;
import com.campus.market.mapper.MessageMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeEvidenceMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.CreditService;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 交易服务实现 —— P11（接口契约 §8.10）。
 *
 * <p>设计要点（骨架照抄 P10 {@code ConversationServiceImpl} 的"硬校验 + 同事务 + 服务端推导"）：
 * <ul>
 *   <li><b>权限服务层硬校验</b>：非参与者 403、非卖家执行卖家动作 403、交易不存在 410、状态非法流转 409
 *       —— 全部不接受前端控制（AUTH-05）；</li>
 *   <li><b>同一商品只一笔 active 交易</b>：发起时先 {@code SELECT ... FOR UPDATE} 锁商品行，
 *       再 count active 交易（裸 count 会有竞态，见 §4.2）。</li>
 *   <li><b>买卖双方由会话/商品推导</b>：{@code buyer} = 会话发起方、{@code seller} = 会话记录的商品发布者；
 *       <b>不接受前端传 buyerId / sellerId / price</b>；</li>
 *   <li><b>价格下单快照</b>：{@code trade.price} 取发起那一刻的 {@code product.price}；</li>
 *   <li><b>数据一致性由后端终校验</b>（总指令第四十三条）：交易完成与"商品置 SOLD"同事务；
 *       商品 {@code SOLD} 或有 active 交易后不得再发起（状态校验 + active 计数双保险）。</li>
 * </ul>
 *
 * <p><b>商品状态只有两次写入，且都过 {@link ProductStatus#isLegalTransition}</b>（P11-D2，2026-11-18 简化）：
 * {@code accept} 时 {@code ON_SALE → TRADING}、{@code complete} 时 {@code TRADING → SOLD}。
 * {@code create} **完全不改商品状态**（§8.10.1 注：发起交易不占用商品状态位，
 * 商品是否"已被占用"由 active 交易计数表达）。
 *
 * <p><b>2026-11-18 状态机简化（决策记录见 docs/项目纪要.md）</b>：
 * 原「卖家确认 accept → ACCEPTED → 卖家 start → TRADING」的三步流转在校园当面交易场景下
 * 没有业务价值，卖家要连点两次按钮、买家全程只能干等（真实演示中暴露的体验问题）。
 * 现在 {@code accept} 直接 {@code PENDING → TRADING}，{@code start} 接口删除；
 * {@code ACCEPTED} 枚举保留（存量数据兼容），{@code complete} 对它同样放行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TradeServiceImpl implements TradeService {

    /** {@code role=initiated}：我发起的（我是买家） */
    private static final String ROLE_INITIATED = "initiated";
    /** {@code role=received}：我收到的（我是卖家） */
    private static final String ROLE_RECEIVED = "received";

    private static final DateTimeFormatter TRADE_NO_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private static final int TEXT_MAX = 255;

    /**
     * 进行中（占用商品）的交易状态集合。
     * <p>从 {@link TradeStatus#isActive()} 推导而不是手写三个枚举名 —— 枚举将来增减状态时这里自动跟随，
     * 不会出现"枚举改了、这里的 list 忘了改"的静默不一致。
     */
    private static final List<TradeStatus> ACTIVE_STATUSES =
            Arrays.stream(TradeStatus.values()).filter(TradeStatus::isActive).toList();

    private final TradeMapper tradeMapper;
    private final ConversationMapper conversationMapper;
    private final ProductMapper productMapper;
    private final ReviewMapper reviewMapper;
    private final UserMapper userMapper;
    /** 2026-11-20：违约/售后证据补充 + 管理员查看双方沟通记录（只读） */
    private final TradeEvidenceMapper tradeEvidenceMapper;
    private final MessageMapper messageMapper;
    /** Spring Boot 自带的 Jackson ObjectMapper，用于证据图片数组的序列化/反序列化（与 ReviewServiceImpl 同套路） */
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    /** P14：交易进入终态后重算双方的信誉交易计数（完成/取消次数） */
    private final CreditService creditService;

    /**
     * 交易违约扣分值（与 {@code CreditServiceImpl} 同一配置项 {@code campus.credit.breach-deduction}，默认 5）。
     * 仅用于 AdminBreachVO 回显；实际扣分与校验在 CreditService，避免两处口径漂移。
     */
    @Value("${campus.credit.breach-deduction:5}")
    private int breachDeduction;

    // ------------------------------------------------------------------ 发起交易

    @Override
    @Transactional
    public TradeVO create(TradeCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        // 2026-11-18 交易资格门槛：信誉分低于 campus.credit.trade-min-score（默认 40）不能发起交易
        creditService.requireTradeEligible(userId, "发起交易");
        if (request == null || request.getConversationId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "会话ID不能为空");
        }
        if (request.getProductId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "商品ID不能为空");
        }
        String remark = normalizeText(request.getRemark(), "留言");

        Conversation conv = conversationMapper.selectById(request.getConversationId());
        if (conv == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "会话不存在或已被删除");              // 410
        }
        if (!Objects.equals(conv.getBuyerId(), userId)) {
            // 2026-11-19 求购广场：会话发起方恒落在 buyer_id。
            // 出售场景他叫"买家"，求购场景他叫"供货方"（他要供货给需求方），故文案不再写死"买家"。
            throw new BusinessException(ResultCode.FORBIDDEN, "只有会话发起方可以发起交易");             // 403
        }
        if (!Objects.equals(conv.getProductId(), request.getProductId())) {
            throw new BusinessException(ResultCode.CONFLICT, "请求商品与该会话不一致");                  // 409
        }

        // 先锁商品行：把"同一商品的并发发起"串行化，后面的 active 计数才可信（§4.2 / §8.10.2）
        Product product = lockProduct(conv.getProductId());
        if (!product.getStatus().isTradable()) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "该商品当前状态为「" + product.getStatus().getLabel() + "」，无法发起交易");          // 409
        }
        if (countActiveTrades(product.getId()) > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "该商品已有进行中的交易");                  // 409
        }

        // 2026-11-18 迭代十一（spapy 任务书）：**确认即占用** —— 发起交易不再改商品状态，
        // PENDING（待卖家确认）阶段商品保持 ON_SALE 继续公开：其他买家可以照常浏览、
        // 沟通、收藏，只是再发起交易会被上方 active 计数 409 拦下（卖家未确认前不算成交）。
        // 商品在卖家 accept 时才同事务 ON_SALE → TRADING（见 accept），取消后回到在售。

        Trade trade = new Trade();
        trade.setTradeNo(nextTradeNo());
        trade.setProductId(product.getId());
        trade.setBuyerId(conv.getBuyerId());     // 后端推导，不收前端值
        trade.setSellerId(conv.getSellerId());   // 后端推导，不收前端值
        trade.setPrice(product.getPrice());      // 参数 E：下单时价格快照
        trade.setStatus(TradeStatus.PENDING);
        trade.setRemark(remark);
        tradeMapper.insert(trade);
        // 商品状态未动（迭代十一：确认即占用，accept 时才置 TRADING）
        return toVO(trade, userId);
    }

    // ------------------------------------------------------------------ 查询

    @Override
    public PageResult<TradeVO> listMine(TradeQuery query) {
        Long userId = SecurityUtils.getCurrentUserId();
        TradeQuery q = query == null ? new TradeQuery() : query;

        long total = tradeMapper.selectCount(buildWrapper(userId, q));
        if (total == 0) {
            return PageResult.empty(q.getPageNum(), q.getPageSize());
        }
        long offset = (q.getPageNum() - 1) * q.getPageSize();
        List<Trade> list = tradeMapper.selectList(buildWrapper(userId, q)
                .orderByDesc(Trade::getCreateTime)
                .orderByDesc(Trade::getId)
                .last("LIMIT " + offset + ", " + q.getPageSize()));

        // 批量联查商品 / 用户，避免 N+1
        Set<Long> productIds = list.stream().map(Trade::getProductId).collect(Collectors.toSet());
        Set<Long> userIds = new HashSet<>();
        list.forEach(t -> {
            userIds.add(t.getBuyerId());
            userIds.add(t.getSellerId());
        });
        Map<Long, Product> productMap = productMapper
                .selectList(new LambdaQueryWrapper<Product>().in(Product::getId, productIds))
                .stream().collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));
        Map<Long, User> userMap = userMapper
                .selectList(new LambdaQueryWrapper<User>().in(User::getId, userIds))
                .stream().collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));

        // P13：批量取回这些交易的评价人集合，供 TradeVO 推导 canReview/reviewedByMe/reviewedByPeer（避免 N+1）
        Set<Long> tradeIds = list.stream().map(Trade::getId).collect(Collectors.toSet());
        Map<Long, Set<Long>> reviewMap = loadReviewReviewerIds(tradeIds);
        // 2026-11-18：批量取回每笔交易对应的会话 id，供前端「进入沟通」入口（避免 N+1）
        Map<String, Long> convMap = loadConversationIds(list);

        List<TradeVO> vos = list.stream().map(t -> toVO(t, userId,
                productMap.get(t.getProductId()),
                userMap.get(t.getBuyerId()),
                userMap.get(t.getSellerId()),
                reviewMap, convMap)).collect(Collectors.toList());
        return new PageResult<>(vos, total, q.getPageNum(), q.getPageSize());
    }

    // ------------------------------------------------------------------ 下架提醒（迭代十五）

    @Override
    public List<TradeAlertVO> listOffShelfAlerts() {
        Long userId = SecurityUtils.getCurrentUserId();

        // ① 我参与中的交易（买家或卖家任一侧；PENDING/ACCEPTED/TRADING，终态不提醒）
        //    TradeStatus.isActive() 的口径见其注释：这三个状态即为"未终态"，
        //    这里显式枚举而不是调 isActive()，与 buildWrapper 的 parseStatuses 口径保持一致可读。
        List<Trade> actives = tradeMapper.selectList(new LambdaQueryWrapper<Trade>()
                .and(w -> w.eq(Trade::getBuyerId, userId).or().eq(Trade::getSellerId, userId))
                .in(Trade::getStatus, TradeStatus.PENDING, TradeStatus.ACCEPTED, TradeStatus.TRADING)
                .orderByDesc(Trade::getUpdateTime)
                .last("LIMIT 20"));
        if (actives.isEmpty()) {
            return List.of();
        }

        // ② 批量联查商品（避免 N+1），只保留"商品已被下架"的交易。
        //    逻辑删除由 MP 自动拼进 WHERE，已删除商品不会命中（deleted 置 1 查不出来），
        //    即"卖家删了商品"与"下架"同等对待 —— 交易挂着但商品没了，同样该提醒。
        Set<Long> productIds = actives.stream().map(Trade::getProductId).collect(Collectors.toSet());
        Map<Long, Product> productMap = productMapper
                .selectList(new LambdaQueryWrapper<Product>().in(Product::getId, productIds))
                .stream().collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));

        List<TradeAlertVO> alerts = new ArrayList<>();
        for (Trade trade : actives) {
            Product product = productMap.get(trade.getProductId());
            if (product == null || product.getStatus() != ProductStatus.OFF_SHELF) {
                continue;
            }
            ProductType type = ProductType.defaultIfNull(product.getProductType());
            TradeAlertVO vo = new TradeAlertVO();
            vo.setId(trade.getId());
            vo.setTradeNo(trade.getTradeNo());
            vo.setProductId(product.getId());
            vo.setProductTitle(product.getTitle());
            vo.setProductCover(product.getCoverImage());
            vo.setProductTypeLabel(type.getLabel());
            // 角色名从类型推导（与 toVO 同口径）：字段名 buyer/seller 是 P11 契约，
            // 求购场景下语义是 供货方/需求方，文案统一由枚举下发，前端不自行翻译。
            boolean iAmBuyerSide = userId.equals(trade.getBuyerId());
            vo.setMyRoleLabel(iAmBuyerSide ? type.buyerRoleLabel() : type.sellerRoleLabel());
            vo.setTradeStatus(trade.getStatus().name());
            vo.setTradeStatusLabel(trade.getStatus().getLabel());
            vo.setCreateTime(trade.getCreateTime());
            alerts.add(vo);
        }
        return alerts;
    }

    // ------------------------------------------------------------------ 管理员列表（违约工作台）

    @Override
    public PageResult<AdminTradeVO> adminList(AdminTradeQuery query) {
        AdminTradeQuery q = query == null ? new AdminTradeQuery() : query;

        LambdaQueryWrapper<Trade> wrapper = new LambdaQueryWrapper<>();
        String status = trimToNull(q.getStatus());
        if (status != null) {
            List<TradeStatus> statuses = parseStatuses(status);
            if (!statuses.isEmpty()) {
                wrapper.in(Trade::getStatus, statuses);
            }
        }
        String cancelTypeText = trimToNull(q.getCancelType());
        TradeCancelType cancelType = null;
        if (cancelTypeText != null) {
            cancelType = parseCancelType(cancelTypeText);
            // 2026-11-19 口径扩展：BREACH 列表 = 取消时申报违约（cancel_type=BREACH）
            //           + 售后申报违约（COMPLETED 且 breach_by 非空，cancel_type 为 NULL）。
            //           两条申报路径共用同一个违约工作台，漏掉任何一条都会让申报石沉大海。
            if (cancelType == TradeCancelType.BREACH) {
                wrapper.and(w -> w.eq(Trade::getCancelType, TradeCancelType.BREACH)
                        .or().isNotNull(Trade::getBreachBy));
            } else {
                wrapper.eq(Trade::getCancelType, cancelType);
            }
        }

        // breachConfirmed 的筛选必须落在 SQL 里，否则"先分页再过滤"会让 total 与实际行数不一致。
        // 判据来自 credit_log（事实表），故先取已确认集合，再 IN / NOT IN。
        Set<Long> confirmedIds = null;
        if (cancelType != null && q.getBreachConfirmed() != null) {
            confirmedIds = creditService.confirmedBreachTradeIds();
            if (Boolean.TRUE.equals(q.getBreachConfirmed())) {
                if (confirmedIds.isEmpty()) {
                    return PageResult.empty(q.getPageNum(), q.getPageSize());
                }
                wrapper.in(Trade::getId, confirmedIds);
            } else if (!confirmedIds.isEmpty()) {
                wrapper.notIn(Trade::getId, confirmedIds);
            }
        }

        long total = tradeMapper.selectCount(wrapper);
        if (total == 0) {
            return PageResult.empty(q.getPageNum(), q.getPageSize());
        }
        long offset = (q.getPageNum() - 1) * q.getPageSize();
        List<Trade> list = tradeMapper.selectList(wrapper
                .orderByDesc(Trade::getCreateTime)
                .orderByDesc(Trade::getId)
                .last("LIMIT " + offset + ", " + q.getPageSize()));

        // 批量联查商品 / 用户，避免 N+1
        Set<Long> productIds = list.stream().map(Trade::getProductId).collect(Collectors.toSet());
        Set<Long> userIds = new HashSet<>();
        list.forEach(t -> {
            userIds.add(t.getBuyerId());
            userIds.add(t.getSellerId());
        });
        Map<Long, Product> productMap = productIds.isEmpty() ? Map.of()
                : productMapper.selectList(new LambdaQueryWrapper<Product>().in(Product::getId, productIds))
                .stream().collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));
        Map<Long, User> userMap = userMapper
                .selectList(new LambdaQueryWrapper<User>().in(User::getId, userIds))
                .stream().collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));

        // 页内若有违约交易，统一取一次"已确认集合"给每行打标（上一段已取过就复用）
        boolean anyBreach = list.stream().anyMatch(t -> t.getCancelType() == TradeCancelType.BREACH
                || t.getBreachBy() != null);
        if (anyBreach && confirmedIds == null) {
            confirmedIds = creditService.confirmedBreachTradeIds();
        }

        List<AdminTradeVO> vos = new ArrayList<>(list.size());
        for (Trade t : list) {
            vos.add(toAdminVO(t, productMap.get(t.getProductId()),
                    userMap.get(t.getBuyerId()), userMap.get(t.getSellerId()), confirmedIds));
        }
        return new PageResult<>(vos, total, q.getPageNum(), q.getPageSize());
    }

    @Override
    public TradeVO detail(Long tradeId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        return toVO(trade, userId);
    }

    // ------------------------------------------------------------------ 状态流转

    @Override
    @Transactional
    public TradeVO accept(Long tradeId) {
        Long userId = SecurityUtils.getCurrentUserId();
        // 2026-11-18 交易资格门槛：低信誉分卖家同样不能接受交易（发起侧已在 create 拦截买家）
        creditService.requireTradeEligible(userId, "接受交易");
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        requireSeller(trade, userId);
        requireStatus(trade, TradeStatus.PENDING);

        // 卖家确认：**确认即占用**（2026-11-18 迭代十一，spapy 任务书）——
        // 同事务把商品 ON_SALE → TRADING：从这一刻起商品退出公开市场，
        // 仅交易双方与管理员可见（其余人详情 404，隐私 by 404）。
        // 2026-11-18 起 accept 不再停留在 ACCEPTED（那一步只能由卖家再点一次"开始交易"，
        // 买家全程无操作可做，真实演示中暴露为体验缺陷）。
        // 守卫：商品必须仍在售。PENDING 期间商品公开，可能被卖家下架 / 管理员下架 /
        // （理论上不会）另一笔交易并发确认 —— 锁行后不是 ON_SALE 就 409，绝不静默覆盖状态。
        Product product = productMapper.selectByIdForUpdate(trade.getProductId());
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");          // 410
        }
        if (product.getStatus() != ProductStatus.ON_SALE) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品当前状态为「" + product.getStatus().getLabel() + "」，无法确认交易，"
                            + "可取消该交易后重新处理");                                              // 409
        }
        product.setStatus(ProductStatus.TRADING);
        productMapper.updateById(product);

        trade.setStatus(TradeStatus.TRADING);
        trade.setAcceptTime(LocalDateTime.now());
        tradeMapper.updateById(trade);
        return toVO(trade, userId);
    }

    @Override
    @Transactional
    public TradeVO complete(Long tradeId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        // 2026-11-18 二次决策（spapy 指令）：完成 = 收货方「确认收货」。
        // 2026-11-19 求购广场：收货方按商品类型推导 —— 出售 = 买家；求购 = 需求方（seller_id），
        // 因为求购是需求方付钱收货、供货方交付，让供货方点"确认收货"语义上是错的。
        if (!Objects.equals(receivingSideId(trade), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN,
                    "只有收货方可以确认收货（出售交易为买家，求购交易为需求方）");                     // 403
        }
        TradeStatus status = trade.getStatus();
        if (status != TradeStatus.TRADING && status != TradeStatus.ACCEPTED) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前交易状态为「" + status.getLabel() + "」，不能确认收货");                       // 409
        }
        // 2026-11-18 迭代十：确认收货前置 = 已支付（先付款后收货的电商习惯）。
        // 未支付的 TRADING 交易，买家侧看到的是「模拟支付」按钮而不是「确认收货」。
        if (trade.getPayStatus() != TradePayStatus.PAID) {
            throw new BusinessException(ResultCode.CONFLICT, "请先完成支付后再确认收货");          // 409
        }
        // ACCEPTED 是 2026-11-18 状态机简化前的存量数据（当时 accept 停在 ACCEPTED），
        // 商品在那条链路里同样已被置 TRADING，这里放行让存量交易也能正常走完。

        // 交易完成与"商品置 SOLD"必须同事务：否则会出现"交易已完成、商品还在售"的不一致（总指令第四十三条）
        Product product = lockProduct(trade.getProductId());
        if (!ProductStatus.isLegalTransition(product.getStatus(), ProductStatus.SOLD)) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品当前状态为「" + product.getStatus().getLabel() + "」，无法完成交易");          // 409
        }
        product.setStatus(ProductStatus.SOLD);
        productMapper.updateById(product);

        trade.setStatus(TradeStatus.COMPLETED);
        trade.setCompleteTime(LocalDateTime.now());
        tradeMapper.updateById(trade);
        // P14：完成同样改变信誉统计（completed_trades +1、total_trades）—— 契约 §8.12.5 的触发点之一，
        // 与状态变更同事务重算买卖双方（此前只挂了 cancel，complete 漏挂，2026-09-23 审计补上）
        creditService.recalculate(trade.getBuyerId());
        creditService.recalculate(trade.getSellerId());
        return toVO(trade, userId);
    }

    @Override
    @Transactional
    public TradeVO cancel(Long tradeId, TradeCancelRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        if (trade.getStatus().isFinished()) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前交易状态为「" + trade.getStatus().getLabel() + "」，不能取消");                  // 409
        }
        String reason = normalizeText(request == null ? null : request.getReason(), "取消原因");

        // ---- 违约申报（2026-11-18 L1）----
        // 携带 breachParty = 申报违约：只记录 cancel_type=BREACH 与违约方，**不在本接口扣分** ——
        // 违约判定权在管理员（POST /admin/transactions/{id}/breach），申报方无权直接触发信誉变更。
        // PENDING（卖家尚未确认）的取消不构成违约：对方没接过约定，谈不上放鸽子/反悔，直接 409 拒绝。
        TradeCancelType cancelType = TradeCancelType.MUTUAL;
        BreachParty breachBy = null;
        String breachReason = null;
        String breachPartyText = trimToNull(request == null ? null : request.getBreachParty());
        if (breachPartyText != null) {
            if (trade.getStatus() == TradeStatus.PENDING) {
                throw new BusinessException(ResultCode.CONFLICT,
                        "交易尚未被卖家确认，取消不构成违约申报；请去掉 breachParty 按普通取消处理");     // 409
            }
            breachBy = parseBreachParty(breachPartyText);
            requireNotSelfBreach(trade, userId, breachBy);
            cancelType = TradeCancelType.BREACH;
            breachReason = reason;
        }

        // 2026-11-18 迭代十一（确认即占用）：只有 ACCEPTED/TRADING 态的商品才被占用为 TRADING，
        // 取消后必须放回在售，否则商品会被一笔未成交的交易永久锁死。
        // PENDING 态取消时商品本就 ON_SALE（发起不改状态），isLegalTransition 对同状态返回 false → 自然 no-op。
        // 若商品已被卖家下架（OFF_SHELF），isLegalTransition 不成立 → 保持原状，不阻断取消本身。
        // （违约场景口径一致：卖家违约「成交后反悔/货不对板」商品回 ON_SALE 可再次交易；
        //   买家违约「放鸽子/到手刀」商品同样回 ON_SALE —— 都由这里统一回退，无需分支。）
        Product product = productMapper.selectByIdForUpdate(trade.getProductId());
        if (product != null && ProductStatus.isLegalTransition(product.getStatus(), ProductStatus.ON_SALE)) {
            product.setStatus(ProductStatus.ON_SALE);
            productMapper.updateById(product);
        }

        trade.setStatus(TradeStatus.CANCELLED);
        trade.setCancelTime(LocalDateTime.now());
        trade.setCancelReason(reason);
        trade.setCancelType(cancelType);
        trade.setBreachBy(breachBy);
        trade.setBreachReason(breachReason);
        // 2026-11-18 迭代十：已付款的交易被取消 → 模拟退款（PAID → REFUNDED）。
        // 没有真实资金流，但口径与真实支付对齐：钱退回去了就不是"已支付"。
        if (trade.getPayStatus() == TradePayStatus.PAID) {
            trade.setPayStatus(TradePayStatus.REFUNDED);
        }
        tradeMapper.updateById(trade);

        // P14：取消同样改变信誉统计（取消次数 +1、累计交易数不含取消 → 需重算）
        creditService.recalculate(trade.getBuyerId());
        creditService.recalculate(trade.getSellerId());
        return toVO(trade, userId);
    }

    // ------------------------------------------------------------------ 售后违约申报（2026-11-19 新增）

    /**
     * 售后违约申报（契约 §8.10.10）—— 交易<b>完成后</b>的违约入口。
     *
     * <p><b>为什么需要它</b>：取消违约（§8.10.9）只能发生在交易进行中；买家支付并确认收货后交易进入
     * COMPLETED 终态，此前再无任何违约入口 —— "货不对板 / 虚假发货 / 到手刀"完全无路可走。
     * 本方法补上这段链路：申报只写 {@code breach_by / breach_reason}（与取消违约落同一组字段），
     * <b>不改交易状态、不动商品（商品已是 SOLD）、不扣分</b>；
     * 管理员在违约工作台看到后用同一个 {@link #confirmBreach} 确认扣分 —— 两条申报路径一个出口，判定口径不分裂。
     *
     * <p><b>校验</b>：仅交易参与方（403）；仅 COMPLETED（进行中的违约走取消申报，409）；
     * 违约方必填且合法（400）；情况说明必填（400，售后判定必须留证据）；
     * 已申报过（breach_by 非空）409 —— 管理员驳回后字段被清空，可重新申报。
     */
    @Override
    @Transactional
    public TradeVO declareAfterSale(Long tradeId, com.campus.market.dto.TradeAfterSaleRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        if (trade.getStatus() != TradeStatus.COMPLETED) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前交易状态为「" + trade.getStatus().getLabel() + "」，只有已完成的交易才能申请售后"
                            + "（进行中的交易请在取消时申报违约）");                                       // 409
        }
        if (trade.getBreachBy() != null) {
            throw new BusinessException(ResultCode.CONFLICT, "该交易已申报过违约，请等待管理员处理");  // 409
        }
        String breachPartyText = trimToNull(request == null ? null : request.getBreachParty());
        if (breachPartyText == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "违约方不能为空");                    // 400
        }
        BreachParty breachBy = parseBreachParty(breachPartyText);
        // 2026-11-19（spapy 截图反馈）：违约申报是"举报对方违约"的申诉，举报对象不能是自己 ——
        // 售后场景申报自己违约在业务上不成立（自己的货自己不满意？），一律 400 拦下。
        requireNotSelfBreach(trade, userId, breachBy);
        String reason = trimToNull(request == null ? null : request.getReason());
        if (reason == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "情况说明不能为空（售后申报必须说明违约情形）"); // 400
        }
        reason = normalizeText(reason, "情况说明");

        trade.setBreachBy(breachBy);
        trade.setBreachReason(reason);
        tradeMapper.updateById(trade);
        return toVO(trade, userId);
    }

    // ------------------------------------------------------------------ 违约确认（仅管理员）

    /**
     * 管理员确认交易违约（2026-11-18 L1）。
     *
     * <p><b>职责边界</b>：申报（cancel 带 breachParty）只是记录，扣分的唯一入口在这里；
     * 违约方以申报记录（trade.breach_by）为准，管理员本接口不做改判（L1 范围）。
     * 前置：交易已取消且 cancel_type=BREACH；同一交易只允许判定一次 ——
     * {@code CreditService#applyTransactionBreach} 内部先查 credit_log，
     * DB 唯一键 uk_credit_log_ref 兕住并发窗口，重复判定 409。
     */
    @Override
    @Transactional
    public AdminBreachVO confirmBreach(Long tradeId) {
        Trade trade = requireExisting(tradeId);
        // 2026-11-19 放宽：两类交易可确认违约 ——
        // ① CANCELLED + cancel_type=BREACH（交易进行中取消时申报，§8.10.9 原链路）；
        // ② COMPLETED + breach_by 非空（售后申报，§8.10.10：买家付款确认收货后发现货不对板等）。
        // 共同前提 = breach_by 非空（申报过）且尚未确认（credit_log 无记录，由 applyTransactionBreach 内部兜底）。
        TradeCancelType cancelType = trade.getCancelType() == null ? TradeCancelType.MUTUAL : trade.getCancelType();
        boolean cancelBreach = trade.getStatus() == TradeStatus.CANCELLED && cancelType == TradeCancelType.BREACH;
        boolean afterSaleBreach = trade.getStatus() == TradeStatus.COMPLETED && trade.getBreachBy() != null;
        if (!cancelBreach && !afterSaleBreach) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前交易状态为「" + trade.getStatus().getLabel() + "」，"
                            + "只有「已取消且申报违约」或「已完成且申报售后违约」的交易才能确认违约");    // 409
        }
        if (trade.getBreachBy() == null) {
            throw new BusinessException(ResultCode.CONFLICT, "该交易未申报违约（或为协商取消），无需确认违约");   // 409
        }

        Long breachedUserId = trade.getBreachBy() == BreachParty.BUYER ? trade.getBuyerId() : trade.getSellerId();
        UserCredit credit = creditService.applyTransactionBreach(trade.getId(), breachedUserId);

        User breachedUser = userMapper.selectById(breachedUserId);
        AdminBreachVO vo = new AdminBreachVO();
        vo.setTradeId(trade.getId());
        vo.setTradeNo(trade.getTradeNo());
        vo.setCancelType(cancelType.name());
        vo.setBreachBy(trade.getBreachBy().name());
        vo.setBreachByLabel(trade.getBreachBy().getLabel());
        vo.setBreachedUserId(breachedUserId);
        vo.setBreachedNickname(breachedUser == null ? null : breachedUser.getNickname());
        vo.setDeduction(breachDeduction);
        vo.setCreditScoreAfter(credit == null ? null : credit.getCreditScore());
        return vo;
    }

    /**
     * 管理员驳回违约申报（2026-11-19 新增）—— 误报出队。
     *
     * <p><b>为什么必须"清字段"而不是加"驳回状态"</b>：待处理队列的口径是"申报过且未确认"
     * （cancel_type=BREACH 或 breach_by 非空，且 credit_log 无 TRANSACTION_BREACH）。
     * 若只加一个驳回标记而不动申报字段，被驳回的交易会永远留在队列里。
     * 清空 {@code breach_by / breach_reason} 即"恢复未申报态"；取消违约（cancel_type=BREACH）
     * 同时置回 MUTUAL，语义 = 管理员判定这是协商/正常取消而非违约。驳回后当事人可重新申报。
     */
    @Override
    @Transactional
    public void rejectBreachDeclaration(Long tradeId) {
        Trade trade = requireExisting(tradeId);
        if (trade.getBreachBy() == null) {
            throw new BusinessException(ResultCode.CONFLICT, "该交易未申报违约，无需驳回");          // 409
        }
        Set<Long> confirmed = creditService.confirmedBreachTradeIds();
        if (confirmed.contains(tradeId)) {
            throw new BusinessException(ResultCode.CONFLICT, "该违约已确认扣分，不可驳回");           // 409
        }
        if (trade.getCancelType() == TradeCancelType.BREACH) {
            trade.setCancelType(TradeCancelType.MUTUAL);
        }
        // 注意：不能用 updateById —— MyBatis-Plus 默认策略忽略 null 字段，breach_by/breach_reason 清不掉；
        // 必须用 UpdateWrapper 显式 set null（驳回的语义就是"恢复未申报态"）。
        LambdaUpdateWrapper<Trade> uw = new LambdaUpdateWrapper<Trade>()
                .eq(Trade::getId, tradeId)
                .set(Trade::getBreachBy, null)
                .set(Trade::getBreachReason, null);
        if (trade.getCancelType() == TradeCancelType.MUTUAL) {
            uw.set(Trade::getCancelType, TradeCancelType.MUTUAL);
        }
        tradeMapper.update(null, uw);
    }

    // ------------------------------------------------------------------ 证据补充与沟通记录（2026-11-20）

    @Override
    @Transactional
    public TradeEvidenceVO addEvidence(Long tradeId, EvidenceCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        // 只有"已申报、待判定"的阶段才需要补证据 —— 没申报谈不上证据，确认后再补意义也不大
        if (trade.getBreachBy() == null) {
            throw new BusinessException(ResultCode.CONFLICT, "该交易尚未申报违约，暂无需补充证据");   // 409
        }

        String content = request == null ? null : trimToNull(request.getContent());
        if (content == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "证据说明不能为空");                  // 400
        }
        if (content.length() > 500) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "证据说明不能超过 500 字");           // 400
        }
        List<String> images = request.getImages() == null ? Collections.emptyList() : request.getImages();
        if (images.size() > TradeEvidence.MAX_IMAGES) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "证据图片最多 " + TradeEvidence.MAX_IMAGES + " 张");
        }

        // 防刷：同一人对同一交易最多 5 条（不设 DB 唯一键的原因见 TradeEvidence 类注释）
        Long mine = tradeEvidenceMapper.selectCount(new LambdaQueryWrapper<TradeEvidence>()
                .eq(TradeEvidence::getTradeId, tradeId)
                .eq(TradeEvidence::getUserId, userId));
        if (mine != null && mine >= TradeEvidence.MAX_PER_USER_PER_TRADE) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "每方最多补充 " + TradeEvidence.MAX_PER_USER_PER_TRADE + " 条证据，如还有材料请在说明里合并提交");
        }

        TradeEvidence evidence = new TradeEvidence();
        evidence.setTradeId(tradeId);
        evidence.setUserId(userId);
        evidence.setContent(content);
        if (!images.isEmpty()) {
            try {
                evidence.setImages(objectMapper.writeValueAsString(images));
            } catch (Exception e) {
                // 图片序列化失败不该挡住文字证据 —— 降级为纯文字并记日志
                log.warn("[evidence] 证据图片序列化失败，降级为纯文字：trade={} user={}", tradeId, userId, e);
            }
        }
        tradeEvidenceMapper.insert(evidence);
        log.info("[evidence] 交易 {} 新增违约证据（{} 张图），提交人 {}", tradeId, images.size(), userId);
        return toEvidenceVO(evidence, trade);
    }

    @Override
    public List<TradeEvidenceVO> listEvidenceForCurrentUser(Long tradeId) {
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, SecurityUtils.getCurrentUserId());
        return listEvidenceVOs(tradeId);
    }

    @Override
    public List<TradeEvidenceVO> listEvidenceAsAdmin(Long tradeId) {
        requireExisting(tradeId);   // 410：交易不存在
        return listEvidenceVOs(tradeId);
    }

    @Override
    public List<MessageVO> adminListMessages(Long tradeId) {
        Trade trade = requireExisting(tradeId);
        // 交易由会话发起，但 trade 不落 conversation_id —— 用 (productId, buyerId, sellerId) 三元组定位
        Conversation conv = conversationMapper.selectOne(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getProductId, trade.getProductId())
                .eq(Conversation::getBuyerId, trade.getBuyerId())
                .eq(Conversation::getSellerId, trade.getSellerId())
                .last("LIMIT 1"));
        if (conv == null) {
            // 兜底：历史数据没有会话（或已被删）。管理员需要的是"能继续判定"，返回空列表而不是 410 卡死流程
            return Collections.emptyList();
        }
        List<Message> messages = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conv.getId())
                .orderByAsc(Message::getCreateTime)
                // 管理员判定用不到全部历史，200 条封顶足够还原事件经过
                .last("LIMIT 200"));
        return messages.stream().map(MessageVO::from).collect(Collectors.toList());
    }

    /** 证据列表公共尾巴：按时间正序 + 批量取昵称（避免 N+1），组装 VO */
    private List<TradeEvidenceVO> listEvidenceVOs(Long tradeId) {
        List<TradeEvidence> rows = tradeEvidenceMapper.selectList(new LambdaQueryWrapper<TradeEvidence>()
                .eq(TradeEvidence::getTradeId, tradeId)
                .orderByAsc(TradeEvidence::getCreateTime));
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        Trade trade = tradeMapper.selectById(tradeId);
        Set<Long> userIds = rows.stream().map(TradeEvidence::getUserId).collect(Collectors.toSet());
        Map<Long, User> userMap = userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        List<TradeEvidenceVO> vos = new ArrayList<>(rows.size());
        for (TradeEvidence row : rows) {
            vos.add(toEvidenceVO(row, trade, userMap.get(row.getUserId())));
        }
        return vos;
    }

    /** 组装单条证据 VO（user 为 null 时昵称/角色降级为"未知"，不让一条脏数据挡整个列表） */
    private TradeEvidenceVO toEvidenceVO(TradeEvidence evidence, Trade trade, User user) {
        String role = user == null ? null
                : user.getId().equals(trade.getBuyerId()) ? "BUYER"
                : user.getId().equals(trade.getSellerId()) ? "SELLER" : null;
        String roleLabel = "BUYER".equals(role) ? "买家" : "SELLER".equals(role) ? "卖家" : "未知";
        List<String> images = parseImages(evidence.getImages());
        return TradeEvidenceVO.from(evidence,
                user == null ? "未知用户" : user.getNickname(),
                role, roleLabel, images);
    }

    private TradeEvidenceVO toEvidenceVO(TradeEvidence evidence, Trade trade) {
        return toEvidenceVO(evidence, trade, userMapper.selectById(evidence.getUserId()));
    }

    /** 证据图片 JSON → List；解析失败按无图处理（文字证据仍然有效），不抛异常 */
    private List<String> parseImages(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            log.warn("[evidence] 证据图片 JSON 解析失败，按无图处理：{}", json, e);
            return Collections.emptyList();
        }
    }

    // ------------------------------------------------------------------ 可见性辅助

    /**
     * 模拟支付（2026-11-18 迭代十）—— 买家在 TRADING（存量 ACCEPTED）阶段付款。
     *
     * <p><b>口径</b>：仅买家；仅 {@code TRADING/ACCEPTED} 且 {@code pay_status = UNPAID} 可付；
     * 金额 = 成交价快照（后端推导）；写 {@code pay_status=PAID / pay_method / pay_no / pay_time}，
     * <b>交易状态机不变</b>（支付是正交维度）。已付款交易被取消时由 {@link #cancel} 模拟退款。
     *
     * <p><b>防重复支付</b>：带 {@code pay_status='UNPAID'} 条件的条件更新 ——
     * 并发下谁抢到谁生效，后到的请求 rows=0 → 409，不靠"先查后写"（有竞态窗口）。
     */
    @Override
    @Transactional
    public TradeVO pay(Long tradeId, TradePayRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        // 2026-11-19 求购广场：付款方按商品类型推导 —— 出售 = 买家；求购 = 需求方。
        // 求购场景里钱是从需求方流向供货方，若仍要求 buyer（供货方）付款，
        // 演示时会变成"供货方付钱给需求方"，与业务完全相反。
        if (!Objects.equals(payingSideId(trade), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN,
                    "只有付款方可以支付（出售交易为买家，求购交易为需求方）");                        // 403
        }
        TradeStatus status = trade.getStatus();
        if (status != TradeStatus.TRADING && status != TradeStatus.ACCEPTED) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前交易状态为「" + status.getLabel() + "」，不能支付");                          // 409
        }
        TradePayStatus payStatus = trade.getPayStatus() == null ? TradePayStatus.UNPAID : trade.getPayStatus();
        if (payStatus != TradePayStatus.UNPAID) {
            throw new BusinessException(ResultCode.CONFLICT,
                    payStatus == TradePayStatus.PAID ? "该交易已支付，请勿重复支付" : "该交易已退款，无需再支付");
        }
        String method = normalizePayMethod(request);

        // 生成模拟支付单号（PAY + 时间戳 + 3 位随机），生成前回查唯一性（与 tradeNo 同套路）
        String payNo = nextPayNo();
        LocalDateTime now = LocalDateTime.now();

        // 条件更新防并发重复支付：抢不到 UNPAID 行的请求直接 409
        int rows = tradeMapper.update(null, new LambdaUpdateWrapper<Trade>()
                .eq(Trade::getId, tradeId)
                .eq(Trade::getPayStatus, TradePayStatus.UNPAID)
                .set(Trade::getPayStatus, TradePayStatus.PAID)
                .set(Trade::getPayMethod, method)
                .set(Trade::getPayNo, payNo)
                .set(Trade::getPayTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.CONFLICT, "该交易已支付，请勿重复支付");         // 409
        }

        // 实体同步刷新（供 toVO 回显）
        trade.setPayStatus(TradePayStatus.PAID);
        trade.setPayMethod(method);
        trade.setPayNo(payNo);
        trade.setPayTime(now);
        log.info("[trade-pay] 交易 {} 模拟支付成功：payNo={} method={} amount={}",
                trade.getTradeNo(), payNo, method, trade.getPrice());
        return toVO(trade, userId);
    }

    /** 校验并归一支付方式（非法渠道 400，绝不静默映射成默认渠道） */
    private String normalizePayMethod(TradePayRequest request) {
        if (request == null || request.getPayMethod() == null || request.getPayMethod().isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "支付方式不能为空");
        }
        String method = request.getPayMethod().trim().toUpperCase();
        if (!TradePayRequest.LEGAL_METHODS.contains(method)) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "支付方式不合法（仅支持 WECHAT / ALIPAY / CAMPUS_CARD）");
        }
        return method;
    }

    /** 模拟支付单号：PAY + 时间戳 + 3 位随机（与 {@link #nextTradeNo} 同套路，生成前回查唯一性） */
    private String nextPayNo() {
        for (int i = 0; i < 5; i++) {
            String no = "PAY" + TRADE_NO_FORMAT.format(LocalDateTime.now())
                    + String.format("%03d", ThreadLocalRandom.current().nextInt(1000));
            Long exists = tradeMapper.selectCount(new LambdaQueryWrapper<Trade>().eq(Trade::getPayNo, no));
            if (exists == null || exists == 0) {
                return no;
            }
        }
        throw new BusinessException(ResultCode.ERROR, "支付单号生成失败，请重试");
    }

    // ------------------------------------------------------------------ 可见性辅助

    @Override
    public boolean isParticipantOfActiveTrade(Long productId, Long userId) {
        if (productId == null || userId == null) {
            return false;
        }
        return tradeMapper.selectCount(new LambdaQueryWrapper<Trade>()
                .eq(Trade::getProductId, productId)
                .in(Trade::getStatus, ACTIVE_STATUSES)
                .and(w -> w.eq(Trade::getBuyerId, userId).or().eq(Trade::getSellerId, userId))) > 0;
    }

    // ------------------------------------------------------------------ 私有辅助

    /**
     * 本笔交易的<b>付款方</b> —— 出售场景是买家，求购场景是需求方。
     *
     * <p><b>为什么必须按类型推导</b>（2026-11-19 求购/需求广场）：
     * 求购链路里"发起会话并发起交易"的一方是供货方（落在 {@code buyer_id}），
     * 而钱是从需求方（{@code seller_id}）付给供货方的。若沿用"买家付款"，
     * 实际演示会变成供货方倒付钱给需求方 —— 业务语义完全相反。
     *
     * <p>商品被逻辑删除时（理论上不会发生在交易存续期）按 SALE 兜底，
     * 保证存量交易的行为与加字段之前完全一致。
     */
    private Long payingSideId(Trade trade) {
        return isWant(trade) ? trade.getSellerId() : trade.getBuyerId();
    }

    /**
     * 本笔交易的<b>收货方</b>（= 确认完成 / 评价入口的那一方）—— 出售场景是买家，求购场景是需求方。
     *
     * <p>与 {@link #payingSideId} 同一口径：谁付钱谁收货，因此两者是同一侧，
     * 但仍然分开命名 —— 将来若出现"代付"或"平台担保"再各自演进时不必再拆。
     */
    private Long receivingSideId(Trade trade) {
        return isWant(trade) ? trade.getSellerId() : trade.getBuyerId();
    }

    /** 该交易挂在求购帖上吗？（按商品类型判定；商品缺失时按出售处理） */
    private boolean isWant(Trade trade) {
        Product product = productMapper.selectById(trade.getProductId());
        return product != null && ProductType.defaultIfNull(product.getProductType()) == ProductType.WANT;
    }

    /**
     * 拼装「我的交易」查询条件。
     *
     * <p>{@code role} 与 {@code status} 是**两个可叠加的维度**（契约 §8.10.3）：前者决定"我以哪个身份参与"，
     * 后者决定"交易处在哪个阶段"。两者同时传时条件取交集。
     *
     * <p><b>P12 变更</b>：{@code status} 由单值 {@code .eq} 扩为多值 {@code .in}（见 {@link #parseStatuses}），
     * 以支持「我的交易」页的「进行中」聚合档；单值语义不变。
     */
    private LambdaQueryWrapper<Trade> buildWrapper(Long userId, TradeQuery q) {
        LambdaQueryWrapper<Trade> wrapper = new LambdaQueryWrapper<>();
        String role = trimToNull(q.getRole());
        if (role == null) {
            // 默认双向：我是买家 或 我是卖家。这条"我的"底线恒成立，前端无法通过参数越界
            wrapper.and(w -> w.eq(Trade::getBuyerId, userId).or().eq(Trade::getSellerId, userId));
        } else if (ROLE_INITIATED.equalsIgnoreCase(role)) {
            wrapper.eq(Trade::getBuyerId, userId);
        } else if (ROLE_RECEIVED.equalsIgnoreCase(role)) {
            wrapper.eq(Trade::getSellerId, userId);
        } else {
            throw new BusinessException(ResultCode.PARAM_ERROR, "role 只能是 initiated 或 received");
        }
        String status = trimToNull(q.getStatus());
        if (status != null) {
            List<TradeStatus> statuses = parseStatuses(status);
            // 切分后没有任何有效值（如只传了 ","）→ 不施加状态条件，等同于不传
            if (!statuses.isEmpty()) {
                wrapper.in(Trade::getStatus, statuses);
            }
        }
        if (q.getProductId() != null) {
            wrapper.eq(Trade::getProductId, q.getProductId());
        }
        return wrapper;
    }

    private long countActiveTrades(Long productId) {
        return tradeMapper.selectCount(new LambdaQueryWrapper<Trade>()
                .eq(Trade::getProductId, productId)
                .in(Trade::getStatus, ACTIVE_STATUSES));
    }

    private Trade requireExisting(Long tradeId) {
        Trade trade = tradeId == null ? null : tradeMapper.selectById(tradeId);
        if (trade == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "交易不存在或已被删除");              // 410
        }
        return trade;
    }

    /** 加行锁读商品（须在事务内调用）；商品不存在 / 已删除 → 410 */
    private Product lockProduct(Long productId) {
        Product product = productMapper.selectByIdForUpdate(productId);
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");              // 410
        }
        return product;
    }

    private void requireParticipant(Trade trade, Long userId) {
        if (!Objects.equals(trade.getBuyerId(), userId) && !Objects.equals(trade.getSellerId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权访问该交易");                         // 403
        }
    }

    /**
     * 仅卖家。
     *
     * <p>这里<b>刻意不走 {@code SecurityUtils.requireOwner}</b>：那个工具对管理员天然放行，
     * 而 P11 未开放"管理员管理交易"（§8.10.1 注）。等后台交易管理立项（P12/P15）时再按需放开，
     * 现在放开等于悄悄扩大管理员权限面。
     */
    private void requireSeller(Trade trade, Long userId) {
        if (!Objects.equals(trade.getSellerId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有卖家可以执行该操作");                 // 403
        }
    }

    private void requireStatus(Trade trade, TradeStatus expected) {
        if (trade.getStatus() != expected) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "当前交易状态为「" + trade.getStatus().getLabel() + "」，不能执行该操作");              // 409
        }
    }

    /**
     * 生成交易编号：{@code T} + {@code yyyyMMddHHmmssSSS}(17) + 3 位随机 = 21 字符（列宽 32）。
     *
     * <p>唯一性靠"时间戳(含毫秒) + 随机"的熵，再回查一次兜底；极小概率碰撞则重试。
     * <b>不能用"撞唯一键就重试"的写法</b>：唯一键冲突发生在事务内，会让整个事务进入 rollback-only，
     * 后面的重试也会一起失败。所以这里在插入前把编号查干净。
     */
    private String nextTradeNo() {
        for (int i = 0; i < 5; i++) {
            String no = "T" + TRADE_NO_FORMAT.format(LocalDateTime.now())
                    + String.format("%03d", ThreadLocalRandom.current().nextInt(1000));
            Long exists = tradeMapper.selectCount(new LambdaQueryWrapper<Trade>().eq(Trade::getTradeNo, no));
            if (exists == null || exists == 0) {
                return no;
            }
        }
        throw new BusinessException(ResultCode.ERROR, "交易编号生成失败，请重试");
    }

    /**
     * 解析 {@code status} 参数（P12 起支持多值，契约 §8.10.3）。
     *
     * <p>规则：
     * <ul>
     *   <li>按逗号切分，<b>空白段忽略</b>（{@code "TRADING,"} 与 {@code "TRADING"} 等价）；</li>
     *   <li>去重，避免 {@code IN (TRADING, TRADING)} 这种冗余 SQL；</li>
     *   <li><b>任一值非法即 400</b>（{@link #parseStatus} 抛 {@code PARAM_ERROR}）——
     *       刻意**不**做"跳过非法值、用剩下的继续查"的静默降级：那会让前端把拼错的枚举名
     *       当成"这个档位刚好没数据"，把配置错误伪装成正常空结果。</li>
     * </ul>
     */
    private List<TradeStatus> parseStatuses(String text) {
        List<TradeStatus> statuses = new ArrayList<>();
        for (String part : text.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            TradeStatus parsed = parseStatus(token);
            if (!statuses.contains(parsed)) {
                statuses.add(parsed);
            }
        }
        return statuses;
    }

    private TradeStatus parseStatus(String text) {
        for (TradeStatus status : TradeStatus.values()) {
            if (status.name().equalsIgnoreCase(text)) {
                return status;
            }
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "status 不是合法的交易状态");
    }

    /**
     * 校验并归一违约方申报（非法值 400，不静默映射）：仅 BUYER / SELLER（不区分大小写）。
     */
    private BreachParty parseBreachParty(String text) {
        for (BreachParty party : BreachParty.values()) {
            if (party.name().equalsIgnoreCase(text)) {
                return party;
            }
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "breachParty 只能是 BUYER 或 SELLER");
    }

    /**
     * 违约申报的当事人校验（2026-11-19，spapy 截图反馈）：**申报方不能申报自己违约**。
     *
     * <p>违约申报 / 售后申报的本质是"举报对方违约"的申诉，交给管理员裁决 ——
     * 举报对象是自己业务上不成立（自己有错应该走普通取消，而不是给管理员递"扣我自己分"的申报单）。
     * 违约方恒为交易的**另一方**：申报方是买家则只能报卖家，反之亦然（400，不静默纠正）。</p>
     */
    private void requireNotSelfBreach(Trade trade, Long declarerId, BreachParty breachBy) {
        BreachParty declarerSide = Objects.equals(trade.getBuyerId(), declarerId)
                ? BreachParty.BUYER : BreachParty.SELLER;
        if (breachBy == declarerSide) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "不能申报自己为违约方：违约申报是针对对方违约行为的申诉；"
                            + "如需主动结束交易请走普通取消（不申报违约）");
        }
    }

    /**
     * 校验取消类型筛选值（非法值 400，不静默映射）：仅 MUTUAL / BREACH（不区分大小写）。
     */
    private TradeCancelType parseCancelType(String text) {
        for (TradeCancelType type : TradeCancelType.values()) {
            if (type.name().equalsIgnoreCase(text)) {
                return type;
            }
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "cancelType 只能是 MUTUAL 或 BREACH");
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }

    private String normalizeText(String raw, String label) {
        String text = trimToNull(raw);
        if (text != null && text.length() > TEXT_MAX) {
            throw new BusinessException(ResultCode.PARAM_ERROR, label + "过长（最多 " + TEXT_MAX + " 字）");
        }
        return text;
    }

    // ------------------------------------------------------------------ VO 组装

    /**
     * 批量取回指定交易的"评价人集合"。
     * <p>一次查询（{@code trade_id IN (...)}）覆盖整页交易，供 {@code toVO} 推导
     * {@code canReview} / {@code reviewedByMe} / {@code reviewedByPeer}，避免 N+1。
     */
    private Map<Long, Set<Long>> loadReviewReviewerIds(Set<Long> tradeIds) {
        Map<Long, Set<Long>> map = new HashMap<>();
        if (tradeIds == null || tradeIds.isEmpty()) {
            return map;
        }
        List<Review> reviews = reviewMapper.selectList(
                new LambdaQueryWrapper<Review>().in(Review::getTradeId, tradeIds));
        for (Review r : reviews) {
            map.computeIfAbsent(r.getTradeId(), k -> new HashSet<>()).add(r.getReviewerId());
        }
        return map;
    }

    private TradeVO toVO(Trade trade, Long userId) {
        Product product = productMapper.selectById(trade.getProductId());
        User buyer = userMapper.selectById(trade.getBuyerId());
        User seller = userMapper.selectById(trade.getSellerId());
        // P13：评价标记需按"当前用户 + review 表"推导，detail 单笔查询也走同一加载方法
        Map<Long, Set<Long>> reviewMap = loadReviewReviewerIds(Collections.singleton(trade.getId()));
        // 会话按 (商品, 买家, 卖家) 三元组唯一定位（唯一约束兜底），单笔查询直接 selectOne
        Conversation conv = conversationMapper.selectOne(new LambdaQueryWrapper<Conversation>()
                .eq(Conversation::getProductId, trade.getProductId())
                .eq(Conversation::getBuyerId, trade.getBuyerId())
                .eq(Conversation::getSellerId, trade.getSellerId())
                .last("LIMIT 1"));
        Map<String, Long> convMap = new HashMap<>();
        if (conv != null) {
            convMap.put(conversationKey(trade.getProductId(), trade.getBuyerId(), trade.getSellerId()), conv.getId());
        }
        return toVO(trade, userId, product, buyer, seller, reviewMap, convMap);
    }

    /**
     * 组装管理员视角的交易行（2026-11-18）。
     *
     * <p>与 {@link #toVO} 的差别：不推导 role / can*，只给事实 —— 管理员既不是买家也不是卖家。
     * {@code breachConfirmed} 来自 credit_log（已确认才有扣分记录）。
     */
    private AdminTradeVO toAdminVO(Trade trade, Product product, User buyer, User seller,
                                   Set<Long> confirmedIds) {
        AdminTradeVO vo = new AdminTradeVO();
        vo.setId(trade.getId());
        vo.setTradeNo(trade.getTradeNo());
        vo.setProductId(trade.getProductId());
        vo.setProductTitle(product == null ? null : product.getTitle());
        vo.setPrice(trade.getPrice());
        vo.setStatus(trade.getStatus().name());
        vo.setStatusLabel(trade.getStatus().getLabel());

        vo.setBuyerId(trade.getBuyerId());
        vo.setBuyerNickname(buyer == null ? null : buyer.getNickname());
        vo.setSellerId(trade.getSellerId());
        vo.setSellerNickname(seller == null ? null : seller.getNickname());

        // 2026-11-19：售后申报（COMPLETED + breach_by 非空）在管理端统一按 BREACH 类型下发，
        // 前端用 status 区分展示"取消违约 / 售后申报"；cancel_type 本身的 NULL↔MUTUAL 历史口径不动。
        TradeCancelType cancelType = trade.getCancelType();
        if (cancelType == null) {
            cancelType = trade.getBreachBy() == null ? TradeCancelType.MUTUAL : TradeCancelType.BREACH;
        }
        vo.setCancelType(cancelType.name());
        vo.setCancelTypeLabel(cancelType.getLabel());

        BreachParty breachBy = trade.getBreachBy();
        vo.setBreachBy(breachBy == null ? null : breachBy.name());
        vo.setBreachByLabel(breachBy == null ? null : breachBy.getLabel());
        if (breachBy != null) {
            Long breachedUserId = breachBy == BreachParty.BUYER ? trade.getBuyerId() : trade.getSellerId();
            User breached = breachBy == BreachParty.BUYER ? buyer : seller;
            vo.setBreachedUserId(breachedUserId);
            vo.setBreachedNickname(breached == null ? null : breached.getNickname());
        }
        vo.setBreachReason(trade.getBreachReason());
        vo.setCancelReason(trade.getCancelReason());
        vo.setCancelTime(trade.getCancelTime());
        vo.setCreateTime(trade.getCreateTime());
        vo.setUpdateTime(trade.getUpdateTime());

        boolean confirmed = cancelType == TradeCancelType.BREACH
                && confirmedIds != null && confirmedIds.contains(trade.getId());
        vo.setBreachConfirmed(confirmed);
        // 只有"待处理的违约申报"才回显将扣多少分；已处理的看 credit_log 的实际 delta 更准
        vo.setDeduction(cancelType == TradeCancelType.BREACH && !confirmed ? breachDeduction : null);
        return vo;
    }

    /**
     * 组装 VO。<b>{@code role} / {@code peer*} / {@code can*} 全部按"当前登录用户视角"推导</b>，
     * 前端只展示、不自行判断 —— 见 {@link TradeVO} 类注释的两条原则。
     */
    /**
     * 批量取回每笔交易对应的会话 id（2026-11-18，供前端「进入沟通」入口）。
     *
     * <p>交易由会话发起（create 必带 conversationId），但 trade 表不落 conversation_id ——
     * 买卖双方与商品三元组即可唯一定位会话（conversation 有 (product_id, buyer_id, seller_id) 唯一约束）。
     * 一次查询（{@code product_id IN (...)}）覆盖整页，内存按三元组 key 匹配，避免 N+1；
     * 同一商品其他买家的会话行会被 key 过滤掉，不会串。
     */
    private Map<String, Long> loadConversationIds(List<Trade> trades) {
        Map<String, Long> map = new HashMap<>();
        if (trades == null || trades.isEmpty()) {
            return map;
        }
        Set<Long> productIds = trades.stream().map(Trade::getProductId).collect(Collectors.toSet());
        List<Conversation> convs = conversationMapper.selectList(
                new LambdaQueryWrapper<Conversation>().in(Conversation::getProductId, productIds));
        for (Conversation c : convs) {
            map.put(conversationKey(c.getProductId(), c.getBuyerId(), c.getSellerId()), c.getId());
        }
        return map;
    }

    private String conversationKey(Long productId, Long buyerId, Long sellerId) {
        return productId + ":" + buyerId + ":" + sellerId;
    }

    private TradeVO toVO(Trade trade, Long userId, Product product, User buyer, User seller,
                         Map<Long, Set<Long>> reviewMap, Map<String, Long> convMap) {
        boolean asBuyer = Objects.equals(trade.getBuyerId(), userId);
        boolean asSeller = Objects.equals(trade.getSellerId(), userId);
        Long peerId = asBuyer ? trade.getSellerId() : trade.getBuyerId();
        User peer = asBuyer ? seller : buyer;
        TradeStatus status = trade.getStatus();

        // 2026-11-19 求购广场：类型决定 buyer/seller 的角色名与"谁付款/谁收货"。
        // product 为 null（已删除等极端情况）时按 SALE 兜底，存量交易行为不变。
        ProductType type = ProductType.defaultIfNull(product == null ? null : product.getProductType());
        Long payingSideId = type == ProductType.WANT ? trade.getSellerId() : trade.getBuyerId();
        boolean asPayingSide = Objects.equals(payingSideId, userId);

        TradeVO vo = new TradeVO();
        vo.setId(trade.getId());
        vo.setTradeNo(trade.getTradeNo());
        vo.setProductId(trade.getProductId());
        vo.setProductTitle(product == null ? null : product.getTitle());
        vo.setProductCover(product == null ? null : product.getCoverImage());
        vo.setProductType(type.name());
        vo.setProductTypeLabel(type.getLabel());
        // 角色名由后端下发（出售=买家/卖家，求购=供货方/需求方），前端只展示不判断
        vo.setMyRoleLabel(asBuyer ? type.buyerRoleLabel() : (asSeller ? type.sellerRoleLabel() : null));
        vo.setPeerRoleLabel(asBuyer ? type.sellerRoleLabel() : type.buyerRoleLabel());
        vo.setBuyerId(trade.getBuyerId());
        vo.setSellerId(trade.getSellerId());
        vo.setBuyerNickname(buyer == null ? null : buyer.getNickname());
        vo.setSellerNickname(seller == null ? null : seller.getNickname());
        vo.setPeerId(peerId);
        vo.setPeerNickname(peer == null ? null : peer.getNickname());
        vo.setPrice(trade.getPrice());
        vo.setStatus(status.name());
        vo.setStatusLabel(status.getLabel());
        vo.setRemark(trade.getRemark());
        vo.setCancelReason(trade.getCancelReason());
        // 2026-11-18 L1：违约信息回显（历史数据 cancel_type 为 null 时按默认口径 MUTUAL 展示）
        TradeCancelType cancelType = trade.getCancelType() == null ? TradeCancelType.MUTUAL : trade.getCancelType();
        vo.setCancelType(cancelType.name());
        vo.setCancelTypeLabel(cancelType.getLabel());
        BreachParty breachBy = trade.getBreachBy();
        vo.setBreachBy(breachBy == null ? null : breachBy.name());
        // 违约方中文按类型换名：求购场景里 BUYER 一侧叫"供货方"、SELLER 一侧叫"需求方"
        vo.setBreachByLabel(breachBy == null ? null
                : (breachBy == BreachParty.BUYER ? type.buyerRoleLabel() : type.sellerRoleLabel()));
        vo.setBreachReason(trade.getBreachReason());
        vo.setRole(asBuyer ? ROLE_INITIATED : (asSeller ? ROLE_RECEIVED : null));
        vo.setCanAccept(asSeller && status == TradeStatus.PENDING);
        // 2026-11-18 二次决策：完成 = 收货方确认收货（出售=买家）；ACCEPTED 为存量兼容
        // 2026-11-18 迭代十：canComplete 前置 = 已支付（先付款后收货）；canPay = 未支付的付款方
        // 2026-11-19 求购广场：付款方/收货方按商品类型推导（求购 = 需求方），见 payingSideId
        TradePayStatus payStatus = trade.getPayStatus() == null ? TradePayStatus.UNPAID : trade.getPayStatus();
        vo.setPayStatus(payStatus.name());
        vo.setPayStatusLabel(payStatus.getLabel());
        vo.setPayMethod(trade.getPayMethod());
        vo.setPayNo(trade.getPayNo());
        vo.setPayTime(trade.getPayTime());
        vo.setCanPay(asPayingSide
                && (status == TradeStatus.TRADING || status == TradeStatus.ACCEPTED)
                && payStatus == TradePayStatus.UNPAID);
        vo.setCanComplete(asPayingSide
                && (status == TradeStatus.TRADING || status == TradeStatus.ACCEPTED)
                && payStatus == TradePayStatus.PAID);
        Set<Long> reviewers = reviewMap == null ? Collections.emptySet()
                : reviewMap.getOrDefault(trade.getId(), Collections.emptySet());
        boolean reviewedByMe = reviewers.contains(userId);
        boolean reviewedByPeer = reviewers.contains(peerId);
        // 2026-11-18 三次决策（spapy 指令）：评价入口只给一方 —— 卖家侧不显示「去评价」。
        // 2026-11-19 求购广场：这一方按商品类型推导（出售=买家 / 求购=需求方），
        // 否则求购交易的供货方会成为唯一有评价入口的人，与"买方评价卖方"的初衷相反。
        // 注意：POST /reviews 的双向评价能力保留，这里收的只是 TradeVO.canReview 这个入口开关。
        boolean canReview = asPayingSide && status == TradeStatus.COMPLETED && !reviewedByMe;

        vo.setCanCancel((asBuyer || asSeller) && !status.isFinished());
        // 2026-11-18 L1：申报违约入口开关 —— 只有卖家已确认（TRADING/存量 ACCEPTED）的交易才可申报
        vo.setCanDeclareBreach((asBuyer || asSeller)
                && (status == TradeStatus.TRADING || status == TradeStatus.ACCEPTED));
        // 2026-11-19 售后申报入口开关：已完成交易、未申报过违约即可申请。
        // 不查 credit_log：确认后 breach_by 保留（false），驳回后字段清空（true，可再申报），breachBy 一个字段足够判定。
        vo.setCanDeclareAfterSale((asBuyer || asSeller)
                && status == TradeStatus.COMPLETED && trade.getBreachBy() == null);
        vo.setCanReview(canReview);
        vo.setReviewedByMe(reviewedByMe);
        vo.setReviewedByPeer(reviewedByPeer);
        vo.setConversationId(convMap == null ? null
                : convMap.get(conversationKey(trade.getProductId(), trade.getBuyerId(), trade.getSellerId())));
        vo.setCreateTime(trade.getCreateTime());
        vo.setAcceptTime(trade.getAcceptTime());
        vo.setCompleteTime(trade.getCompleteTime());
        vo.setCancelTime(trade.getCancelTime());
        return vo;
    }
}
