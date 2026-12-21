import request from './request'

/**
 * 交易接口（对应后端 TradeController，P11 落地 · 接口契约 8.10）
 *
 * 全部需要登录：
 *   POST   /trades                     发起交易（必须带 conversationId + productId；仅买家）
 *   GET    /trades                     我的交易列表（买 / 卖双向，创建时间倒序分页）
 *   GET    /trades/{id}                交易详情（仅买卖双方）
 *   POST   /trades/{id}/accept         卖家确认（PENDING → TRADING，商品置「交易中」；
 *                                      2026-11-18 状态机简化，不再经过 ACCEPTED）
 *   POST   /trades/{id}/complete       完成（TRADING → COMPLETED，商品置「已售出」；存量 ACCEPTED 同样放行）
 *   POST   /trades/{id}/cancel         取消（PENDING/ACCEPTED/TRADING → CANCELLED）
 *
 * （原 POST /trades/{id}/start 已随状态机简化删除。）
 *
 * 服务端推导、前端不传：buyerId / sellerId / price / 目标状态。
 * 可操作态由后端给（TradeVO.canAccept / canComplete / canCancel），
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

/**
 * 模拟支付（2026-11-18 迭代十）：仅买家，TRADING/ACCEPTED 且未支付可付。
 * @param {number} tradeId
 * @param {'WECHAT'|'ALIPAY'|'CAMPUS_CARD'} payMethod 支付方式
 */
export function payTrade(tradeId, payMethod) {
  return request.post(`/trades/${tradeId}/pay`, { payMethod })
}

/** 完成交易（买卖任一方） */
export function completeTrade(tradeId) {
  return request.post(`/trades/${tradeId}/complete`)
}

/** 取消交易（买卖任一方，终态前） */
export function cancelTrade(tradeId, reason) {
  return request.post(`/trades/${tradeId}/cancel`, { reason })
}

/**
 * 举报违约（2026-11-18 违约与售后处理）：取消交易并把本次取消标记为「违约取消」。
 *
 * 复用取消接口 `POST /trades/{id}/cancel`，多带一个 breachParty —— 后端据此
 * 置 cancel_type=BREACH 并记录违约方与原因（接口契约 §8.10.9）。
 *
 * **本接口不扣信誉分**：申报只是记录，扣分要等管理员在后台确认（§8.14）。
 * 只有卖家已确认（TRADING / 存量 ACCEPTED）的交易才能申报；
 * PENDING（卖家还没确认）带 breachParty 会被后端 409 拒绝。
 *
 * @param {number} tradeId 交易 ID
 * @param {'BUYER'|'SELLER'} breachParty 违约方
 * @param {string} [reason] 违约原因 / 情况说明（≤255 字）
 */
export function reportBreach(tradeId, breachParty, reason) {
  return request.post(`/trades/${tradeId}/cancel`, { breachParty, reason })
}

/**
 * 售后违约申报（2026-11-19，契约 §8.10.10）：交易已完成（买家已支付并确认收货）后，
 * 任一方申报"货不对板 / 虚假发货 / 到手刀"等违约情形。
 * 申报只落记录（不改交易状态、不动商品、不扣分），扣分由管理员在后台违约工作台确认。
 *
 * @param {number} tradeId 交易 ID
 * @param {string} breachParty 违约方枚举：BUYER / SELLER
 * @param {string} reason 情况说明（必填，≤255 字）
 */
export function declareAfterSale(tradeId, breachParty, reason) {
  return request.post(`/trades/${tradeId}/after-sale`, { breachParty, reason })
}

/**
 * 违约/售后证据补充（2026-11-20）：申报违约后，买卖任一方追加证据（文字必填 + 截图选填 ≤3 张）。
 * 每方每交易最多 5 条；证据只是管理员判定参考，不改交易状态、不动信誉分。
 *
 * @param {number} tradeId 交易 ID
 * @param {string} content 证据说明（必填，≤500 字）
 * @param {string[]} [images] 证据图片 URL 数组（选填 ≤3 张，须先经 uploadImage 上传拿本站地址）
 */
export function addEvidence(tradeId, content, images = []) {
  return request.post(`/trades/${tradeId}/evidence`, { content, images })
}

/** 查看本笔交易的证据列表（仅交易参与方，提交时间正序） */
export function listEvidence(tradeId) {
  return request.get(`/trades/${tradeId}/evidence`)
}

/**
 * 交易下架提醒（2026-11-20 迭代十五，契约 §8.10.11）：
 * 我参与中（待确认/交易中）但商品已被下架（卖家自主 / 管理员违规 / 举报成立）的交易。
 * App.vue 30s 轮询本接口，弹 ElNotification 提醒；返回轻量列表（非 TradeVO 分页）。
 */
export function listOffShelfAlerts() {
  return request.get('/trades/off-shelf-alerts')
}
