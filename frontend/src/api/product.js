import request from './request'

/**
 * 商品基础接口（对应后端 ProductController /products/**，P3 骨架版）
 *
 * P3 边界：发布即草稿（DRAFT），审核流程 P7/P8 开启；
 * 公开市场列表 / 搜索 / 筛选在 P5 开放。
 */

/** 发布商品（保存为草稿） */
export function createProduct(data) {
  return request.post('/products', data)
}

/** 我的商品列表（分页，可按状态筛选） */
export function listMyProducts(params) {
  return request.get('/products/my', { params })
}

/** 商品详情（P3 骨架：本人或管理员可见） */
export function getProductDetail(id) {
  return request.get(`/products/${id}`)
}

/** 编辑商品（交易中 / 已售出不可编辑） */
export function updateProduct(id, data) {
  return request.put(`/products/${id}`, data)
}

/** 删除商品（逻辑删除；交易中 / 已售出不可删除） */
export function deleteProduct(id) {
  return request.delete(`/products/${id}`)
}
