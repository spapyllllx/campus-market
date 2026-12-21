import request from './request'

/**
 * 评价接口（对应后端 ReviewController，P13 新增 · 接口契约 §8.11）
 *
 * 全部需要登录：
 *   POST  /reviews     创建评价（只收 tradeId + rating + content + images；
 *                      reviewee/product 由后端从交易推导，晒图 ≤3 张且必须是本站 /api/uploads/ 地址）
 *   GET   /reviews     我的评价列表（我是评价人或被评价人都算）
 *
 * role：written（我发表的）/ received（我收到的），不传 = 双向
 * rating：1~5 筛选；productId：按商品筛选（仍受"我的"约束）
 *
 * 重要：前端只能传 tradeId + rating + content + images，绝不能传被评价人（那是伪造漏洞，
 * 后端一律从交易推导 revieweeId）。能否评价看后端 TradeVO.canReview，前端不自行判断状态机。
 */
/**
 * 创建评价（2026-11-18 起支持晒图）。
 * @param {number} tradeId 交易 ID（必填）
 * @param {number} rating  1~5（必填）
 * @param {string} [content] 评价内容（选填，≤500 字）
 * @param {string[]} [images] 晒图 URL 数组（选填，≤3 张；须为先经 POST /products/images 上传拿到的本站地址，
 *                            外链会被后端 400 拒收）
 */
export function createReview(tradeId, rating, content, images = []) {
  const payload = { tradeId, rating }
  const text = (content || '').trim()
  if (text) payload.content = text
  const urls = (images || []).filter(Boolean)
  if (urls.length) payload.images = urls
  return request.post('/reviews', payload)
}

/**
 * 修改自己的评价（2026-11-18 新增，PUT /reviews/{id}）。
 * 仅评价人本人；交易与被评价人不可改（后端沿用原记录）；
 * rating 1~5 必填，content/images 校验口径与创建一致（内容同样过自动审核）。
 */
export function updateReview(reviewId, rating, content, images = []) {
  const payload = { rating }
  const text = (content || '').trim()
  if (text) payload.content = text
  const urls = (images || []).filter(Boolean)
  if (urls.length) payload.images = urls
  return request.put(`/reviews/${reviewId}`, payload)
}

/**
 * 删除自己的评价（2026-11-18 新增，DELETE /reviews/{id}）。
 * 逻辑删除；删除后该评价对被评价人信誉分的贡献消失；
 * 注意：删除后不可对同一笔交易重新评价（后端唯一键拒绝，防刷分）。
 */
export function deleteReview(reviewId) {
  return request.delete(`/reviews/${reviewId}`)
}

/**
 * 我的评价列表（分页）。
 * @param {{pageNum?:number, pageSize?:number, role?:string, rating?:number, productId?:number}} [params]
 */
export function listReviews({ pageNum = 1, pageSize = 10, role, rating, productId } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  if (role) query.set('role', role)
  if (rating) query.set('rating', String(rating))
  if (productId !== undefined && productId !== null) query.set('productId', String(productId))
  return request.get('/reviews', { params: query })
}
