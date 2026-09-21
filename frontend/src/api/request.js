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
 * 构造带状态码的 Error（P6 新增）。
 *
 * 为什么需要它：调用方往往要根据失败原因给**不同的下一步**。
 * 最典型的是 P6 的商品详情页 —— 401（未登录 / 令牌失效）应该引导去登录，
 * 403（无权查看，比如别人的待审核商品）应该引导回商品广场，
 * 410（商品已删除）应该说明"这件商品没了"。
 * 只给一个 message 字符串的话，调用方只能去猜，最终三态共用一句兜底文案（P5 遗留问题）。
 *
 * 注意 `status` 取 HTTP 状态码、`bizCode` 取响应体里的业务码：
 * 本项目两者数值一致（见后端 GlobalExceptionHandler），但语义不同，
 * 所以两个都给，调用方按需取。
 */
function toError(message, status, bizCode) {
  const error = new Error(message)
  error.status = status
  error.bizCode = bizCode
  return error
}

/**
 * 响应拦截器：把统一返回结构 Result<T> 拆开。
 *
 * - 业务成功（code === 200）→ 直接把 data 交给调用方，页面里不用每次写 .data.data；
 * - 业务失败 → reject 一个带 message / status / bizCode 的 Error；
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
      // P7：写接口的 message 会随审核结论变化（如「审核通过，商品已上架」
      // 「商品未通过审核：…」「商品需人工复核」），页面需要它来如实提示用户。
      // 统一返回结构里 message 与 data 是兄弟节点，拆包时会丢；这里把它挂回 data
      // （responseMessage，非可枚举，不影响 JSON 序列化与其他展开逻辑），调用方按需读取。
      if (body.data !== null && typeof body.data === 'object') {
        Object.defineProperty(body.data, 'responseMessage', {
          value: body.message,
          enumerable: false,
          configurable: true
        })
      }
      return body.data
    }
    // HTTP 200 但业务码非 200（本项目一般不出现，兜底也要带上状态码）
    return Promise.reject(toError(body.message || '请求失败', body.code, body.code))
  },
  (error) => {
    const status = error.response?.status
    const bizCode = error.response?.data?.code
    const message = error.response?.data?.message || error.message || '网络异常，请稍后重试'

    if (status === 401) {
      const store = useUserStore()
      const wasLogin = store.isLogin
      store.clearSession()
      // 只有在"本来是登录态、令牌却失效了"时才跳登录页；
      // 登录接口自己返回 401（账号禁用等）不该再跳一次，否则会盖掉表单里的错误提示。
      // 游客访问非公开商品同样是 401 —— 那种情况由页面自己给出"去登录"的入口，
      // 不该在用户还没做任何操作时被硬跳转。
      // 这里动态引入 router，避免 request → router → views → api → request 的循环依赖。
      if (wasLogin) {
        import('@/router').then((m) => m.default.push('/login'))
      }
    }

    console.error('[request error]', status, message)
    return Promise.reject(toError(message, status, bizCode))
  }
)

export default request
