package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 沟通会话实体 —— 表 conversation。
 *
 * <p>作用域是「买家 + 商品」：同一个买家对同一件商品只建立一个会话（唯一键 uk_conv_product_buyer）。
 * sellerId 从商品快照而来，保证即使商品改主也不丢会话归属。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("conversation")
public class Conversation extends BaseEntity {

    private Long productId;

    private Long buyerId;

    private Long sellerId;

    /** 最后一条消息摘要，用于会话列表展示 */
    private String lastMessage;

    private LocalDateTime lastMessageTime;
}
