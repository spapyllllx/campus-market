import request from './request'

/**
 * 分类接口（对应后端 CategoryController /categories/** 与 AdminCategoryController /admin/categories/**）
 */

/** 公开分类树（只含启用分类，无需登录；市场筛选与发布选分类共用） */
export function getCategoryTree() {
  return request.get('/categories/tree')
}

/** 管理员全量分类树（含停用，后台管理页用） */
export function getAdminCategoryTree() {
  return request.get('/admin/categories/tree')
}

/** 创建分类（管理员） */
export function createCategory(data) {
  return request.post('/admin/categories', data)
}

/** 修改分类（管理员） */
export function updateCategory(id, data) {
  return request.put(`/admin/categories/${id}`, data)
}

/** 删除分类（管理员）。被商品/子分类引用时后端返回 409，message 提示改用停用 */
export function deleteCategory(id) {
  return request.delete(`/admin/categories/${id}`)
}
