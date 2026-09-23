package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.ReviewCreateRequest;
import com.campus.market.dto.ReviewQuery;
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
}
