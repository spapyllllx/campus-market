package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.TradeCancelRequest;
import com.campus.market.dto.TradeCreateRequest;
import com.campus.market.dto.TradeQuery;
import com.campus.market.dto.TradeVO;
import com.campus.market.entity.Conversation;
import com.campus.market.entity.Product;
import com.campus.market.entity.Review;
import com.campus.market.entity.Trade;
import com.campus.market.entity.User;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.TradeStatus;
import com.campus.market.mapper.ConversationMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.CreditService;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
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
 * <p><b>商品状态只有三次写入，且都过 {@link ProductStatus#isLegalTransition}</b>（P11-D2）：
 * {@code accept} 时 {@code ON_SALE → TRADING}、{@code complete} 时 {@code TRADING → SOLD}、
 * {@code cancel}（交易中）时 {@code TRADING → ON_SALE}。
 * {@code create} / {@code start} **完全不改商品状态**（§8.10.1 注：发起交易不占用商品状态位，
 * 商品是否"已被占用"由 active 交易计数表达）。
 */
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
    /** P14：交易进入终态后重算双方的信誉交易计数（完成/取消次数） */
    private final CreditService creditService;

    // ------------------------------------------------------------------ 发起交易

    @Override
    @Transactional
    public TradeVO create(TradeCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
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
            throw new BusinessException(ResultCode.FORBIDDEN, "只有买家可以发起交易");                   // 403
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

        Trade trade = new Trade();
        trade.setTradeNo(nextTradeNo());
        trade.setProductId(product.getId());
        trade.setBuyerId(conv.getBuyerId());     // 后端推导，不收前端值
        trade.setSellerId(conv.getSellerId());   // 后端推导，不收前端值
        trade.setPrice(product.getPrice());      // 参数 E：下单时价格快照
        trade.setStatus(TradeStatus.PENDING);
        trade.setRemark(remark);
        tradeMapper.insert(trade);
        // 注意：此处**不改商品状态**（总指令 §8.10.1 注）——商品是否已被占用由上面的 active 计数表达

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

        List<TradeVO> vos = list.stream().map(t -> toVO(t, userId,
                productMap.get(t.getProductId()),
                userMap.get(t.getBuyerId()),
                userMap.get(t.getSellerId()),
                reviewMap)).collect(Collectors.toList());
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
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        requireSeller(trade, userId);
        requireStatus(trade, TradeStatus.PENDING);

        // 卖家确认 = 成交意向落地：商品退出"可交易"池（ON_SALE → TRADING）
        Product product = lockProduct(trade.getProductId());
        if (!ProductStatus.isLegalTransition(product.getStatus(), ProductStatus.TRADING)) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "商品当前状态为「" + product.getStatus().getLabel() + "」，无法进入交易");          // 409
        }
        product.setStatus(ProductStatus.TRADING);
        productMapper.updateById(product);

        trade.setStatus(TradeStatus.ACCEPTED);
        trade.setAcceptTime(LocalDateTime.now());
        tradeMapper.updateById(trade);
        return toVO(trade, userId);
    }

    @Override
    @Transactional
    public TradeVO start(Long tradeId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        requireSeller(trade, userId);
        requireStatus(trade, TradeStatus.ACCEPTED);

        // 商品在 accept 时已置 TRADING，这里只推进交易自身状态
        trade.setStatus(TradeStatus.TRADING);
        tradeMapper.updateById(trade);
        return toVO(trade, userId);
    }

    @Override
    @Transactional
    public TradeVO complete(Long tradeId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Trade trade = requireExisting(tradeId);
        requireParticipant(trade, userId);
        requireStatus(trade, TradeStatus.TRADING);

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

        // 只有"交易中"取消才需要动商品（TRADING → ON_SALE，P11 新增的回退边）；
        // 待确认 / 已接受时商品仍在售，无需改动。
        // 若商品已被卖家下架（OFF_SHELF），isLegalTransition 不成立 → 保持原状，不阻断取消本身。
        if (trade.getStatus() == TradeStatus.TRADING) {
            Product product = productMapper.selectByIdForUpdate(trade.getProductId());
            if (product != null && ProductStatus.isLegalTransition(product.getStatus(), ProductStatus.ON_SALE)) {
                product.setStatus(ProductStatus.ON_SALE);
                productMapper.updateById(product);
            }
        }

        trade.setStatus(TradeStatus.CANCELLED);
        trade.setCancelTime(LocalDateTime.now());
        trade.setCancelReason(reason);
        tradeMapper.updateById(trade);

        // P14：取消同样改变信誉统计（取消次数 +1、累计交易数不含取消 → 需重算）
        creditService.recalculate(trade.getBuyerId());
        creditService.recalculate(trade.getSellerId());
        return toVO(trade, userId);
    }

    // ------------------------------------------------------------------ 私有辅助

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
        return toVO(trade, userId, product, buyer, seller, reviewMap);
    }

    /**
     * 组装 VO。<b>{@code role} / {@code peer*} / {@code can*} 全部按"当前登录用户视角"推导</b>，
     * 前端只展示、不自行判断 —— 见 {@link TradeVO} 类注释的两条原则。
     */
    private TradeVO toVO(Trade trade, Long userId, Product product, User buyer, User seller,
                         Map<Long, Set<Long>> reviewMap) {
        boolean asBuyer = Objects.equals(trade.getBuyerId(), userId);
        boolean asSeller = Objects.equals(trade.getSellerId(), userId);
        Long peerId = asBuyer ? trade.getSellerId() : trade.getBuyerId();
        User peer = asBuyer ? seller : buyer;
        TradeStatus status = trade.getStatus();

        TradeVO vo = new TradeVO();
        vo.setId(trade.getId());
        vo.setTradeNo(trade.getTradeNo());
        vo.setProductId(trade.getProductId());
        vo.setProductTitle(product == null ? null : product.getTitle());
        vo.setProductCover(product == null ? null : product.getCoverImage());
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
        vo.setRole(asBuyer ? ROLE_INITIATED : (asSeller ? ROLE_RECEIVED : null));
        vo.setCanAccept(asSeller && status == TradeStatus.PENDING);
        vo.setCanStart(asSeller && status == TradeStatus.ACCEPTED);
        vo.setCanComplete((asBuyer || asSeller) && status == TradeStatus.TRADING);
        Set<Long> reviewers = reviewMap == null ? Collections.emptySet()
                : reviewMap.getOrDefault(trade.getId(), Collections.emptySet());
        boolean reviewedByMe = reviewers.contains(userId);
        boolean reviewedByPeer = reviewers.contains(peerId);
        boolean canReview = status == TradeStatus.COMPLETED && !reviewedByMe;

        vo.setCanCancel((asBuyer || asSeller) && !status.isFinished());
        vo.setCanReview(canReview);
        vo.setReviewedByMe(reviewedByMe);
        vo.setReviewedByPeer(reviewedByPeer);
        vo.setCreateTime(trade.getCreateTime());
        vo.setAcceptTime(trade.getAcceptTime());
        vo.setCompleteTime(trade.getCompleteTime());
        vo.setCancelTime(trade.getCancelTime());
        return vo;
    }
}
