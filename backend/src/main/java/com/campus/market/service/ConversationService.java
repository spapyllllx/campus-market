package com.campus.market.service;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.dto.ConversationStartRequest;
import com.campus.market.dto.ConversationVO;
import com.campus.market.dto.MessageSendRequest;
import com.campus.market.dto.MessageVO;

/**
 * 平台内沟通服务 —— P10（接口契约 §8.9）。
 *
 * <p>会话与消息是买卖双方的"商谈上下文"，是 P11 交易的前置。
 * 本服务只做确定性业务（创建/查询/发消息/已读），不引入任何 AI 或即时通讯。
 */
public interface ConversationService {

    /** 按商品创建或获取会话（幂等：重复请求返回同一条） */
    ConversationVO startOrGet(ConversationStartRequest request);

    /** 我的会话列表（我是买家或卖家都算），按最后消息时间倒序分页 */
    PageResult<ConversationVO> listMine(PageQuery pageQuery);

    /** 某会话的消息（时间正序，分页，只读不改库） */
    PageResult<MessageVO> listMessages(Long conversationId, PageQuery pageQuery);

    /** 发消息：写 message 行 + 同事务更新 conversation.last_message / last_message_time */
    MessageVO sendMessage(Long conversationId, MessageSendRequest request);

    /** 把该会话中"发给我的"消息标记已读 */
    void markRead(Long conversationId);

    /**
     * 我的未读消息总数（2026-11-18 迭代九：主页红点数据源）——
     * receiver_id = 当前用户 且 is_read = 0 的 message 行数。
     */
    long unreadCount();
}
