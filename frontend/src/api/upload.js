import request from './request'

/**
 * 图片上传接口（对应后端 ProductImageController，P4）
 *
 * 两个入口的差别：
 *   - uploadImage           通用上传：只落盘、返回 URL，不绑定商品 → 发布页用
 *   - uploadProductImage    上传并挂到指定商品的相册 → 「我的商品」快捷加图用
 *
 * 两处都必须显式声明 multipart/form-data：
 * request 实例的默认头是 application/json，不覆盖的话后端会因为
 * 拿不到 multipart boundary 直接报 400（"请求体格式不正确"）。
 * axios 在浏览器端遇到 FormData 时会把 Content-Type 交回浏览器设置（自动补 boundary），
 * 所以这里写死也是安全的。
 */

/** 上传一张图片，返回 { url, originalName, size } */
export function uploadImage(file) {
  const form = new FormData()
  form.append('file', file)
  return request.post('/products/images', form, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

/** 上传一张图片并追加到指定商品的相册，返回更新后的商品详情 */
export function uploadProductImage(productId, file) {
  const form = new FormData()
  form.append('file', file)
  return request.post(`/products/${productId}/images`, form, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}
