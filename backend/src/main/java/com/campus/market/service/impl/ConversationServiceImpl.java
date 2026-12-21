package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.ConversationStartRequest;
import com.campus.market.dto.ConversationVO;
import com.campus.market.dto.MessageSendRequest;
import com.campus.market.dto.MessageVO;
import com.campus.market.entity.Conversation;
import com.campus.market.entity.Message;
import com.campus.market.entity.Product;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.mapper.ConversationMapper;
import com.campus.market.mapper.MessageMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.enums.ProductStatus;
import com.campus.market.service.ConversationService;
import com.campus.market.service.TradeService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 平台内沟通服务实现 —— P10（接口契约 §8.9）。
 *
 * <p>设计要点（与 §8.6 收藏接口同源）：
 * <ul>
 *   <li>权限由服务层硬校验，不依赖前端隐藏按钮；</li>
 *   <li>会话幂等由数据库唯一键 {@code uk_conv_product_buyer} 兜底（撞键回查，不写"先查再插"裸竞态）；</li>
 *   <li>发消息与"更新会话摘要"在同一事务内完成；</li>
 *   <li>sender / receiver 一律由会话推导，不接受前端传 receiverId；</li>
 *   <li>商品可见性复用 {@code ProductStatus#isPubliclyVisible()}，沟通接口不得成为绕过可见性的旁路。
 *       2026-11-18 起 TRADING 不再公开，但该商品**进行中交易的买家**（卖家已被上一条拦）仍需能继续沟通，
 *       参与方豁免由 {@code TradeService#isParticipantOfActiveTrade} 统一裁决。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class ConversationServiceImpl implements ConversationService {

    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final ProductMapper productMapper;
    private final UserMapper userMapper;
    private final UserCreditMapper userCreditMapper;
    /** 2026-11-18 起 TRADING 不再公开：active 交易参与方豁免的唯一裁决点 */
    private final TradeService tradeService;

    @Override
    @Transactional
    public ConversationVO startOrGet(ConversationStartRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (request == null || request.getProductId() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "商品ID不能为空");
        }
        Product product = productMapper.selectById(request.getProductId());
        if (product == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "商品不存在或已被删除");   // 410
        }
        if (Objects.equals(product.getUserId(), userId)) {
            throw new BusinessException(ResultCode.CONFLICT, "不能给自己的商品发起会话");      // 409
        }
        if (!product.getStatus().isPubliclyVisible()) {
            // TRADING（2026-11-18 起不再公开）：仅该商品进行中交易的买卖双方可继续沟通
            boolean tradingParticipant = product.getStatus() == ProductStatus.TRADING
                    && tradeService.isParticipantOfActiveTrade(product.getId(), userId);
            if (!tradingParticipant) {
                throw new BusinessException(ResultCode.CONFLICT,
                        "该商品当前状态为「" + product.getStatus().getLabel() + "」，暂不可沟通");  // 409
            }
        }

        Long buyerId = userId;            // 发起方恒为买家
        Long sellerId = product.getUserId();
        Conversation conv;
        try {
            conv = new Conversation();
            conv.setProductId(product.getId());
            conv.setBuyerId(buyerId);
            conv.setSellerId(sellerId);
            conversationMapper.insert(conv);
        } catch (DuplicateKeyException e) {
            // 同一买家对同一商品重复发起 → 回查已存在的会话返回，不报错、不新增行
            conv = conversationMapper.selectOne(new LambdaQueryWrapper<Conversation>()
                    .eq(Conversation::getProductId, product.getId())
                    .eq(Conversation::getBuyerId, buyerId));
        }
        return toVO(conv, userId);
    }

    @Override
    public PageResult<ConversationVO> listMine(PageQuery pageQuery) {
        Long userId = SecurityUtils.getCurrentUserId();
        long total = conversationMapper.selectCount(myWrapper(userId));
        if (total == 0) {
            return PageResult.empty(pageQuery.getPageNum(), pageQuery.getPageSize());
        }
        long offset = (pageQuery.getPageNum() - 1) * pageQuery.getPageSize();
        List<Conversation> list = conversationMapper.selectList(
                myWrapper(userId).last("ORDER BY last_message_time IS NULL, last_message_time DESC LIMIT "
                        + offset + ", " + pageQuery.getPageSize()));

        // 批量联查商品 / 对端用户 / 对端信誉，避免 N+1（列表不展示时为空 Map 兜底）
        Set<Long> productIds = list.stream().map(Conversation::getProductId).collect(Collectors.toSet());
        Set<Long> peerIds = list.stream().map(c -> peerIdOf(c, userId)).collect(Collectors.toSet());
        Map<Long, Product> productMap = productMapper
                .selectList(new LambdaQueryWrapper<Product>().in(Product::getId, productIds))
                .stream().collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));
        Map<Long, User> userMap = userMapper
                .selectList(new LambdaQueryWrapper<User>().in(User::getId, peerIds))
                .stream().collect(Collectors.toMap(User::getId, Function.identity(), (a, b) -> a));
        Map<Long, Integer> creditMap = userCreditMapper
                .selectList(new LambdaQueryWrapper<UserCredit>().in(UserCredit::getUserId, peerIds))
                .stream().collect(Collectors.toMap(UserCredit::getUserId,
                        c -> c.getCreditScore() == null ? 100 : c.getCreditScore(), (a, b) -> a));

        List<ConversationVO> vos = list.stream().map(c -> {
            Long peerId = peerIdOf(c, userId);
            User peer = userMap.get(peerId);
            Product p = productMap.get(c.getProductId());
            ConversationVO vo = new ConversationVO();
            vo.setId(c.getId());
            vo.setProductId(c.getProductId());
            vo.setBuyerId(c.getBuyerId());
            vo.setSellerId(c.getSellerId());
            vo.setPeerId(peerId);
            vo.setPeerNickname(peer == null ? null : peer.getNickname());
            vo.setPeerCreditScore(creditMap.getOrDefault(peerId, 100));
            vo.setProductTitle(p == null ? null : p.getTitle());
            vo.setProductCover(p == null ? null : p.getCoverImage());
            vo.setLastMessage(c.getLastMessage());
            vo.setLastMessageTime(c.getLastMessageTime());
            vo.setCreateTime(c.getCreateTime());
            vo.setUnreadCount(unreadCount(c.getId(), userId));
            return vo;
        }).collect(Collectors.toList());

        return new PageResult<>(vos, total, pageQuery.getPageNum(), pageQuery.getPageSize());
    }

    @Override
    public PageResult<MessageVO> listMessages(Long conversationId, PageQuery pageQuery) {
        Long userId = SecurityUtils.getCurrentUserId();
        Conversation conv = requireExistingConversation(conversationId);
        requireParticipant(conv, userId);   // 非参与方 → 403

        long total = messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId));
        long offset = (pageQuery.getPageNum() - 1) * pageQuery.getPageSize();
        List<Message> list = messageMapper.selectList(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .orderByAsc(Message::getCreateTime)
                .last("LIMIT " + offset + ", " + pageQuery.getPageSize()));

        // GET 保持只读：不在此处标记已读（已读由前端显式调 /read 完成）
        List<MessageVO> vos = list.stream().map(MessageVO::from).collect(Collectors.toList());
        return new PageResult<>(vos, total, pageQuery.getPageNum(), pageQuery.getPageSize());
    }

    @Override
    @Transactional
    public MessageVO sendMessage(Long conversationId, MessageSendRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (request == null || request.getContent() == null || request.getContent().trim().isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "消息内容不能为空");
        }
        String content = request.getContent().trim();
        if (content.length() > 1000) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "消息内容过长（最多 1000 字）");
        }

        Conversation conv = requireExistingConversation(conversationId);
        requireParticipant(conv, userId);   // 非参与方 → 403

        // receiver 由会话推导（sender = 当前用户，receiver = 对端），不接受前端传 receiverId
        Long peerId = peerIdOf(conv, userId);

        Message msg = new Message();
        msg.setConversationId(conv.getId());
        msg.setSenderId(userId);
        msg.setReceiverId(peerId);
        msg.setContent(content);
        msg.setMsgType("TEXT");
        msg.setIsRead(0);
        messageMapper.insert(msg);

        // 同事务更新会话摘要（原子更新，不"读出来 +1 再写回"）
        conv.setLastMessage(content);
        conv.setLastMessageTime(LocalDateTime.now());
        conversationMapper.updateById(conv);

        return MessageVO.from(msg);
    }

    @Override
    @Transactional
    public void markRead(Long conversationId) {
        Long userId = SecurityUtils.getCurrentUserId();
        Conversation conv = requireExistingConversation(conversationId);
        requireParticipant(conv, userId);

        // 只把"发给我的"未读消息置为已读
        Message upd = new Message();
        upd.setIsRead(1);
        messageMapper.update(upd, new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .eq(Message::getReceiverId, userId)
                .eq(Message::getIsRead, 0));
    }

    /**
     * 我的未读消息总数（2026-11-18 迭代九：主页红点数据源）。
     *
     * <p>口径与 {@link #markRead} 完全一致：只数 {@code receiver_id = 我 且 is_read = 0} 的
     * message 行——"发给我的、还没读的"。不区分会话（跨全部会话合计），
     * 前端拿它渲染导航红点；用户点进对应会话并调已读接口后自然回落。
     */
    @Override
    public long unreadCount() {
        Long userId = SecurityUtils.getCurrentUserId();
        return messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                .eq(Message::getReceiverId, userId)
                .eq(Message::getIsRead, 0));
    }

    // ---------- 私有辅助 ----------

    private LambdaQueryWrapper<Conversation> myWrapper(Long userId) {
        return new LambdaQueryWrapper<Conversation>()
                .and(w -> w.eq(Conversation::getBuyerId, userId).or().eq(Conversation::getSellerId, userId));
    }

    private Conversation requireExistingConversation(Long conversationId) {
        Conversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(ResultCode.DATA_NOT_EXIST, "会话不存在或已被删除");   // 410
        }
        return conv;
    }

    private void requireParticipant(Conversation conv, Long userId) {
        if (!Objects.equals(conv.getBuyerId(), userId) && !Objects.equals(conv.getSellerId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权访问该会话");               // 403
        }
    }

    private Long peerIdOf(Conversation conv, Long userId) {
        return Objects.equals(conv.getBuyerId(), userId) ? conv.getSellerId() : conv.getBuyerId();
    }

    private int unreadCount(Long conversationId, Long userId) {
        return Math.toIntExact(messageMapper.selectCount(new LambdaQueryWrapper<Message>()
                .eq(Message::getConversationId, conversationId)
                .eq(Message::getReceiverId, userId)
                .eq(Message::getIsRead, 0)));
    }

    private ConversationVO toVO(Conversation conv, Long userId) {
        Long peerId = peerIdOf(conv, userId);
        User peer = userMapper.selectById(peerId);
        Product p = productMapper.selectById(conv.getProductId());

        ConversationVO vo = new ConversationVO();
        vo.setId(conv.getId());
        vo.setProductId(conv.getProductId());
        vo.setBuyerId(conv.getBuyerId());
        vo.setSellerId(conv.getSellerId());
        vo.setPeerId(peerId);
        vo.setPeerNickname(peer == null ? null : peer.getNickname());
        vo.setPeerCreditScore(creditScoreOf(peerId));
        vo.setProductTitle(p == null ? null : p.getTitle());
        vo.setProductCover(p == null ? null : p.getCoverImage());
        vo.setLastMessage(conv.getLastMessage());
        vo.setLastMessageTime(conv.getLastMessageTime());
        vo.setCreateTime(conv.getCreateTime());
        vo.setUnreadCount(unreadCount(conv.getId(), userId));
        return vo;
    }

    private Integer creditScoreOf(Long userId) {
        UserCredit uc = userCreditMapper.selectOne(
                new LambdaQueryWrapper<UserCredit>().eq(UserCredit::getUserId, userId));
        return uc == null ? 100 : (uc.getCreditScore() == null ? 100 : uc.getCreditScore());
    }
}
