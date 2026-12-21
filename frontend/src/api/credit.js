import request from './request'

/**
 * 信誉接口（对应后端 UserController，P14 新增 · 接口契约 §8.12）
 *
 * 只有一个只读接口：
 *   GET /users/{id}/credit   查信誉明细（信誉分 + 收到评价 / 平均分 / 好评差评 / 交易统计）
 *
 * 重要：**信誉分没有任何写入入口**（无 POST / PUT，也不接受请求体）。
 * 分数由后端按收到的评价全量重算：5星+2 / 4星+1 / 3星0 / 2星-1 / 1星-2，基准 100，范围 0~100。
 * 前端只负责展示，任何"改分"的企图在接口层就不存在。
 */
export function getCredit(userId) {
  return request.get(`/users/${userId}/credit`)
}

/**
 * 信誉分加分 / 扣分明细（2026-11-19 新增，spapy 要求）。
 *
 * GET /users/{id}/credit-logs —— **仅本人或管理员**可查（他人访问 403）。
 * 返回按时间倒序的合并明细：交易评价加减分（按当前事实即时推导，改评/删评后随之更新）
 * + 交易违约扣分（credit_log 事实表）。字段见后端 CreditLogVO：
 * { source, sourceLabel, delta, rating, description, refType, refId, createTime }
 */
export function getCreditChangeLogs(userId) {
  return request.get(`/users/${userId}/credit-logs`)
}
