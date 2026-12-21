package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 交易评价实体 —— 表 review。
 *
 * <p>防重复评价：唯一键 uk_review_trade_reviewer（一个交易 + 一个评价人只能评一次）。
 * 防自评（reviewer == reviewee）、防未完成交易评价、防伪造交易：由后端 P13 业务校验。
 * 评分 1~5 由数据库 CHECK 兜底（chk_review_rating）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("review")
public class Review extends BaseEntity {

    private Long tradeId;

    /** 商品ID，冗余，便于按商品聚合评价 */
    private Long productId;

    /** 评价人 */
    private Long reviewerId;

    /** 被评价人 */
    private Long revieweeId;

    /** 评分 1~5 星 */
    private Integer rating;

    private String content;

    /**
     * 晒图 URL，JSON 数组字符串（如 {@code ["/api/uploads/reviews/20261118/x.jpg"]}）。
     * 2026-11-18 新增：最多 3 张、必须为本站上传地址（{@code /api/uploads/} 前缀），
     * 由 {@code ReviewServiceImpl} 统一校验与序列化；无晒图时为 {@code null}。
     */
    private String images;

    @TableLogic
    private Integer deleted;
}
