import request from './request'

/**
 * 收藏接口（对应后端 FavoriteController，P6 落地 · 接口契约 8.6）
 *
 * 三个接口全部需要登录：
 *   POST   /products/{id}/favorite   收藏（幂等）
 *   DELETE /products/{id}/favorite   取消收藏（幂等）
 *   GET    /favorites                我的收藏（分页）
 *
 * 写接口都返回**更新后的商品详情**（ProductVO），所以页面拿到结果后直接替换本地对象即可，
 * 不需要再刷新一次详情 —— 这既少一次请求，也避免了"收藏数短暂显示旧值"的视觉抖动。
 */

/** 收藏商品（重复收藏也返回成功，不会产生第二条记录） */
export function addFavorite(productId) {
  return request.post(`/products/${productId}/favorite`)
}

/** 取消收藏（未收藏时同样返回成功） */
export function removeFavorite(productId) {
  return request.delete(`/products/${productId}/favorite`)
}

/**
 * 我的收藏（分页，按收藏时间倒序）。
 *
 * 商品后续下架 / 售出 / 退回审核时条目仍会返回（不会被隐藏），
 * 此时 `unavailableReason` 非空，页面应渲染成置灰不可点击的卡片。
 *
 * @param {object} params
 * @param {number} [params.pageNum=1]
 * @param {number} [params.pageSize=12]
 */
export function listMyFavorites({ pageNum = 1, pageSize = 12 } = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(pageNum))
  query.set('pageSize', String(pageSize))
  return request.get('/favorites', { params: query })
}
