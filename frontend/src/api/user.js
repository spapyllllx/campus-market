import request from './request'

/**
 * 用户资料接口（对应后端 UserController 的 /users/**）
 */

/** 本人完整资料 */
export function getMyProfile() {
  return request.get('/users/me')
}

/** 修改本人资料 */
export function updateMyProfile(data) {
  return request.put('/users/me', data)
}

/** 修改本人密码 */
export function updatePassword(data) {
  return request.put('/users/me/password', data)
}

/** 他人公开资料（脱敏，用于商品详情页展示卖家信息） */
export function getUserPublicProfile(id) {
  return request.get(`/users/${id}`)
}
