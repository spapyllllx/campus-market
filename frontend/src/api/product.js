import request from './request'

/**
 * 商品接口（对应后端 ProductController /products/**，P4 落地 · P5 扩展 · P7 扩展）
 *
 * 三类接口的鉴权口径完全不同，别混：
 *  - 公开只读（P5）：`GET /products`、`GET /products/{id}` —— 游客可访问，
 *    只返回「在售 / 交易中」的商品；非公开状态仅本人与管理员可见；
 *  - 登录后写操作与「我的商品」（P4）：发布 / 编辑 / 我的列表 / 下架 / 删除，一律需要令牌；
 *  - 审核记录（P7）：`GET /products/{id}/audits` —— 仅商品所有者可查。
 *
 * P7 行为（同步审核）：发布 / 编辑 / 重新申请上架会在后端同一事务内完成审核并直接落终态
 * （ON_SALE / REJECTED / MANUAL_REVIEW），HTTP 层观察不到「待审核 / AI审核中」中间态。
 * 写接口返回的 message 会随审核结论变化，页面展示时用后端原文，不要自拼文案。
 */

/** 发布商品（提交即同步审核，返回审核后的终态与对应提示语） */
export function createProduct(data) {
  return request.post('/products', data)
}

/**
 * 公开商品列表（分页 + 搜索 + 筛选 + 排序）—— P5，游客即可访问。
 *
 * 只返回「在售 / 交易中」的商品：待审核 / 审核拒绝 / 人工复核 / 已下架 / 已售出
 * 永远不会出现在这里（由后端强制，不靠前端传参控制）。
 *
 * @param {object} params
 * @param {number} [params.pageNum=1]
 * @param {number} [params.pageSize=12]
 * @param {string} [params.type]        SALE（出售，缺省）/ WANT（求购）—— 两个 tab 各查各的，互不串
 * @param {string} [params.keyword]    关键词，匹配商品名称或描述
 * @param {number} [params.categoryId] 分类（一级分类会自动包含其子分类）
 * @param {number} [params.minPrice]   最低价
 * @param {number} [params.maxPrice]   最高价
 * @param {string} [params.status]     仅允许 ON_SALE（2026-11-18 起交易中不再公开，其它值后端 400）
 * @param {string} [params.sort]       LATEST / PRICE_ASC / PRICE_DESC / VIEWS
 */
export function listPublicProducts(params = {}) {
  const query = new URLSearchParams()
  query.set('pageNum', String(params.pageNum ?? 1))
  query.set('pageSize', String(params.pageSize ?? 12))
  // 不传 type 时后端默认 SALE（与加字段前行为一致）；传 WANT 才查求购广场
  if (params.type) query.set('type', params.type)
  if (params.keyword) query.set('keyword', params.keyword)
  if (params.categoryId) query.set('categoryId', String(params.categoryId))
  if (params.minPrice !== undefined && params.minPrice !== null && params.minPrice !== '') {
    query.set('minPrice', String(params.minPrice))
  }
  if (params.maxPrice !== undefined && params.maxPrice !== null && params.maxPrice !== '') {
    query.set('maxPrice', String(params.maxPrice))
  }
  if (params.status) query.set('status', params.status)
  if (params.sort) query.set('sort', params.sort)
  return request.get('/products', { params: query })
}

/**
 * 我的商品列表（分页，可按状态筛选）
 *
 * 状态支持多值（"待审核"分组要同时涵盖 待审核/AI审核中/人工复核中）。
 * 用 URLSearchParams 手工拼查询串：axios 默认把数组序列化成 `status[]=A`，
 * 而 Spring 的 List 绑定只认重复同名参数 `status=A&status=B`。
 */
export function listMyProducts({ pageNum = 1, pageSize = 10, statuses = [] } = {}) {
  const params = new URLSearchParams()
  params.set('pageNum', String(pageNum))
  params.set('pageSize', String(pageSize))
  statuses.forEach((s) => params.append('status', s))
  return request.get('/products/my', { params })
}

/** 我的商品按状态分组计数（返回 { DRAFT: 0, PENDING_REVIEW: 3, ... }） */
export function getMyProductStats() {
  return request.get('/products/my/stats')
}

/**
 * 商品详情。
 *
 * P5 起：在售 / 交易中的商品任何人（含未登录游客）都能看；其余状态仅本人与管理员可见（他人 403）。
 * 公开商品的非本人访问会使浏览量 +1（后端计数）。
 */
export function getProductDetail(id) {
  return request.get(`/products/${id}`)
}

/** 编辑商品（交易中 / 已售出不可编辑；编辑后重新进入待审核） */
export function updateProduct(id, data) {
  return request.put(`/products/${id}`, data)
}

/** 变更商品状态（P4：ON_SALE→OFF_SHELF 下架；OFF_SHELF→PENDING_REVIEW 重新申请上架） */
export function updateProductStatus(id, status) {
  return request.put(`/products/${id}/status`, { status })
}

/** 删除商品（逻辑删除；在售须先下架；交易中 / 已售出不可删除） */
export function deleteProduct(id) {
  return request.delete(`/products/${id}`)
}

/**
 * 商品审核记录（P7 新增，仅所有者可查，他人 403 / 未登录 401）。
 *
 * 返回按审核时间倒序的记录列表：每次发布 / 编辑 / 重新申请各留一行，
 * 含结论（auditResult / auditResultLabel）、来源、审核意见与审核器版本。
 */
export function getProductAudits(id) {
  return request.get(`/products/${id}/audits`)
}

/**
 * 求购推荐（2026-11-20 迭代十五，契约 §8.2.1）：我在售的求购帖 × 商品广场在售出售帖。
 * 返回 [{ want, matched[], similar[], matchCount }]；matched=关键词命中（主证据），
 * similar=同分类补充。需登录。
 */
export function getWantRecommendations() {
  return request.get('/products/want-recommendations')
}
