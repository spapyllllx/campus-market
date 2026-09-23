import request from './request'

/**
 * 评价接口（对应后端 ReviewController，P13 新增 · 接口契约 §8.11）
 *
 * 全部需要登录：
 *   POST  /reviews     创建评价（只收 tradeId + rating + content；reviewee/product 由后端从交易推导）
 *   GET   /reviews     我的评价列表（我是评价人或被评价人都算）
 *
 * role：written（我发表的）/ received（我收到的），不传 = 双向
 * rating：1~5 筛选；productId：按商品筛选（仍受"我的"约束）
 *
 * 重要：前端只能传 tradeId + rating + content，绝不能传被评价人（那是伪造漏洞，
 * 后端一律从交易推导 revieweeId）。能否评价看后端 TradeVO.canReview，前端不自行判断状态机。
 */
export function createReview(tradeId, rating, content) {
  return request.post('/reviews', { tradeId, rating, content })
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
