package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 会话消息实体 —— 表 message。
 *
 * <p>P10 只做最小可用沟通：文本为主，预留 IMAGE / SYSTEM 类型。
 * 不追求即时通讯（无 WebSocket），页面采用轮询或手动刷新。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("message")
public class Message extends BaseEntity {

    private Long conversationId;

    private Long senderId;

    private Long receiverId;

    private String content;

    /** TEXT / IMAGE / SYSTEM */
    private String msgType;

    /** 0-未读 1-已读 */
    private Integer isRead;
}
