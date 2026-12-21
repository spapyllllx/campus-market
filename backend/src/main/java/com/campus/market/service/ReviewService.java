package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.ReviewCreateRequest;
import com.campus.market.dto.ReviewQuery;
import com.campus.market.dto.ReviewUpdateRequest;
import com.campus.market.dto.ReviewVO;

/**
 * 评价服务 —— P13（接口契约 §8.11）。
 *
 * <p>评价是「交易完成后」的双方互评，只写 {@code review} 表，不碰 {@code user_credit}（信誉分 P14 做）。
 * {@code reviewerId} / {@code revieweeId} / {@code productId} 一律由服务层从交易推导，前端传值一律忽略。
 */
public interface ReviewService {

    /**
     * 创建评价：仅交易参与方、交易须 {@code COMPLETED}、每笔交易每人限评一次。
     * 被评价人 = 交易对端，后端推导；唯一键 {@code uk_review_trade_reviewer} 兜底防并发重复。
     */
    ReviewVO create(ReviewCreateRequest request);

    /**
     * 我的评价列表（恒受"我的"约束：reviewer_id = 我 OR reviewee_id = 我）。
     * {@code role} / {@code rating} / {@code productId} 为可选叠加筛选，按 create_time DESC, id DESC 分页。
     */
    PageResult<ReviewVO> listMine(ReviewQuery query);

    /**
     * 修改自己的评价（2026-11-18 新增）：仅评价人本人（非本人 403、已删除 410）。
     * 可改 rating / content / images；tradeId / revieweeId / productId 沿用原记录不可改。
     * 内容重过自动审核；改分后同事务全量重算「被评价人」信誉分（评分变了分数必须跟着变）。
     */
    ReviewVO update(Long reviewId, ReviewUpdateRequest request);

    /**
     * 删除自己的评价（2026-11-18 新增）：仅评价人本人（非本人 403、已删除 410）。
     * 逻辑删除（保留审计痕迹）；删除后同事务重算「被评价人」信誉分——评价被删，
     * 它对分数的贡献随之消失（分数回到没有这条评价时的口径）。
     *
     * <p><b>删除后不可对同一笔交易重新评价</b>：uk_review_trade_reviewer 唯一键随
     * 逻辑删除行继续存在，重新 create 会被唯一键拒绝（409）——防止"评了删、删了评"刷分。
     */
    void delete(Long reviewId);
}
