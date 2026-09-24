import request from './request'

/**
 * 管理员数据统计接口（对应后端 AdminStatsController /admin/stats/**，P15 新增）。
 *
 * 契约见 docs/接口契约.md §8.13。只有一个只读接口：
 *   GET /admin/stats/overview  平台数据总览（20 个统计字段一次返回）
 *
 * 重要：
 *  - **无任何写入入口**（无 POST / PUT，P15 只读聚合）；
 *  - **所有数字由后端聚合 SQL 算好**，前端零聚合、零拼接、零静态数字 —— 直接展示，
 *    防止前端口径与后端漂移（开工指令 §六）；
 *  - 鉴权：管理员专用（后端 /admin/** 双层拦截，非管理员 403）。
 */
export function getStatsOverview() {
  return request.get('/admin/stats/overview')
}
