/**
 * 全局枚举常量 —— 与后端 Java 枚举、docs/接口契约.md 第四节严格一一对应。
 *
 * 【重要】三处必须同步修改：
 *   1. backend/src/main/java/com/campus/market/enums/*.java
 *   2. docs/接口契约.md 第四节
 *   3. 本文件
 * 前后端枚举不一致是本项目明确登记的风险项（见 P1 阶段纪要）。
 * 前端禁止自行新增状态值，也禁止用字符串字面量硬编码状态。
 */

/**
 * 商品类型（2026-11-19 求购/需求广场新增）
 * 与后端 com.campus.market.enums.ProductType、product.product_type 一一对应。
 *
 * SALE = 出售（价格是售价，发布者是卖家）
 * WANT = 求购（价格是期望价/预算，发布者是需求方；由"供货方"主动发起交易）
 */
export const PRODUCT_TYPE = {
  SALE: 'SALE',
  WANT: 'WANT'
}

export const PRODUCT_TYPE_LABEL = {
  SALE: '出售',
  WANT: '求购'
}

/**
 * 价格语义标签。真实接口里后端会随 ProductVO 下发 `priceLabel` / `productTypeLabel`，
 * 前端**优先用后端字段**；这里的映射只用于本地表单预览（发布页还没提交时的即时文案）。
 */
export const PRICE_LABEL = {
  SALE: '售价',
  WANT: '期望价'
}

/** 交易双方在两种类型下的角色名（与 ProductType#buyerRoleLabel / sellerRoleLabel 一致，仅本地表单用） */
export const PARTY_LABEL = {
  SALE: { buyer: '买家', seller: '卖家' },
  WANT: { buyer: '供货方', seller: '需求方' }
}

/** 商品状态 */
export const PRODUCT_STATUS = {
  DRAFT: 'DRAFT',
  PENDING_REVIEW: 'PENDING_REVIEW',
  AI_REVIEWING: 'AI_REVIEWING',
  APPROVED: 'APPROVED',
  REJECTED: 'REJECTED',
  MANUAL_REVIEW: 'MANUAL_REVIEW',
  ON_SALE: 'ON_SALE',
  TRADING: 'TRADING',
  SOLD: 'SOLD',
  OFF_SHELF: 'OFF_SHELF'
}

export const PRODUCT_STATUS_LABEL = {
  DRAFT: '草稿',
  PENDING_REVIEW: '待审核',
  AI_REVIEWING: 'AI审核中',
  APPROVED: '审核通过',
  REJECTED: '审核拒绝',
  MANUAL_REVIEW: '人工复核中',
  ON_SALE: '在售',
  TRADING: '交易中',
  SOLD: '已售出',
  OFF_SHELF: '已下架'
}

/**
 * 公开市场可见状态（后端 ProductStatus#isPubliclyVisible）。
 * 2026-11-18 起只剩 ON_SALE：交易中商品仅买卖双方可见，不再进广场。
 */
export const PUBLIC_PRODUCT_STATUS = [PRODUCT_STATUS.ON_SALE]

/**
 * 公开商品列表排序方式（P5 新增）。
 * 与后端 com.campus.market.enums.ProductSort 一一对应，传的是枚举名（与 status 参数风格一致）。
 */
export const PRODUCT_SORT = {
  LATEST: 'LATEST',
  PRICE_ASC: 'PRICE_ASC',
  PRICE_DESC: 'PRICE_DESC',
  VIEWS: 'VIEWS'
}

export const PRODUCT_SORT_LABEL = {
  LATEST: '最新发布',
  PRICE_ASC: '价格从低到高',
  PRICE_DESC: '价格从高到低',
  VIEWS: '最多浏览'
}

/** 排序下拉的选项（顺序即展示顺序） */
export const PRODUCT_SORT_OPTIONS = [
  { value: PRODUCT_SORT.LATEST, label: PRODUCT_SORT_LABEL.LATEST },
  { value: PRODUCT_SORT.PRICE_ASC, label: PRODUCT_SORT_LABEL.PRICE_ASC },
  { value: PRODUCT_SORT.PRICE_DESC, label: PRODUCT_SORT_LABEL.PRICE_DESC },
  { value: PRODUCT_SORT.VIEWS, label: PRODUCT_SORT_LABEL.VIEWS }
]

/** 交易状态 */
export const TRADE_STATUS = {
  PENDING: 'PENDING',
  ACCEPTED: 'ACCEPTED',
  TRADING: 'TRADING',
  COMPLETED: 'COMPLETED',
  CANCELLED: 'CANCELLED'
}

export const TRADE_STATUS_LABEL = {
  PENDING: '待确认',
  ACCEPTED: '已接受',
  TRADING: '交易中',
  COMPLETED: '已完成',
  CANCELLED: '已取消'
}

/** 用户角色 */
export const USER_ROLE = {
  USER: 'USER',
  ADMIN: 'ADMIN'
}

export const USER_ROLE_LABEL = {
  USER: '普通用户',
  ADMIN: '管理员'
}

/** 用户账号状态 */
export const USER_STATUS = {
  ACTIVE: 'ACTIVE',
  DISABLED: 'DISABLED'
}

export const USER_STATUS_LABEL = {
  ACTIVE: '正常',
  DISABLED: '已禁用'
}

/** 商品成色 */
export const PRODUCT_CONDITION = {
  BRAND_NEW: 'BRAND_NEW',
  LIKE_NEW: 'LIKE_NEW',
  LIGHTLY_USED: 'LIGHTLY_USED',
  WELL_USED: 'WELL_USED',
  HEAVILY_USED: 'HEAVILY_USED'
}

export const PRODUCT_CONDITION_LABEL = {
  BRAND_NEW: '全新',
  LIKE_NEW: '几乎全新',
  LIGHTLY_USED: '轻微使用痕迹',
  WELL_USED: '明显使用痕迹',
  HEAVILY_USED: '重度使用'
}

/** 交易方式 */
export const TRADE_METHOD = {
  FACE_TO_FACE: 'FACE_TO_FACE',
  CAMPUS_DELIVERY: 'CAMPUS_DELIVERY',
  EXPRESS: 'EXPRESS'
}

export const TRADE_METHOD_LABEL = {
  FACE_TO_FACE: '校内面交',
  CAMPUS_DELIVERY: '校园配送',
  EXPRESS: '快递寄送'
}

/** 审核结论（Agent 输出 result / product_audit.audit_result） */
export const AUDIT_RESULT = {
  PASS: 'PASS',
  REJECT: 'REJECT',
  MANUAL_REVIEW: 'MANUAL_REVIEW'
}

export const AUDIT_RESULT_LABEL = {
  PASS: '通过，低风险',
  REJECT: '拒绝，违规',
  MANUAL_REVIEW: '转人工复核，无法确定'
}

/** 审核结论来源 */
export const AUDIT_SOURCE = {
  AI: 'AI',
  MANUAL: 'MANUAL'
}

export const AUDIT_SOURCE_LABEL = {
  AI: 'AI审核',
  MANUAL: '人工审核'
}

/** 风险等级。阈值由后端统一判定，前端只做展示，不得自行判断通过与否 */
export const RISK_LEVEL = {
  LOW: 'LOW',
  MEDIUM: 'MEDIUM',
  HIGH: 'HIGH'
}

export const RISK_LEVEL_LABEL = {
  LOW: '低风险',
  MEDIUM: '中风险',
  HIGH: '高风险'
}

/** 分类状态 */
export const CATEGORY_STATUS = {
  ENABLED: 'ENABLED',
  DISABLED: 'DISABLED'
}

export const CATEGORY_STATUS_LABEL = {
  ENABLED: '启用',
  DISABLED: '停用'
}

/**
 * 取状态的中文文案。未知值返回原值，避免页面直接把枚举串暴露给用户。
 * @param {Record<string,string>} labelMap
 * @param {string} value
 */
export function labelOf(labelMap, value) {
  if (!value) return ''
  return labelMap[value] || value
}
