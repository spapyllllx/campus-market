package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.campus.market.dto.AdminStatsVO;
import com.campus.market.entity.Product;
import com.campus.market.entity.ProductAudit;
import com.campus.market.entity.Review;
import com.campus.market.entity.Trade;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.AuditResult;
import com.campus.market.enums.AuditSource;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
import com.campus.market.enums.TradeStatus;
import com.campus.market.mapper.ProductAuditMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.service.AdminStatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 管理员统计服务实现 —— P15（接口契约 §8.13）。
 *
 * <p><b>全部数字 = 聚合 SQL</b>：每张表只发一条 {@code COUNT(*)} / {@code AVG(...)} 聚合语句，
 * 不拉明细、不在内存里数（MyBatis-Plus 的逻辑删除条件会自动拼进聚合 WHERE）。
 *
 * <p><b>三条口径红线</b>（契约 §8.13.2 / 负责人 2026-09-24 拍板）：
 * <ol>
 *   <li>待人工审核数 = {@code product.status = MANUAL_REVIEW}（与商品生命周期一致）；</li>
 *   <li>审核通过 / 拒绝 = {@code product_audit} 最终结果 ——
 *       人工行（{@code audit_source=MANUAL}）看 {@code final_result}，
 *       未被复核的 AI 行（{@code audit_source=AI AND manual_reviewed=0}）看 {@code audit_result}；
 *       （AI 转人工后由人工终裁：AI 行结论是 MANUAL_REVIEW 不计入通过/拒绝，人工行才计入）</li>
 *   <li>信誉统计直接读 {@code user_credit} 权威值（AVG / 分档计数），<b>绝不重算</b>。</li>
 * </ol>
 *
 * <p><b>只读</b>：本类没有任何 insert / update / delete，也不调用任何写路径服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminStatsServiceImpl implements AdminStatsService {

    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final TradeMapper tradeMapper;
    private final ProductAuditMapper productAuditMapper;
    private final ReviewMapper reviewMapper;
    private final UserCreditMapper userCreditMapper;

    @Override
    public AdminStatsVO getOverview() {
        AdminStatsVO vo = new AdminStatsVO();

        // ---- 用户 ----
        vo.setUserTotal(userMapper.selectCount(null));

        // ---- 商品（product 的逻辑删除条件由 MyBatis-Plus 自动拼接） ----
        vo.setProductTotal(productMapper.selectCount(null));
        vo.setProductOnSale(countProductByStatus(ProductStatus.ON_SALE));
        vo.setProductPendingReview(productMapper.selectCount(new LambdaQueryWrapper<Product>()
                .in(Product::getStatus, ProductStatus.PENDING_REVIEW, ProductStatus.AI_REVIEWING)));
        vo.setProductManualReview(countProductByStatus(ProductStatus.MANUAL_REVIEW));
        // 2026-11-19（spapy 要求，迭代十四遗留项）：出售 / 求购分口径
        vo.setSaleProductTotal(countProductByType(ProductType.SALE, null));
        vo.setWantProductTotal(countProductByType(ProductType.WANT, null));
        vo.setSaleOnSale(countProductByType(ProductType.SALE, ProductStatus.ON_SALE));
        vo.setWantOnSale(countProductByType(ProductType.WANT, ProductStatus.ON_SALE));

        // ---- 交易 ----
        vo.setTradeTotal(tradeMapper.selectCount(null));
        vo.setTradeCompleted(tradeMapper.selectCount(new LambdaQueryWrapper<Trade>()
                .eq(Trade::getStatus, TradeStatus.COMPLETED)));

        // ---- 审核最终结论（口径红线 2） ----
        vo.setAuditPassed(countAuditFinalResult(AuditResult.PASS));
        vo.setAuditRejected(countAuditFinalResult(AuditResult.REJECT));

        // ---- AI 审核统计（只聚合 product_audit，不碰审核链路） ----
        vo.setAiAuditTotal(productAuditMapper.selectCount(new LambdaQueryWrapper<ProductAudit>()
                .eq(ProductAudit::getAuditSource, AuditSource.AI)));
        vo.setAiAutoPass(productAuditMapper.selectCount(new LambdaQueryWrapper<ProductAudit>()
                .eq(ProductAudit::getAuditSource, AuditSource.AI)
                .eq(ProductAudit::getAuditResult, AuditResult.PASS)));
        vo.setAiAutoReject(productAuditMapper.selectCount(new LambdaQueryWrapper<ProductAudit>()
                .eq(ProductAudit::getAuditSource, AuditSource.AI)
                .eq(ProductAudit::getAuditResult, AuditResult.REJECT)));
        vo.setAiToManual(productAuditMapper.selectCount(new LambdaQueryWrapper<ProductAudit>()
                .eq(ProductAudit::getAuditSource, AuditSource.AI)
                .eq(ProductAudit::getAuditResult, AuditResult.MANUAL_REVIEW)));
        vo.setManualReviewCount(productAuditMapper.selectCount(new LambdaQueryWrapper<ProductAudit>()
                .eq(ProductAudit::getAuditSource, AuditSource.MANUAL)));

        // ---- 评价 ----
        vo.setReviewTotal(reviewMapper.selectCount(null));
        vo.setReviewAvgRating(round2(firstDouble(reviewMapper.selectMaps(
                new QueryWrapper<Review>().select("AVG(rating) AS avg_rating")), "avg_rating")));

        // ---- 信誉（口径红线 3：只读权威值，绝不重算） ----
        vo.setCreditAvgScore(round2(firstDouble(userCreditMapper.selectMaps(
                new QueryWrapper<UserCredit>().select("AVG(credit_score) AS avg_score")), "avg_score")));
        vo.setCreditExcellent(userCreditMapper.selectCount(new LambdaQueryWrapper<UserCredit>()
                .ge(UserCredit::getCreditScore, 90)));
        vo.setCreditGood(userCreditMapper.selectCount(new LambdaQueryWrapper<UserCredit>()
                .ge(UserCredit::getCreditScore, 70)
                .lt(UserCredit::getCreditScore, 90)));
        vo.setCreditMedium(userCreditMapper.selectCount(new LambdaQueryWrapper<UserCredit>()
                .ge(UserCredit::getCreditScore, 40)
                .lt(UserCredit::getCreditScore, 70)));
        vo.setCreditLow(userCreditMapper.selectCount(new LambdaQueryWrapper<UserCredit>()
                .lt(UserCredit::getCreditScore, 40)));

        return vo;
    }

    /** 单一状态的商品计数 */
    private Long countProductByStatus(ProductStatus status) {
        return productMapper.selectCount(new LambdaQueryWrapper<Product>()
                .eq(Product::getStatus, status));
    }

    /** 按类型（可选再按状态）的商品计数 —— 出售 / 求购分口径（2026-11-19） */
    private Long countProductByType(ProductType type, ProductStatus status) {
        return productMapper.selectCount(new LambdaQueryWrapper<Product>()
                .eq(Product::getProductType, type)
                .eq(status != null, Product::getStatus, status));
    }

    /**
     * 审核最终结论计数。
     *
     * <p>一行 = 一次审核动作（§6.11）：人工行的 {@code final_result} 是终裁；
     * 未被复核的 AI 行（{@code manual_reviewed=0}）以 {@code audit_result} 为最终结论；
     * 被复核过的 AI 行不重复计数（其终裁已落在人工行）。
     */
    private Long countAuditFinalResult(AuditResult result) {
        return productAuditMapper.selectCount(new LambdaQueryWrapper<ProductAudit>()
                .and(w -> w
                        .and(x -> x.eq(ProductAudit::getAuditSource, AuditSource.MANUAL)
                                .eq(ProductAudit::getFinalResult, result))
                        .or(x -> x.eq(ProductAudit::getAuditSource, AuditSource.AI)
                                .eq(ProductAudit::getManualReviewed, 0)
                                .eq(ProductAudit::getAuditResult, result))));
    }

    /** 从单行聚合结果里取数值（MySQL AVG 返回 DECIMAL/BigDecimal），空表或空值返回 null */
    private Double firstDouble(List<Map<String, Object>> rows, String key) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return null;
        }
        Object value = rows.get(0).get(key);
        return value instanceof Number number ? number.doubleValue() : null;
    }

    /** 保留 2 位小数；null 原样返回（前端显示"—"） */
    private Double round2(Double value) {
        if (value == null) {
            return null;
        }
        return Math.round(value * 100.0) / 100.0;
    }
}
