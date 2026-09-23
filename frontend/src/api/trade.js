import request from './request'

/**
 * 交易接口（对应后端 TradeController，P11 落地 · 接口契约 8.10）
 *
 * 全部需要登录：
 *   POST   /trades                     发起交易（必须带 conversationId + productId；仅买家）
 *   GET    /trades                     我的交易列表（买 / 卖双向，创建时间倒序分页）
 *   GET    /trades/{id}                交易详情（仅买卖双方）
 *   POST   /trades/{id}/accept         卖家确认（PENDING → ACCEPTED，商品置「交易中」）
 *   POST   /trades/{id}/start          进入交易（ACCEPTED → TRADING）
 *   POST   /trades/{id}/complete       完成（TRADING → COMPLETED，商品置「已售出」）
 *   POST   /trades/{id}/cancel         取消（PENDING/ACCEPTED/TRADING → CANCELLED）
 *
 * 服务端推导、前端不传：buyerId / sellerId / price / 目标状态。
 * 可操作态由后端给（TradeVO.canAccept / canStart / canComplete / canCancel），
 * 前端只按它显示按钮，不自行翻译状态机。
 */

/**
 * 发起交易。
 *
 * 为什么必须带 conversationId：交易要挂在"已存在的会话"上（「商品 → 沟通 → 交易」是一条连贯链路），
 * 后端从会话推导买卖双方，前端无法伪造。
 * productId 是交叉校验项：必须与会话绑定的商品一致，否则 409。
 *
 * @param {number} conversationId 会话 ID
 * @param {number} productId 商品 ID
 * @param {string} [remark] 买家留言（≤255 字）
 */
export function createTrade(conversationId, productId, remark) {
  return request.post('/trades', { conversationId, productId, remark })
}

/**
 * 我的交易列表（分页）。
 * @param {{pageNum?:number, pageSize?:number, role?:string, status?:string, productId?:number}} [params]
 *   role：initiated（我发起的）/ received（我收到的），不传 = 双向
 *   status：交易状态枚举名
 *   productId：只看某件商品的我的交易
 */
export function listTrades({ pageNum = 1, pageSize = 20, role, status, productId } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (role) query.set('role', role)
  if (status) query.set('status', status)
  if (productId !== undefined && productId !== null) query.set('productId', String(productId))
  return request.get('/trades', { params: query })
}

/** 交易详情 */
export function getTrade(tradeId) {
  return request.get(`/trades/${tradeId}`)
}

/** 卖家确认交易 */
export function acceptTrade(tradeId) {
  return request.post(`/trades/${tradeId}/accept`)
}

/** 卖家进入交易（线下交付开始） */
export function startTrade(tradeId) {
  return request.post(`/trades/${tradeId}/start`)
}

/** 完成交易（买卖任一方） */
export function completeTrade(tradeId) {
  return request.post(`/trades/${tradeId}/complete`)
}

/** 取消交易（买卖任一方，终态前） */
export function cancelTrade(tradeId, reason) {
  return request.post(`/trades/${tradeId}/cancel`, { reason })
}
