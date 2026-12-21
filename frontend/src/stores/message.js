import { defineStore } from 'pinia'
import { getUnreadCount } from '@/api/conversation'

/**
 * 未读消息计数（2026-11-18 迭代九新增，迭代十一补首页入口时抽成共享 store）。
 *
 * <p><b>为什么要有这个 store</b>：未读红点不止一个落点 —— 顶部导航的头像徽标、
 * 下拉菜单的「我的消息」、首页 hero 的「我的消息」按钮都要读同一个数字。
 * 如果各处各自调接口、各自轮询，会出现「首页显示 3、导航显示 0」这种自相矛盾，
 * 而且 N 个页面 = N 份 30s 轮询。所以计数只有一份（本 store），
 * 由 {@code App.vue} 单点负责轮询与登录态联动，其余页面<b>只读不写</b>。
 *
 * <p>口径：后端 {@code GET /conversations/unread-count} 返回
 * 「receiver = 我 且 is_read = 0」的跨会话合计；本 store 不做任何本地推算。
 * 拉取失败静默保持旧值 —— 红点是辅助信息，不能因为计数接口抖动就弹错误打断主流程。
 */
export const useMessageStore = defineStore('message', {
  state: () => ({
    unreadCount: 0
  }),

  getters: {
    hasUnread: (state) => state.unreadCount > 0,
    // 徽标文案：>99 封顶为 99+，避免三位数把 16px 的圆点撑变形
    unreadLabel: (state) => (state.unreadCount > 99 ? '99+' : String(state.unreadCount))
  },

  actions: {
    async refresh() {
      try {
        this.unreadCount = Number(await getUnreadCount()) || 0
      } catch (e) {
        // 静默：401（未登录/令牌过期）与网络抖动都不该打扰用户
      }
    },

    reset() {
      this.unreadCount = 0
    }
  }
})
