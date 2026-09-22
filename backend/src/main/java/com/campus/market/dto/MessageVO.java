package com.campus.market.dto;

import com.campus.market.entity.Message;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 消息视图对象 —— P10。
 */
@Data
public class MessageVO {

    private Long id;

    private Long conversationId;

    private Long senderId;

    private Long receiverId;

    private String content;

    private String msgType;

    private Integer isRead;

    private LocalDateTime createTime;

    public static MessageVO from(Message message) {
        MessageVO vo = new MessageVO();
        vo.setId(message.getId());
        vo.setConversationId(message.getConversationId());
        vo.setSenderId(message.getSenderId());
        vo.setReceiverId(message.getReceiverId());
        vo.setContent(message.getContent());
        vo.setMsgType(message.getMsgType());
        vo.setIsRead(message.getIsRead());
        vo.setCreateTime(message.getCreateTime());
        return vo;
    }
}
