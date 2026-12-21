package com.campus.market.controller;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.Result;
import com.campus.market.dto.ConversationStartRequest;
import com.campus.market.dto.ConversationVO;
import com.campus.market.dto.MessageSendRequest;
import com.campus.market.dto.MessageVO;
import com.campus.market.service.ConversationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台内沟通接口 —— P10（接口契约 §8.9）。
 *
 * <p>五个接口：创建/获取会话、我的会话列表、会话消息（只读）、发消息、标记已读。
 *
 * <p><b>鉴权</b>：全部走普通 {@code anyRequest().authenticated()}，不新增白名单、不动
 * {@code SecurityConfig}（见 §九 P10 补充）。资源归属由服务层 {@code SecurityUtils} 硬校验。
 *
 * <p><b>Controller 零业务判断</b>（总指令第二十九条）：只绑定参数、套统一返回、把服务层定好的结果翻成提示文案。
 * 是否可发起会话、是否参与方、幂等、同事务更新会话摘要，全部在服务层。
 */
@RestController
@RequestMapping("/conversations")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationService conversationService;

    /**
     * 按商品创建或获取会话（幂等：重复请求返回同一条，不报错、不新增行）。
     * <pre>POST /api/conversations  body: {"productId": 123}</pre>
     */
    @PostMapping
    public Result<ConversationVO> start(@RequestBody ConversationStartRequest request) {
        return Result.ok("已发起会话", conversationService.startOrGet(request));
    }

    /**
     * 我的会话列表（我是买家或卖家都算），按最后消息时间倒序分页。
     * <pre>GET /api/conversations?pageNum=1&amp;pageSize=10</pre>
     */
    @GetMapping
    public Result<PageResult<ConversationVO>> list(PageQuery pageQuery) {
        return Result.ok(conversationService.listMine(pageQuery));
    }

    /**
     * 某会话的消息（时间正序，分页）。
     * <b>只读接口：不标记已读</b>；已读由前端进入聊天页后显式调 {@code POST /{id}/read} 完成。
     */
    @GetMapping("/{id}/messages")
    public Result<PageResult<MessageVO>> messages(@PathVariable Long id, PageQuery pageQuery) {
        return Result.ok(conversationService.listMessages(id, pageQuery));
    }

    /**
     * 发消息：写 message 行 + 同事务更新 conversation.last_message / last_message_time。
     * sender / receiver 由后端推导，不接受前端传 receiverId。
     */
    @PostMapping("/{id}/messages")
    public Result<MessageVO> send(@PathVariable Long id, @RequestBody MessageSendRequest request) {
        return Result.ok("消息已发送", conversationService.sendMessage(id, request));
    }

    /**
     * 把该会话中"发给我的"消息标记已读（显式调用，GET 详情不自动改库）。
     */
    @PostMapping("/{id}/read")
    public Result<Void> read(@PathVariable Long id) {
        conversationService.markRead(id);
        return Result.ok("已标记为已读", null);
    }

    /**
     * 我的未读消息总数（2026-11-18 迭代九：主页导航红点数据源）。
     * <pre>GET /api/conversations/unread-count</pre>
     * 口径：receiver_id = 当前用户 且 is_read = 0（跨全部会话合计）。
     * <b>注意路由位置</b>：必须放在 {@code /{id}/...} 语义可覆盖之前没有冲突
     * ——本路径是字面量 "unread-count"，不会被 {id} 吃掉（{id} 的接口都是两段路径）。
     */
    @GetMapping("/unread-count")
    public Result<Long> unreadCount() {
        return Result.ok(conversationService.unreadCount());
    }
}
