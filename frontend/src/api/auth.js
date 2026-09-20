import request from './request'

/**
 * 认证相关接口（对应后端 AuthController 的 /auth/**）
 */

/** 注册，返回新用户ID */
export function register(data) {
  return request.post('/auth/register', data)
}

/** 登录，返回 { token, tokenType, expiresIn, user } */
export function login(data) {
  return request.post('/auth/login', data)
}

/** 获取当前登录用户（令牌有效性自检 / 刷新页面后恢复登录态） */
export function getMe() {
  return request.get('/auth/me')
}

/** 退出登录（服务端记审计日志，令牌由前端丢弃） */
export function logout() {
  return request.post('/auth/logout')
}
