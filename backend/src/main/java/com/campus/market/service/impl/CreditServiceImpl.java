package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.CreditLogVO;
import com.campus.market.dto.CreditVO;
import com.campus.market.entity.CreditLog;
import com.campus.market.entity.Review;
import com.campus.market.entity.Trade;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.TradeStatus;
import com.campus.market.mapper.CreditLogMapper;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.service.CreditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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
    /** 2026-11-18 L1：非评价类调分事实表（交易违约扣分等） */
    private final CreditLogMapper creditLogMapper;

    /**
     * 交易违约扣分值（管理员确认后对违约方扣减的分数）。
     *
     * <p>阈值进后端配置 {@code campus.credit.breach-deduction}（默认 5），前端不可改；
     * 可用环境变量 {@code CAMPUS_CREDIT_BREACH_DEDUCTION} 覆盖。credit_log.delta 记录实际扣减值，
     * 因此将来调整配置也不影响历史扣分记录的可追溯性。必须为正数，启动期不校验、使用时校验。
     */
    @Value("${campus.credit.breach-deduction:5}")
    private int breachDeduction;

    /**
     * 交易资格门槛：信誉分低于该值的用户不能发起 / 接受交易（2026-11-18 新增）。
     *
     * <p>默认 40，可用环境变量 {@code CAMPUS_CREDIT_TRADE_MIN_SCORE} 覆盖；前端不可改。
     * 配置 ≤ 0 视为关闭拦截（便于演示回滚）。校验在 {@link #requireTradeEligible}。
     */
    @Value("${campus.credit.trade-min-score:40}")
    private int tradeMinScore;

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
        int creditScore = clamp(BASE_SCORE + scoreDelta + creditLogDelta(userId));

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

    // ------------------------------------------------------------------ 违约扣分

    @Override
    @Transactional
    public UserCredit applyTransactionBreach(Long tradeId, Long breachUserId) {
        if (tradeId == null || breachUserId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "交易ID与违约用户ID不能为空");
        }
        if (breachDeduction <= 0) {
            // 配置错误属于启动期就该暴露的问题，这里静默把扣分变成 0 或负正数都会把账算错
            throw new IllegalStateException(
                    "campus.credit.breach-deduction 必须为正数，当前值：" + breachDeduction);
        }

        CreditLog logRow = new CreditLog();
        logRow.setUserId(breachUserId);
        logRow.setReason(CreditLog.REASON_TRANSACTION_BREACH);
        logRow.setDelta(-breachDeduction);
        logRow.setRefType(CreditLog.REF_TYPE_TRANSACTION);
        logRow.setRefId(tradeId);
        logRow.setRemark("交易违约扣分");
        try {
            creditLogMapper.insert(logRow);
        } catch (DuplicateKeyException e) {
            // uk_credit_log_ref 兕底并发窗口：同一交易的违约已被判定过（含两位管理员同时点击确认）
            throw new BusinessException(ResultCode.CONFLICT, "该交易的违约已判定过，不能重复扣分");
        }
        log.info("[credit-breach] 交易 {} 违约确认：扣用户 {} {} 分（credit_log.id={}）",
                tradeId, breachUserId, -breachDeduction, logRow.getId());
        // 扣分事实落库后重算 —— 分数由重算推导，不在这里手动减（保持全量重算的唯一口径）
        return recalculate(breachUserId);
    }

    // ------------------------------------------------------------------ 交易资格门槛

    @Override
    @Transactional(readOnly = true)
    public void requireTradeEligible(Long userId, String action) {
        if (userId == null) {
            // 登录校验在上游（SecurityUtils），这里只对已登录用户做门槛判断
            return;
        }
        if (tradeMinScore <= 0) {
            // 配置 ≤ 0 = 显式关闭拦截（演示 / 回滚开关），不做任何阻断
            return;
        }
        UserCredit credit = userCreditMapper.selectOne(new LambdaQueryWrapper<UserCredit>()
                .eq(UserCredit::getUserId, userId));
        // 无信誉记录按新用户口径：基准分 100，天然可交易
        int score = credit == null || credit.getCreditScore() == null ? BASE_SCORE : credit.getCreditScore();
        if (score < tradeMinScore) {
            throw new BusinessException(ResultCode.FORBIDDEN,
                    "信誉分 " + score + " 分已低于 " + tradeMinScore + " 分，暂不能" + action
                            + "；请通过完成交易、获得对方好评提升信誉分");                    // 403
        }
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

    // ------------------------------------------------------------------ 违约确认状态批量查询

    @Override
    public Set<Long> confirmedBreachTradeIds() {
        List<CreditLog> logs = creditLogMapper.selectList(new LambdaQueryWrapper<CreditLog>()
                .eq(CreditLog::getReason, CreditLog.REASON_TRANSACTION_BREACH)
                .eq(CreditLog::getRefType, CreditLog.REF_TYPE_TRANSACTION));
        Set<Long> confirmed = new HashSet<>();
        for (CreditLog logRow : logs) {
            if (logRow.getRefId() != null) {
                confirmed.add(logRow.getRefId());
            }
        }
        return confirmed;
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

    /**
     * Σ(credit_log.delta)：非评价类调分（交易违约扣分等）对该用户分数的净贡献。
     * 与评价扫描同源同风格：全量读事实表、Java 内求和，不读上一次分数。
     */
    private int creditLogDelta(Long userId) {
        List<CreditLog> logs = creditLogMapper.selectList(new LambdaQueryWrapper<CreditLog>()
                .eq(CreditLog::getUserId, userId));
        int sum = 0;
        for (CreditLog logRow : logs) {
            sum += logRow.getDelta() == null ? 0 : logRow.getDelta();
        }
        return sum;
    }

    // ------------------------------------------------------------------ 信誉变动明细（2026-11-19）

    /**
     * 信誉分加分 / 扣分明细：评价加减分（即时推导）+ credit_log 调分，合并按时间倒序。
     *
     * <p>设计取舍（为什么评价侧不是流水表）：评价可编辑 / 删除，若记录"当时加了 2 分"的历史流水，
     * 明细加总会与全量重算的当前分数**对不上** —— 用户一眼就能看出账不平。
     * 因此评价侧按当前事实推导 delta（与 {@link #recalculate} 同一个 {@link #deltaOf}），
     * credit_log 侧本身就是事实表直接读 —— 两边加总与当前分数天然自洽。
     */
    @Override
    public List<CreditLogVO> getCreditChangeLogs(Long userId) {
        if (userId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "用户ID不能为空");
        }
        if (userMapper.selectById(userId) == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "用户不存在或已被删除");           // 410
        }

        List<CreditLogVO> merged = new ArrayList<>();

        // ---- 1) 收到的评价（与 recalculate 同源、同 delta 口径）
        List<Review> received = reviewMapper.selectList(new LambdaQueryWrapper<Review>()
                .eq(Review::getRevieweeId, userId));
        for (Review r : received) {
            int rating = r.getRating() == null ? 0 : r.getRating();
            CreditLogVO vo = new CreditLogVO();
            vo.setSource(CreditLogVO.SOURCE_REVIEW);
            vo.setSourceLabel("交易评价");
            vo.setRating(rating);
            vo.setDelta(deltaOf(rating));
            vo.setDescription((rating + "★ 评价：" + (r.getContent() == null || r.getContent().isBlank()
                    ? "（未填写评语）" : truncate(r.getContent(), 80))));
            vo.setRefType(CreditLogVO.REF_TYPE_REVIEW);
            vo.setRefId(r.getId());
            vo.setCreateTime(r.getCreateTime());
            merged.add(vo);
        }

        // ---- 2) credit_log：非评价类调分（remark 本就是"对外可读的调分说明"，见建表注释）
        List<CreditLog> logs = creditLogMapper.selectList(new LambdaQueryWrapper<CreditLog>()
                .eq(CreditLog::getUserId, userId)
                .orderByDesc(CreditLog::getCreateTime));
        for (CreditLog logRow : logs) {
            CreditLogVO vo = new CreditLogVO();
            vo.setSource(CreditLogVO.SOURCE_CREDIT_LOG);
            vo.setSourceLabel(CreditLog.REASON_TRANSACTION_BREACH.equals(logRow.getReason())
                    ? "交易违约扣分" : "管理员调整");
            vo.setDelta(logRow.getDelta() == null ? 0 : logRow.getDelta());
            String desc = logRow.getRemark() == null || logRow.getRemark().isBlank()
                    ? logRow.getReason() : logRow.getRemark();
            vo.setDescription(CreditLog.REF_TYPE_TRANSACTION.equals(logRow.getRefType())
                    ? desc + "（交易 " + logRow.getRefId() + "）" : desc);
            vo.setRefType(logRow.getRefType());
            vo.setRefId(logRow.getRefId());
            vo.setCreateTime(logRow.getCreateTime());
            merged.add(vo);
        }

        // 倒序排列；同一秒内的多条记录（批量评价 / 测试造数）按 ID 倒序兜底，保证顺序稳定
        merged.sort((a, b) -> {
            LocalDateTime ta = a.getCreateTime();
            LocalDateTime tb = b.getCreateTime();
            int byTime;
            if (ta == null && tb == null) byTime = 0;
            else if (ta == null) byTime = 1;
            else if (tb == null) byTime = -1;
            else byTime = tb.compareTo(ta);
            if (byTime != 0) {
                return byTime;
            }
            Long ra = a.getRefId();
            Long rb = b.getRefId();
            if (ra == null && rb == null) return 0;
            if (ra == null) return 1;
            if (rb == null) return -1;
            return rb.compareTo(ra);
        });
        return merged;
    }

    private static String truncate(String raw, int max) {
        return raw.length() <= max ? raw : raw.substring(0, max) + "…";
    }
}
