package com.campus.market.dto;

import lombok.Data;

/**
 * 发送消息请求 —— P10。仅文本（{@code msg_type = TEXT}）。
 *
 * <p>sender / receiver 一律由后端从会话推导，前端<b>不得</b>传 {@code receiverId}
 * （否则可伪造他人消息归属，违反资源权限规则）。
 */
@Data
public class MessageSendRequest {

    /** 消息文本内容 */
    private String content;
}
