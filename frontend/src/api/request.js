import axios from 'axios'

// 统一请求封装：baseURL 固定为 /api，由 Vite dev server 代理到后端 8081
const request = axios.create({
  baseURL: '/api',
  timeout: 15000,
  headers: { 'Content-Type': 'application/json' }
})

request.interceptors.response.use(
  (response) => response.data,
  (error) => {
    const message = error.response?.data?.message || error.message || '网络异常，请稍后重试'
    console.error('[request error]', error)
    return Promise.reject(new Error(message))
  }
)

export default request
