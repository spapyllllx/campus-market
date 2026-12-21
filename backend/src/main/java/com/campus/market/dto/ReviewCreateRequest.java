package com.campus.market.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 创建评价入参 —— P13（接口契约 §8.11.2 / §8.11.4）。
 *
 * <p>只收四个字段：{@code tradeId} / {@code rating} / {@code content} / {@code images}。
 * {@code reviewerId} / {@code revieweeId} / {@code productId} 一律由服务层从交易推导，
 * 不接受前端传值（防伪造，详见 §8.11.6）。
 *
 * <p>{@code images}（2026-11-18 新增）：晒图 URL 数组，选填，最多 3 张；
 * 必须是先经 {@code POST /products/images} 上传拿到的本站地址（{@code /api/uploads/} 前缀），
 * 传外链 / 非法值 → 400（后端不代下载、不信任任何外部 URL）。
 */
@Data
public class ReviewCreateRequest implements Serializable {

    /** 交易 ID（必填） */
    private Long tradeId;

    /** 评分 1~5（必填；非 1~5 整数 → 400，不静默截断/取整） */
    private Integer rating;

    /** 评价内容（选填，≤500 字） */
    private String content;

    /** 晒图 URL 数组（选填，≤3 张，本站 /api/uploads/ 前缀） */
    private java.util.List<String> images;
}
