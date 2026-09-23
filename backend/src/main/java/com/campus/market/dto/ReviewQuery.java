package com.campus.market.dto;

import lombok.Data;

/**
 * 我的评价列表查询 —— P13（接口契约 §8.11.3 / §8.11.4）。
 *
 * <p>在 {@link com.campus.market.common.PageQuery} 基础上增加三个可选筛选项，
 * 结果集恒受"我的"约束（服务层施加 {@code reviewer_id = 我 OR reviewee_id = 我}）。
 */
@Data
public class ReviewQuery extends com.campus.market.common.PageQuery {

    /** written=我发表的 / received=我收到的（可选，默认双向） */
    private String role;

    /** 按评分筛选（可选，1~5） */
    private Integer rating;

    /** 按商品筛选（可选，仍受"我的"约束） */
    private Long productId;
}
