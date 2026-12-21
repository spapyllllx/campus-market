import request from './request'

/**
 * 举报接口（对应后端 ReportController / AdminReportController，2026-11-18 举报功能）。
 *
 * 契约见 docs/接口契约.md §8.15。与交易违约的分工：
 *  - **交易违约**：交易内不按约履行（放鸽子/反悔/货不对板）→ 管理员确认 → 扣信誉分；
 *  - **举报**：商品本身有问题（虚假信息/违禁品/价格欺诈/骚扰）→ 管理员处理 → 成立则下架商品。
 *
 * 举报**不会立刻下架商品**：只落一条「待处理」记录，是否下架由管理员处理。
 */

/** 举报原因类型（与后端 ReportReasonType 一一对应；中文由后端下发 reasonTypeLabel，此处只用于下拉选项） */
export const REPORT_REASON_OPTIONS = [
  { value: 'FAKE_INFO', label: '虚假信息（图文不符 / 夸大描述）' },
  { value: 'PROHIBITED', label: '违禁品 / 不允许交易的物品' },
  { value: 'PRICE_FRAUD', label: '价格欺诈（虚标原价 / 诱导加价）' },
  { value: 'HARASSMENT', label: '骚扰辱骂' },
  { value: 'OTHER', label: '其他（请在说明里写清楚）' }
]

/**
 * 举报商品。
 *
 * @param {number} productId 被举报的商品 ID
 * @param {string} reasonType FAKE_INFO / PROHIBITED / PRICE_FRAUD / HARASSMENT / OTHER
 * @param {string} [description] 补充说明（≤500 字）
 */
export function createReport(productId, reasonType, description) {
  return request.post('/reports', { productId, reasonType, description })
}

/**
 * 管理员举报列表（分页，创建时间倒序）。
 *
 * @param {object} params
 * @param {number} [params.pageNum=1]
 * @param {number} [params.pageSize=10]
 * @param {string} [params.status]     PENDING / ACCEPTED / REJECTED
 * @param {string} [params.reasonType] 举报原因类型
 */
export function listAdminReports({ pageNum = 1, pageSize = 10, status = '', reasonType = '' } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (status) query.set('status', status)
  if (reasonType) query.set('reasonType', reasonType)
  return request.get('/admin/reports', { params: query })
}

/**
 * 处理举报（仅管理员）。
 *
 * @param {number} reportId 举报 ID
 * @param {'ACCEPT'|'REJECT'} action ACCEPT=举报成立（商品下架）/ REJECT=举报不成立（商品不变）
 * @param {string} [note] 处理备注
 */
export function handleReport(reportId, action, note) {
  return request.post(`/admin/reports/${reportId}/handle`, { action, note })
}
