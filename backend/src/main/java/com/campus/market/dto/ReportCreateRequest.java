package com.campus.market.dto;

import lombok.Data;

/**
 * 提交举报入参 —— 举报功能（2026-11-18）。
 *
 * <p>只收"举报什么、为什么举报"；举报人由登录态决定（前端无法伪造），
 * 状态恒为 PENDING（由服务层写入，前端不可指定）。
 */
@Data
public class ReportCreateRequest {

    /** 被举报的商品ID */
    private Long productId;

    /** 举报原因类型枚举名：FAKE_INFO / PROHIBITED / PRICE_FRAUD / HARASSMENT / OTHER */
    private String reasonType;

    /** 补充说明（选填，≤500 字；OTHER 建议填写） */
    private String description;
}
