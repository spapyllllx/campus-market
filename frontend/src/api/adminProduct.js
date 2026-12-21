import request from './request'

/**
 * 管理员商品管理接口（对应后端 AdminProductController /admin/products/**，2026-11-19 新增板块）。
 *
 * 背景（spapy 截图反馈）：此前后台没有全量商品的浏览与处置入口 ——
 * 待复核队列只收 MANUAL_REVIEW 商品，一个**已上架**的问题商品（如实测混进平台的违禁求购帖）
 * 管理员既看不到也下不了架。本模块补的就是这个洞。
 *
 * 职责边界：商品管理 ≠ 商品审核 —— 人工通过/拒绝仍走 adminAudit.js；
 * 本模块只有「浏览全量商品」与「违规下架（理由必填）」两个动作。
 */

/**
 * 全量商品列表（分页）。
 *
 * @param {object} params
 * @param {number} [params.pageNum=1]
 * @param {number} [params.pageSize=10]
 * @param {string} [params.keyword] 标题模糊搜索
 * @param {string} [params.status]  状态过滤（ProductStatus 枚举原值）
 * @param {string} [params.type]    类型过滤：SALE / WANT
 * @param {number} [params.userId]  按发布者过滤
 */
export function listAdminProducts({ pageNum = 1, pageSize = 10, keyword = '', status = '', type = '', userId = '' } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (keyword) query.set('keyword', keyword)
  if (status) query.set('status', status)
  if (type) query.set('type', type)
  if (userId) query.set('userId', String(userId))
  return request.get('/admin/products', { params: query })
}

/**
 * 违规下架（ON_SALE → OFF_SHELF）。理由必填（后端 400 兜底），
 * 会以「管理员下架：<理由>」展示给发布者的「我的发布」。
 *
 * @param {number} id 商品ID
 * @param {string} reason 下架理由
 */
export function offShelfAdminProduct(id, reason) {
  return request.post(`/admin/products/${id}/off-shelf`, { reason })
}
