import request from './request'

/**
 * 管理员审核工作台接口（对应后端 AdminAuditController /admin/audits/**，P9 新增）。
 *
 * 契约见 docs/接口契约.md §8.8。三条只读 + 两个人工复核动作：
 *  - 全部要求管理员角色（前端路由守卫只是体验层，真正的权限校验在后端：非管理员 403）；
 *  - 人工通过 / 拒绝的提示语一律用后端 message 原文（统一挂在 responseMessage 上），
 *    前端不得自行拼"审核通过/拒绝"的文案（总指令第二十七条）。
 */

/**
 * 待复核队列（`MANUAL_REVIEW` 商品，分页，按进入复核时间倒序）。
 *
 * @param {object} params
 * @param {number} [params.pageNum=1]
 * @param {number} [params.pageSize=10]
 * @param {string} [params.keyword] 按商品标题模糊匹配
 */
export function listPendingAudits({ pageNum = 1, pageSize = 10, keyword = '' } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (keyword) query.set('keyword', keyword)
  return request.get('/admin/audits/pending', { params: query })
}

/**
 * 审核历史（`product_audit` 全量：AI 行 + 人工行）。
 *
 * @param {object} params
 * @param {string} [params.auditResult]     PASS / REJECT / MANUAL_REVIEW
 * @param {string} [params.auditSource]     AI / MANUAL
 * @param {number} [params.manualReviewed]  0 / 1
 * @param {string} [params.keyword]         按审核当时的商品名称快照匹配
 */
export function listAuditHistory({
  pageNum = 1,
  pageSize = 10,
  auditResult = '',
  auditSource = '',
  manualReviewed = '',
  keyword = ''
} = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (auditResult) query.set('auditResult', auditResult)
  if (auditSource) query.set('auditSource', auditSource)
  if (manualReviewed !== '' && manualReviewed !== null && manualReviewed !== undefined) {
    query.set('manualReviewed', String(manualReviewed))
  }
  if (keyword) query.set('keyword', keyword)
  return request.get('/admin/audits/history', { params: query })
}

/**
 * 某商品历次 Agent 审核日志（只读，含 rawOutput 模型原始输出与 ERROR 记录）。
 * 复核对话框里"AI 到底输出了什么"靠它 —— 这是追溯的唯一原始依据。
 */
export function listAgentLogs(productId) {
  return request.get(`/admin/audits/${productId}/logs`)
}

/** 人工复核通过：商品转在售并进公开市场（comment 可选） */
export function approveAudit(productId, comment) {
  return request.post(`/admin/audits/${productId}/approve`, { comment })
}

/** 人工复核拒绝：商品不公开，reject_reason = 复核意见原文（comment 必填） */
export function rejectAudit(productId, comment) {
  return request.post(`/admin/audits/${productId}/reject`, { comment })
}
