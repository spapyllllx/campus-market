package com.campus.market.dto;

import lombok.Data;

/**
 * 发起 / 获取会话请求 —— P10。
 *
 * <p>一个买家对一件商品只建一个会话，由数据库唯一键 {@code uk_conv_product_buyer}
 * 兜底；重复请求返回同一条，不报错、不新增行。
 */
@Data
public class ConversationStartRequest {

    /** 商品ID（必填，且必须为公开状态、非本人发布） */
    private Long productId;
}
