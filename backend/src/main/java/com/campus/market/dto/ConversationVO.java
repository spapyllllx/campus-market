package com.campus.market.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会话视图对象 —— P10。
 *
 * <p>{@code peerId / peerNickname / peerCreditScore} 由后端按"会话双方 − 当前用户"推导，
 * 前端只展示、不计算，避免越权暴露对端信息。
 */
@Data
public class ConversationVO {

    private Long id;

    private Long productId;

    private String productTitle;

    private String productCover;

    private Long buyerId;

    private Long sellerId;

    /** 相对当前用户的对端ID（买家视角 = sellerId；卖家视角 = buyerId） */
    private Long peerId;

    private String peerNickname;

    /** 对端信誉分，来自 user_credit，无记录按 100 返回 */
    private Integer peerCreditScore;

    private String lastMessage;

    private LocalDateTime lastMessageTime;

    /** 当前用户在该会话的未读数（receiver_id = 我 AND is_read = 0） */
    private int unreadCount;

    private LocalDateTime createTime;
}
