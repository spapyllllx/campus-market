import request from './request'

/**
 * 平台内沟通接口（对应后端 ConversationController，P10 落地 · 接口契约 8.9）
 *
 * 全部需要登录：
 *   POST   /conversations                 按商品创建 / 获取会话（幂等：重复调用返回同一会话）
 *   GET    /conversations                 我的会话列表（买 / 卖双向，按最后消息时间倒序分页）
 *   GET    /conversations/{id}/messages   会话消息（时间正序分页，只读不改库）
 *   POST   /conversations/{id}/messages   发消息（sender / receiver 由后端推导，前端不传）
 *   POST   /conversations/{id}/read       把"发给我的"未读消息标记已读
 */

/** 按商品发起或获取会话：成功返回 ConversationVO（含会话 id） */
export function startConversation(productId) {
  return request.post('/conversations', { productId })
}

/**
 * 我的会话列表（分页）。
 * @param {{pageNum?:number, pageSize?:number}} [params]
 */
export function listConversations({ pageNum = 1, pageSize = 20 } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  return request.get('/conversations', { params: query })
}

/**
 * 会话消息（时间正序，分页；只读，不自动已读）。
 * @param {number} conversationId
 * @param {{pageNum?:number, pageSize?:number}} [params]
 */
export function listMessages(conversationId, { pageNum = 1, pageSize = 50 } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  return request.get(`/conversations/${conversationId}/messages`, { params: query })
}

/** 发消息（content 为文本内容，最多 1000 字） */
export function sendMessage(conversationId, content) {
  return request.post(`/conversations/${conversationId}/messages`, { content })
}

/** 标记会话已读：把"发给我的"未读消息置为已读 */
export function markRead(conversationId) {
  return request.post(`/conversations/${conversationId}/read`)
}

/** 我的未读消息总数（2026-11-18 迭代九：主页导航红点数据源；跨全部会话合计） */
export function getUnreadCount() {
  return request.get('/conversations/unread-count')
}
