package com.campus.market.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 创建评价入参 —— P13（接口契约 §8.11.2 / §8.11.4）。
 *
 * <p>只收三个字段：{@code tradeId} / {@code rating} / {@code content}。
 * {@code reviewerId} / {@code revieweeId} / {@code productId} 一律由服务层从交易推导，
 * 不接受前端传值（防伪造，详见 §8.11.6）。
 */
@Data
public class ReviewCreateRequest implements Serializable {

    /** 交易 ID（必填） */
    private Long tradeId;

    /** 评分 1~5（必填；非 1~5 整数 → 400，不静默截断/取整） */
    private Integer rating;

    /** 评价内容（选填，≤500 字） */
    private String content;
}
