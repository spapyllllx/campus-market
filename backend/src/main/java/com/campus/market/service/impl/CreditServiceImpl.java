package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.CreditVO;
import com.campus.market.entity.Review;
import com.campus.market.entity.Trade;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.TradeStatus;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.service.CreditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 用户信誉服务实现 —— P14（接口契约 §8.12）。
 *
 * <p><b>全量重算</b>（而非增量累加）的落地细节见 {@link com.campus.market.service.CreditService} 类注释。
 * 本类的每一次重算都只依赖 {@code review} / {@code trade} 两张事实表的当前内容，
 * 不读上一次的分数值，因此天然幂等、可自愈。
 *
 * <p><b>零 DDL</b>：{@code user_credit} 表 P1 已把 8 个字段（分数 + 7 个统计项）全部建齐，
 * P14 只是第一次真正往里写东西（此前只有注册时插入的 100 分空壳）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CreditServiceImpl implements CreditService {

    /** 信誉分基准值 */
    private static final int BASE_SCORE = 100;
    private static final int MIN_SCORE = 0;
    private static final int MAX_SCORE = 100;

    private final UserCreditMapper userCreditMapper;
    private final ReviewMapper reviewMapper;
    private final TradeMapper tradeMapper;
    private final UserMapper userMapper;

    // ------------------------------------------------------------------ 重算

    @Override
    @Transactional
    public UserCredit recalculate(Long userId) {
        if (userId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "用户ID不能为空");
        }

        // ---- 1) 收到的评价：分数与评价统计的唯一来源
        List<Review> received = reviewMapper.selectList(new LambdaQueryWrapper<Review>()
                .eq(Review::getRevieweeId, userId));

        int receivedCount = received.size();
        int totalRating = 0;
        int goodReviews = 0;
        int badReviews = 0;
        int scoreDelta = 0;
        for (Review r : received) {
            int rating = r.getRating() == null ? 0 : r.getRating();
            totalRating += rating;
            if (rating >= 4) {
                goodReviews++;
            } else if (rating <= 2) {
                badReviews++;
            }
            scoreDelta += deltaOf(rating);
        }
        int creditScore = clamp(BASE_SCORE + scoreDelta);

        // ---- 2) 交易统计：total 不含已取消（与建表注释口径一致）
        List<Trade> trades = tradeMapper.selectList(new LambdaQueryWrapper<Trade>()
                .eq(Trade::getBuyerId, userId)
                .or()
                .eq(Trade::getSellerId, userId));

        int completedTrades = 0;
        int cancelledTrades = 0;
        for (Trade t : trades) {
            if (t.getStatus() == TradeStatus.COMPLETED) {
                completedTrades++;
            } else if (t.getStatus() == TradeStatus.CANCELLED) {
                cancelledTrades++;
            }
        }
        int totalTrades = trades.size() - cancelledTrades;

        // ---- 3) 落库（无记录则补一行，保证注册的初始化缺失时也能自愈）
        UserCredit credit = userCreditMapper.selectOne(new LambdaQueryWrapper<UserCredit>()
                .eq(UserCredit::getUserId, userId));
        boolean insert = credit == null;
        if (insert) {
            credit = new UserCredit();
            credit.setUserId(userId);
        }
        credit.setCreditScore(creditScore);
        credit.setTotalTrades(totalTrades);
        credit.setCompletedTrades(completedTrades);
        credit.setCancelledTrades(cancelledTrades);
        credit.setReceivedReviews(receivedCount);
        credit.setTotalRating(totalRating);
        credit.setGoodReviews(goodReviews);
        credit.setBadReviews(badReviews);

        if (insert) {
            userCreditMapper.insert(credit);
        } else {
            userCreditMapper.updateById(credit);
        }

        log.info("[credit] 重算完成 userId={} 分数={}（{}→{}：评价{}条 好评{} 差评{} 交易完成{} 取消{}）",
                userId, creditScore, BASE_SCORE, creditScore,
                receivedCount, goodReviews, badReviews, completedTrades, cancelledTrades);
        return credit;
    }

    // ------------------------------------------------------------------ 查询

    @Override
    @Transactional(readOnly = true)
    public CreditVO getCreditDetail(Long userId) {
        if (userId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "用户ID不能为空");
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "用户不存在或已被删除");      // 410
        }

        UserCredit credit = userCreditMapper.selectOne(new LambdaQueryWrapper<UserCredit>()
                .eq(UserCredit::getUserId, userId));

        CreditVO vo = new CreditVO();
        vo.setUserId(userId);
        vo.setNickname(user.getNickname());
        // 无信誉记录时按"新用户"口径返回：满分 100、零统计
        vo.setCreditScore(credit == null ? BASE_SCORE : credit.getCreditScore());
        vo.setReceivedReviews(credit == null ? 0 : nullSafe(credit.getReceivedReviews()));
        vo.setTotalRating(credit == null ? 0 : nullSafe(credit.getTotalRating()));
        vo.setAverageRating(credit == null ? null : credit.getAverageRating());
        vo.setGoodReviews(credit == null ? 0 : nullSafe(credit.getGoodReviews()));
        vo.setBadReviews(credit == null ? 0 : nullSafe(credit.getBadReviews()));
        vo.setTotalTrades(credit == null ? 0 : nullSafe(credit.getTotalTrades()));
        vo.setCompletedTrades(credit == null ? 0 : nullSafe(credit.getCompletedTrades()));
        vo.setCancelledTrades(credit == null ? 0 : nullSafe(credit.getCancelledTrades()));
        return vo;
    }

    // ------------------------------------------------------------------ 私有

    /**
     * 单条评价的分数增量：5星 +2 / 4星 +1 / 3星 0 / 2星 -1 / 1星 -2。
     *
     * <p>越界直接抛异常而不是按 0 兜底：{@code rating} 有 DB CHECK {@code chk_review_rating}
     * 约束在 1~5，能走到 default 说明数据已经坏了，静默兜底只会把坏分数写进信誉表并且再也无法察觉。
     */
    private static int deltaOf(int rating) {
        switch (rating) {
            case 5:  return 2;
            case 4:  return 1;
            case 3:  return 0;
            case 2:  return -1;
            case 1:  return -2;
            default: throw new IllegalStateException("评分越界（DB CHECK 应已拦截）：" + rating);
        }
    }

    private static int clamp(int score) {
        return Math.max(MIN_SCORE, Math.min(MAX_SCORE, score));
    }

    private static int nullSafe(Integer value) {
        return value == null ? 0 : value;
    }
}
