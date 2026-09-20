import { defineStore } from 'pinia'
import { login as loginApi, logout as logoutApi, getMe, register as registerApi } from '@/api/auth'

const TOKEN_KEY = 'campus_market_token'

/**
 * 用户状态：令牌 + 当前用户资料。
 *
 * 令牌存在 localStorage，刷新页面后由 restore() 用 /auth/me 换回用户资料，
 * 这样刷新不会掉登录态，也不用把用户对象整个序列化进本地存储（会过期失真）。
 */
export const useUserStore = defineStore('user', {
  state: () => ({
    token: localStorage.getItem(TOKEN_KEY) || '',
    userInfo: null
  }),

  getters: {
    isLogin: (state) => Boolean(state.token),
    isAdmin: (state) => state.userInfo?.role === 'ADMIN',
    nickname: (state) => state.userInfo?.nickname || state.userInfo?.username || ''
  },

  actions: {
    setToken(token) {
      this.token = token
      if (token) {
        localStorage.setItem(TOKEN_KEY, token)
      } else {
        localStorage.removeItem(TOKEN_KEY)
      }
    },

    async login(payload) {
      // 登录接口返回 Result<LoginResponse>，request 拦截器已拆包成 data
      const data = await loginApi(payload)
      this.setToken(data.token)
      this.userInfo = data.user
      return data.user
    },

    /** 注册只返回用户ID，不签发令牌，注册成功后需再走一次登录 */
    async register(payload) {
      return registerApi(payload)
    },

    /** 刷新页面后恢复登录态。令牌失效时静默清空，不要把错误抛到页面上 */
    async restore() {
      if (!this.token) return null
      try {
        this.userInfo = await getMe()
        return this.userInfo
      } catch (e) {
        this.clearSession()
        return null
      }
    },

    async logout() {
      if (this.token) {
        try {
          await logoutApi()
        } catch (e) {
          // 退出接口失败也要清掉本地令牌，否则用户卡在"退不出去"的状态
          console.warn('[user] 退出接口调用失败，仍清除本地登录态', e.message)
        }
      }
      this.clearSession()
    },

    clearSession() {
      this.setToken('')
      this.userInfo = null
    }
  }
})
