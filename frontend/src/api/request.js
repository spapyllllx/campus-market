import axios from 'axios'
import { useUserStore } from '@/stores/user'

// 统一请求封装：baseURL 固定为 /api，由 Vite dev server 代理到后端 8081
const request = axios.create({
  baseURL: '/api',
  timeout: 15000,
  headers: { 'Content-Type': 'application/json' }
})

// 请求拦截器：统一带上令牌
request.interceptors.request.use((config) => {
  const store = useUserStore()
  if (store.token) {
    config.headers.Authorization = `Bearer ${store.token}`
  }
  return config
})

/**
 * 响应拦截器：把统一返回结构 Result<T> 拆开。
 *
 * - 业务成功（code === 200）→ 直接把 data 交给调用方，页面里不用每次写 .data.data；
 * - 业务失败 → reject 一个带 message 的 Error，页面 catch 后直接 ElMessage.error(e.message)；
 * - 401 → 清空本地登录态并跳登录页，避免每个页面各写一遍"令牌过期了怎么办"。
 *
 * 兼容 P0 的 /health：它返回裸对象（没有 code 字段），遇到这种情况原样返回，不拆包。
 */
request.interceptors.response.use(
  (response) => {
    const body = response.data
    // 裸对象响应（如 /health）没有 code 字段，原样返回
    if (body === null || typeof body !== 'object' || typeof body.code !== 'number') {
      return body
    }
    if (body.code === 200) {
      return body.data
    }
    return Promise.reject(new Error(body.message || '请求失败'))
  },
  (error) => {
    const status = error.response?.status
    const message = error.response?.data?.message || error.message || '网络异常，请稍后重试'

    if (status === 401) {
      const store = useUserStore()
      const wasLogin = store.isLogin
      store.clearSession()
      // 只有在"本来是登录态、令牌却失效了"时才跳登录页；
      // 登录接口自己返回 401（账号禁用等）不该再跳一次，否则会盖掉表单里的错误提示。
      // 这里动态引入 router，避免 request → router → views → api → request 的循环依赖。
      if (wasLogin) {
        import('@/router').then((m) => m.default.push('/login'))
      }
    }

    console.error('[request error]', status, message)
    return Promise.reject(new Error(message))
  }
)

export default request
