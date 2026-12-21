package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.ReviewCreateRequest;
import com.campus.market.dto.ReviewQuery;
import com.campus.market.dto.ReviewUpdateRequest;
import com.campus.market.dto.ReviewVO;
import com.campus.market.entity.Product;
import com.campus.market.entity.Review;
import com.campus.market.entity.Trade;
import com.campus.market.entity.User;
import com.campus.market.enums.TradeStatus;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.service.ReviewAuditService;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.CreditService;
import com.campus.market.service.ReviewService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 评价服务实现 —— P13（接口契约 §8.11）。
 *
 * <p>设计要点（骨架照抄 {@code TradeServiceImpl} 的"硬校验 + 同事务 + 服务端推导"）：
 * <ul>
 *   <li><b>权限服务层硬校验</b>：非参与方 403、交易非 {@code COMPLETED} 409、已评过 409、未登录 401
 *       —— 全部不接受前端控制；</li>
 *   <li><b>reviewer / reviewee / product 一律后端从交易推导</b>：{@code reviewerId}=当前用户、
 *       {@code revieweeId}=交易对端（买家评→卖家、卖家评→买家）、{@code productId}=交易商品；
 *       <b>不接受前端传值</b>（防伪造：前端若伪造 {@code revieweeId} 等于自己，会被推导覆盖 → 退化为"非参与方"→ 403）；</li>
 *   <li><b>防重复双层</b>：服务层预查（友好 409 文案）+ DB 唯一键 {@code uk_review_trade_reviewer} 兜底
 *       （并发下预查会漏，唯一键是最终防线）；</li>
 *   <li><b>比 {@link TradeStatus#isFinished()} 更严</b>：只认 {@code COMPLETED}，{@code CANCELLED} 也不允许评价；</li>
 *   <li><b>晒图（2026-11-18 新增）</b>：{@code images} 选填、≤3 张，只收本站上传地址
 *       （{@code /api/uploads/} 前缀），存库为 JSON 数组字符串（review.images VARCHAR(1000)）；
 *       传外链 / 超量 / 超长 → 400。后端不代下载外部图片、不信任任何外部 URL；</li>
 *   <li><b>零 DDL 之外的一列</b>：{@code review.images} 为 2026-11-18 新增（可空，向后兼容）；
 *       本服务只写 {@code review}，<b>不碰 {@code user_credit}</b>（信誉分 P14）。</li>
 * </ul>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ReviewServiceImpl implements ReviewService {

    /** {@code role=written}：我发表的（我是评价人） */
    private static final String ROLE_WRITTEN = "written";
    /** {@code role=received}：我收到的（我是被评价人） */
    private static final String ROLE_RECEIVED = "received";

    private static final int CONTENT_MAX = 500;

    /** 晒图上限（2026-11-18）：最多 3 张 */
    private static final int IMAGES_MAX = 3;
    /** 单张 URL 长度上限（本站地址不会超过 100 字符，留一半余量） */
    private static final int IMAGE_URL_MAX = 200;
    /** 序列化后 JSON 总长上限（与 review.images VARCHAR(1000) 对齐，超长 → 400 而非静默截断） */
    private static final int IMAGES_JSON_MAX = 1000;
    /** 只收本站上传地址：与 UploadProperties.urlPrefix 一致（外链一律 400） */
    private static final String UPLOAD_URL_PREFIX = "/api/uploads/";

    private final ReviewMapper reviewMapper;
    private final TradeMapper tradeMapper;
    private final ProductMapper productMapper;
    private final UserMapper userMapper;
    /** P14：评价落库后重算被评价人的信誉分（后端统一计算，前端无任何写入入口） */
    private final CreditService creditService;
    /** 2026-11-18 迭代八：评价内容同步自动审核（过滤不良发言，命中即 400） */
    private final ReviewAuditService reviewAuditService;

    /** Spring Boot 自带的 Jackson ObjectMapper，用于晒图数组的序列化/反序列化 */
    private final ObjectMapper objectMapper;

    // ------------------------------------------------------------------ 创建评价

    @Override
    @Transactional
    public ReviewVO create(ReviewCreateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (request == null || request.getTradeId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "交易ID不能为空");
        }
        Integer rating = request.getRating();
        if (rating == null || rating < 1 || rating > 5) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "评分必须为 1~5 的整数");
        }
        String content = normalizeText(request.getContent(), "评价内容");
        // 2026-11-18 迭代八：评价内容同步自动审核（spapy 指令）——与商品发布审核同思路，
        // 违规内容不落库、直接 400 给可读拒绝原因。校验放在"查交易"之前，不合规的请求
        // 连数据库都不用碰（评价没有人工复核队列，口径为命中即拒，见 ReviewAuditService）。
        reviewAuditService.check(content);
        // 晒图（2026-11-18）：入参即校验+序列化，非法值直接 400，绝不静默丢弃
        String imagesJson = serializeImages(request.getImages());

        Trade trade = requireExisting(request.getTradeId());
        requireParticipant(trade, userId);
        // 比 isFinished() 更严：只认 COMPLETED（CANCELLED 也不可评）
        if (trade.getStatus() != TradeStatus.COMPLETED) {
            throw new BusinessException(ResultCode.CONFLICT,
                    "仅「已完成」的交易可以评价，当前状态为「" + trade.getStatus().getLabel() + "」");
        }
        // 防重复：服务层预查（给友好 409 文案）+ 唯一键 uk_review_trade_reviewer 兜底并发
        long already = reviewMapper.selectCount(new LambdaQueryWrapper<Review>()
                .eq(Review::getTradeId, trade.getId())
                .eq(Review::getReviewerId, userId));
        if (already > 0) {
            throw new BusinessException(ResultCode.CONFLICT, "你已经评价过这笔交易");
        }

        // 被评价人 = 交易对端（防自评 = 防伪造：revieweeId 后端推导，忽略前端传入）
        Long revieweeId = Objects.equals(trade.getBuyerId(), userId)
                ? trade.getSellerId() : trade.getBuyerId();

        Review review = new Review();
        review.setTradeId(trade.getId());
        review.setProductId(trade.getProductId());
        review.setReviewerId(userId);
        review.setRevieweeId(revieweeId);
        review.setRating(rating);
        review.setContent(content);
        review.setImages(imagesJson);
        try {
            reviewMapper.insert(review);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 2026-11-18 修改/删除评价功能后新增的兑底：删除是逻辑删除，行仍在，
            // uk_review_trade_reviewer 会拒绝"删后重评"。服务层预查（deleted=0）看不见已删行，
            // 只有这里能接到 —— 给友好 409 而不是 500。
            throw new BusinessException(ResultCode.CONFLICT,
                    "你已经评价过这笔交易（若曾删除过评价，不可对同一笔交易重新评价）");
        }

        // P14：评价是信誉分的唯一输入来源。评价落库后立刻全量重算「被评价人」的信誉分，
        // 与本次 insert 同事务 —— 要么评价和分数一起生效，要么一起回滚，不会出现"评了但分没动"。
        // 重算的是 reviewee 而不是 reviewer：评价别人不影响自己的信誉。
        creditService.recalculate(revieweeId);

        Product product = productMapper.selectById(trade.getProductId());
        User reviewer = userMapper.selectById(userId);
        User reviewee = userMapper.selectById(revieweeId);
        return toVO(review, userId, trade, product, reviewer, reviewee);
    }

    // ------------------------------------------------------------------ 修改 / 删除自己的评价（2026-11-18 新增）

    @Override
    @Transactional
    public ReviewVO update(Long reviewId, ReviewUpdateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Review review = requireExistingReview(reviewId);
        requireOwner(review, userId);
        if (request == null || request.getRating() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "评分不能为空");
        }
        Integer rating = request.getRating();
        if (rating < 1 || rating > 5) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "评分必须为 1~5 的整数");
        }
        String content = normalizeText(request.getContent(), "评价内容");
        // 修改同样过内容自动审核（口径与创建一致：命中即拒）—— 改出来的违规内容不能绕过审核
        reviewAuditService.check(content);
        String imagesJson = serializeImages(request.getImages());

        review.setRating(rating);
        review.setContent(content);
        review.setImages(imagesJson);
        reviewMapper.updateById(review);

        // 评分变了，被评价人的信誉分必须跟着变：与更新同事务全量重算（口径与 create 一致）
        creditService.recalculate(review.getRevieweeId());
        log.info("[review-update] 评价 {}（交易 {}）被评价人 {} 修改：rating={}, contentLength={}",
                review.getId(), review.getTradeId(), review.getRevieweeId(), rating,
                content == null ? 0 : content.length());

        Trade trade = tradeMapper.selectById(review.getTradeId());
        Product product = productMapper.selectById(review.getProductId());
        User reviewer = userMapper.selectById(review.getReviewerId());
        User reviewee = userMapper.selectById(review.getRevieweeId());
        return toVO(review, userId, trade, product, reviewer, reviewee);
    }

    @Override
    @Transactional
    public void delete(Long reviewId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Review review = requireExistingReview(reviewId);
        requireOwner(review, userId);
        // @TableLogic：deleteById = UPDATE deleted=1，保留审计痕迹（管理员后台可见口径不变）
        reviewMapper.deleteById(reviewId);

        // 评价被删，它对被评价人信誉分的贡献随之消失：同事务重算 —— 分数回到没有这条评价时的口径
        creditService.recalculate(review.getRevieweeId());
        log.info("[review-delete] 评价 {}（交易 {}）被评价人 {} 删除（逻辑删除）",
                review.getId(), review.getTradeId(), review.getRevieweeId());
    }

    /** 查自己的评价：不存在/已逻辑删除 → 410（selectById 自带 deleted=0 过滤） */
    private Review requireExistingReview(Long reviewId) {
        if (reviewId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "评价ID不能为空");
        }
        Review review = reviewMapper.selectById(reviewId);
        if (review == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "评价不存在或已被删除");        // 410
        }
        return review;
    }

    /** 仅评价人本人可改/删：非本人 403（被评价人也不行 —— 收到的评价只能看不能动） */
    private void requireOwner(Review review, Long userId) {
        if (!Objects.equals(review.getReviewerId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只能修改或删除自己发表的评价");       // 403
        }
    }

    // ------------------------------------------------------------------ 我的评价列表

    @Override
    public PageResult<ReviewVO> listMine(ReviewQuery query) {
        Long userId = SecurityUtils.getCurrentUserId();
        ReviewQuery q = query == null ? new ReviewQuery() : query;

        long total = reviewMapper.selectCount(buildWrapper(userId, q));
        if (total == 0) {
            return PageResult.empty(q.getPageNum(), q.getPageSize());
        }
        long offset = (q.getPageNum() - 1) * q.getPageSize();
        List<Review> list = reviewMapper.selectList(buildWrapper(userId, q)
                .orderByDesc(Review::getCreateTime)
                .orderByDesc(Review::getId)
                .last("LIMIT " + offset + ", " + q.getPageSize()));

        // 批量联查商品 / 用户 / 交易（取 tradeNo），避免 N+1
        Set<Long> productIds = list.stream().map(Review::getProductId).collect(Collectors.toSet());
        Set<Long> userIds = new HashSet<>();
        Set<Long> tradeIds = new HashSet<>();
        list.forEach(r -> {
            userIds.add(r.getReviewerId());
            userIds.add(r.getRevieweeId());
            tradeIds.add(r.getTradeId());
        });
        Map<Long, Product> productMap = productMapper
                .selectList(new LambdaQueryWrapper<Product>().in(Product::getId, productIds))
                .stream().collect(Collectors.toMap(Product::getId, p -> p, (a, b) -> a));
        Map<Long, User> userMap = userMapper
                .selectList(new LambdaQueryWrapper<User>().in(User::getId, userIds))
                .stream().collect(Collectors.toMap(User::getId, u -> u, (a, b) -> a));
        Map<Long, Trade> tradeMap = tradeMapper
                .selectList(new LambdaQueryWrapper<Trade>().in(Trade::getId, tradeIds))
                .stream().collect(Collectors.toMap(Trade::getId, t -> t, (a, b) -> a));

        List<ReviewVO> vos = list.stream().map(r -> toVO(r, userId,
                tradeMap.get(r.getTradeId()),
                productMap.get(r.getProductId()),
                userMap.get(r.getReviewerId()),
                userMap.get(r.getRevieweeId()))).collect(Collectors.toList());
        return new PageResult<>(vos, total, q.getPageNum(), q.getPageSize());
    }

    // ------------------------------------------------------------------ 私有辅助

    /**
     * 拼装「我的评价」查询条件。
     *
     * <p>{@code role} 决定"我以哪个身份参与"（written=我评别人 / received=别人评我），
     * 默认双向（reviewer_id=我 OR reviewee_id=我）。这条"我的"底线恒成立，前端无法通过参数越界看别人的评价。
     */
    private LambdaQueryWrapper<Review> buildWrapper(Long userId, ReviewQuery q) {
        LambdaQueryWrapper<Review> wrapper = new LambdaQueryWrapper<>();
        String role = trimToNull(q.getRole());
        if (role == null) {
            wrapper.and(w -> w.eq(Review::getReviewerId, userId).or().eq(Review::getRevieweeId, userId));
        } else if (ROLE_WRITTEN.equalsIgnoreCase(role)) {
            wrapper.eq(Review::getReviewerId, userId);
        } else if (ROLE_RECEIVED.equalsIgnoreCase(role)) {
            wrapper.eq(Review::getRevieweeId, userId);
        } else {
            throw new BusinessException(ResultCode.PARAM_ERROR, "role 只能是 written 或 received");
        }
        Integer rating = q.getRating();
        if (rating != null) {
            if (rating < 1 || rating > 5) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "rating 必须为 1~5 的整数");
            }
            wrapper.eq(Review::getRating, rating);
        }
        if (q.getProductId() != null) {
            wrapper.eq(Review::getProductId, q.getProductId());
        }
        return wrapper;
    }

    private Trade requireExisting(Long tradeId) {
        Trade trade = tradeId == null ? null : tradeMapper.selectById(tradeId);
        if (trade == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "交易不存在或已被删除");              // 410
        }
        return trade;
    }

    private void requireParticipant(Trade trade, Long userId) {
        if (!Objects.equals(trade.getBuyerId(), userId) && !Objects.equals(trade.getSellerId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权评价该交易");                         // 403
        }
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
        if (text != null && text.length() > CONTENT_MAX) {
            throw new BusinessException(ResultCode.PARAM_ERROR, label + "过长（最多 " + CONTENT_MAX + " 字）");
        }
        return text;
    }

    // ------------------------------------------------------------------ 晒图（2026-11-18）

    /**
     * 校验并把晒图 URL 数组序列化为 JSON 字符串（入库格式）。
     *
     * <p>规则：选填；去重（保序）后最多 {@value #IMAGES_MAX} 张；每张必须是本站上传地址
     * （{@value #UPLOAD_URL_PREFIX} 前缀）、单张 ≤{@value #IMAGE_URL_MAX} 字符；
     * 序列化后总长 ≤{@value #IMAGES_JSON_MAX}（与列宽对齐）。违规一律 400，不静默丢弃。
     */
    private String serializeImages(List<String> rawImages) {
        if (rawImages == null || rawImages.isEmpty()) {
            return null;
        }
        List<String> images = rawImages.stream()
                .map(this::trimToNull)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .stream().toList();
        if (images.isEmpty()) {
            return null;
        }
        if (images.size() > IMAGES_MAX) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "晒图最多 " + IMAGES_MAX + " 张");
        }
        for (String url : images) {
            if (!url.startsWith(UPLOAD_URL_PREFIX)) {
                throw new BusinessException(ResultCode.PARAM_ERROR,
                        "晒图必须是本站上传的图片地址（" + UPLOAD_URL_PREFIX + " 开头），不接受外链");
            }
            if (url.length() > IMAGE_URL_MAX) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "晒图地址过长（最多 " + IMAGE_URL_MAX + " 字符）");
            }
        }
        try {
            String json = objectMapper.writeValueAsString(images);
            if (json.length() > IMAGES_JSON_MAX) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "晒图地址总长超出存储上限");
            }
            return json;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "晒图数据无法序列化");
        }
    }

    /** 把库里的 JSON 字符串解析回 URL 数组；空/坏数据一律返回空数组（展示层不需要判空） */
    private List<String> parseImages(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            List<String> list = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            return list == null ? Collections.emptyList() : list;
        } catch (Exception e) {
            log.warn("[review] 晒图 JSON 解析失败，按无晒图处理: {}", json, e);
            return Collections.emptyList();
        }
    }

    // ------------------------------------------------------------------ VO 组装

    /**
     * 组装 VO。<b>{@code role} / {@code peerNickname} 全部按"当前登录用户视角"推导</b>，
     * 前端只展示、不自行按 reviewer/reviewee 挑（与 {@link ReviewVO} 类注释的口径一致）。
     */
    private ReviewVO toVO(Review review, Long userId, Trade trade, Product product, User reviewer, User reviewee) {
        boolean asReviewer = Objects.equals(review.getReviewerId(), userId);
        Long peerId = asReviewer ? review.getRevieweeId() : review.getReviewerId();
        User peer = asReviewer ? reviewee : reviewer;

        ReviewVO vo = new ReviewVO();
        vo.setId(review.getId());
        vo.setTradeId(review.getTradeId());
        vo.setTradeNo(trade == null ? null : trade.getTradeNo());
        vo.setProductId(review.getProductId());
        vo.setProductTitle(product == null ? null : product.getTitle());
        vo.setProductCover(product == null ? null : product.getCoverImage());
        vo.setReviewerId(review.getReviewerId());
        vo.setReviewerNickname(reviewer == null ? null : reviewer.getNickname());
        vo.setRevieweeId(review.getRevieweeId());
        vo.setRevieweeNickname(reviewee == null ? null : reviewee.getNickname());
        vo.setRating(review.getRating());
        vo.setContent(review.getContent());
        vo.setImages(parseImages(review.getImages()));
        vo.setCreateTime(review.getCreateTime());
        vo.setRole(asReviewer ? ROLE_WRITTEN : ROLE_RECEIVED);
        vo.setPeerNickname(peer == null ? null : peer.getNickname());
        return vo;
    }
}
