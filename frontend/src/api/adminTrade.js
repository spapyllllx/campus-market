import request from './request'

/**
 * 管理员 - 交易违约处理接口（对应后端 AdminTradeController，2026-11-18 违约与售后处理 L1）。
 *
 * 契约见 docs/接口契约.md §8.14。两条：
 *  - `GET  /admin/transactions`              全部交易（按 status / cancelType / breachConfirmed 筛）
 *  - `POST /admin/transactions/{id}/breach`  确认违约 → 对违约方扣信誉分
 *
 * 权限：全部要求管理员（后端 /admin/** 路径级 hasRole + 方法内 requireAdmin 双保险，非管理员 403）。
 * 提示语一律用后端 message 原文（responseMessage），前端不自行拼"已扣分/已确认"的文案。
 */

/**
 * 管理员交易列表（分页，创建时间倒序）。
 *
 * @param {object} params
 * @param {number} [params.pageNum=1]
 * @param {number} [params.pageSize=10]
 * @param {string} [params.status]          交易状态枚举名（支持逗号分隔多值）
 * @param {string} [params.cancelType]      MUTUAL / BREACH；传 BREACH 即"违约申报列表"
 * @param {boolean} [params.breachConfirmed] 仅 cancelType 非空时生效：false=待处理、true=已确认
 */
export function listAdminTrades({
  pageNum = 1,
  pageSize = 10,
  status = '',
  cancelType = '',
  breachConfirmed = null
} = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (status) query.set('status', status)
  if (cancelType) query.set('cancelType', cancelType)
  if (breachConfirmed !== null && breachConfirmed !== undefined) {
    query.set('breachConfirmed', String(breachConfirmed))
  }
  return request.get('/admin/transactions', { params: query })
}

/**
 * 确认交易违约（扣违约方信誉分）。
 *
 * 前提：交易已取消且 cancelType=BREACH（用户申报过）。
 * 重复确认 → 409（同一交易违约只判定一次）；非管理员 → 403。
 *
 * @param {number} tradeId 交易 ID
 */
export function confirmBreach(tradeId) {
  return request.post(`/admin/transactions/${tradeId}/breach`)
}

/**
 * 驳回违约申报（2026-11-19 新增）—— 判定申报不成立，让误报出队。
 * 清空申报记录；已确认扣分的不可驳回（409）；驳回后当事人可重新申报。
 *
 * @param {number} tradeId 交易 ID
 */
export function rejectBreach(tradeId) {
  return request.post(`/admin/transactions/${tradeId}/breach/reject`)
}

/** 信誉分调整日志（分页，创建时间倒序）—— 用来核对"扣了多少分、为什么扣" */
export function listCreditLogs({ pageNum = 1, pageSize = 10, userId = '', refType = '', refId = '' } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (userId) query.set('userId', String(userId))
  if (refType) query.set('refType', refType)
  if (refId) query.set('refId', String(refId))
  return request.get('/admin/credit-logs', { params: query })
}

/**
 * 违约证据列表（2026-11-20）：用户补充的文字 + 截图，按提交时间正序。
 * 每条带提交人昵称与其交易角色（买家/卖家）。
 *
 * @param {number} tradeId 交易 ID
 */
export function listTradeEvidence(tradeId) {
  return request.get(`/admin/transactions/${tradeId}/evidence`)
}

/**
 * 双方会话沟通记录（2026-11-20，只读）：交易由会话发起，判定违约时还原"双方之前到底怎么说的"。
 * 按时间正序、最多 200 条；管理员只读（后端不标已读、不提供插话入口）。
 *
 * @param {number} tradeId 交易 ID
 */
export function listTradeMessages(tradeId) {
  return request.get(`/admin/transactions/${tradeId}/messages`)
}
