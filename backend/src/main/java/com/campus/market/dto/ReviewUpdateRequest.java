package com.campus.market.dto;

import lombok.Data;

import java.io.Serializable;

/**
 * 修改评价入参 —— 2026-11-18 新增（接口契约 §8.11）。
 *
 * <p>只收三个字段：{@code rating} / {@code content} / {@code images}。
 * {@code tradeId} / {@code revieweeId} / {@code productId} 不可改 ——
 * 评价挂在哪笔交易、评的是谁，由服务层沿用原记录（后端推导口径不变，防伪造）。
 *
 * <p>校验口径与创建完全一致：rating 1~5（非 1~5 整数 → 400）、content ≤500 字、
 * images 选填 ≤3 张且必须为本站 {@code /api/uploads/} 前缀；内容同样过自动审核（命中即 400）。
 */
@Data
public class ReviewUpdateRequest implements Serializable {

    /** 评分 1~5（必填；非 1~5 整数 → 400，不静默截断/取整） */
    private Integer rating;

    /** 评价内容（选填，≤500 字；同过内容自动审核） */
    private String content;

    /** 晒图 URL 数组（选填，≤3 张，本站 /api/uploads/ 前缀；传空数组 = 清空晒图） */
    private java.util.List<String> images;
}
