package com.campus.market.dto;

import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评价视图对象 —— P13（接口契约 §8.11.5）。
 *
 * <p>{@code role} / {@code peerNickname} 由后端按"当前登录用户视角"推导（与 {@code TradeVO} 同源）：
 * 前端不自行按 {@code reviewerId} / {@code revieweeId} 挑对端，避免"靠调用方判断"导致的错位。
 */
@Data
public class ReviewVO implements Serializable {

    private Long id;

    private Long tradeId;
    private String tradeNo;

    private Long productId;
    private String productTitle;
    private String productCover;

    private Long reviewerId;
    private String reviewerNickname;

    private Long revieweeId;
    private String revieweeNickname;

    /** 评分 1~5 */
    private Integer rating;

    private String content;

    /** 晒图 URL 数组（2026-11-18 新增；无晒图时空数组，前端直接 v-for 渲染） */
    private java.util.List<String> images;

    private LocalDateTime createTime;

    /** 相对当前用户：written（我发表的）/ received（我收到的） */
    private String role;

    /** 相对当前用户的对端昵称（我评别人时为被评价人昵称；别人评我时为评价人昵称） */
    private String peerNickname;
}
