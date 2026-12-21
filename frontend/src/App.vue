<template>
  <div class="app-container">
    <!-- 前台顶部栏（/admin/* 由 AdminLayout 深色侧边栏接管，此处整条隐藏） -->
    <header v-if="!isAdminArea" class="topbar" :class="{ 'topbar-scrolled': scrolled }">
      <div class="topbar-inner cm-container">
        <!-- 品牌 -->
        <div class="brand" @click="go('/')">
          <BrandLogo :size="28" wordmark />
        </div>

        <!-- 主导航：堆叠式展开（StackingNavbar） -->
        <StackingNavbar :items="navItems" />

        <!-- 搜索 -->
        <form class="nav-search" @submit.prevent="onSearch">
          <svg class="ns-ico" viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="11" cy="11" r="7" />
            <line x1="21" y1="21" x2="16.65" y2="16.65" />
          </svg>
          <input v-model="keyword" class="ns-input" type="text" placeholder="搜索闲置好物" />
        </form>

        <!-- 右侧操作区 -->
        <div class="nav-actions">
          <template v-if="!store.isLogin">
            <el-button text class="nav-login" @click="go('/login')">登录</el-button>
            <el-button type="primary" round @click="go('/register')">注册</el-button>
          </template>

          <template v-else>
            <el-button class="publish-btn" type="primary" round @click="go('/publish')">
              <span class="pb-plus">+</span> 发布闲置
            </el-button>

            <el-dropdown trigger="click" class="user-menu">
              <div class="user-chip">
                <span class="user-avatar-wrap">
                  <img v-if="store.userInfo?.avatar" :src="store.userInfo.avatar" class="user-avatar-img" alt="头像" />
                  <span v-else class="user-avatar">{{ initial }}</span>
                  <!-- 2026-11-18 迭代九：未读消息红点（>0 显示，99+ 封顶） -->
                  <span v-if="unreadCount > 0" class="unread-dot">{{ unreadLabel }}</span>
                </span>
                <span class="user-name">{{ store.nickname }}</span>
                <span class="user-caret">▾</span>
              </div>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item @click="go('/profile')">个人中心</el-dropdown-item>
                  <el-dropdown-item @click="go('/products/my')">我的商品</el-dropdown-item>
                  <el-dropdown-item @click="go('/want-matches')">求购推荐</el-dropdown-item>
                  <el-dropdown-item @click="go('/favorites')">我的收藏</el-dropdown-item>
                  <el-dropdown-item @click="go('/conversations')">
                    <span class="msg-item">
                      我的消息
                      <span v-if="unreadCount > 0" class="unread-dot menu-dot">{{ unreadLabel }}</span>
                    </span>
                  </el-dropdown-item>
                  <el-dropdown-item @click="go('/trades')">我的交易</el-dropdown-item>
                  <el-dropdown-item @click="go('/reviews')">我的评价</el-dropdown-item>
                  <el-dropdown-item v-if="store.isAdmin" divided @click="go('/admin/stats')">
                    <span class="admin-item">管理后台</span>
                  </el-dropdown-item>
                  <el-dropdown-item divided @click="handleLogout">退出登录</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </div>
      </div>
    </header>

    <div class="app-body" :class="{ 'admin-mode': isAdminArea, 'landing-mode': isLanding }">
      <router-view />
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox, ElNotification } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useMessageStore } from '@/stores/message'
import StackingNavbar from '@/components/StackingNavbar.vue'
import BrandLogo from '@/components/BrandLogo.vue'
import { getCredit } from '@/api/credit'
import { listOffShelfAlerts } from '@/api/trade'

const store = useUserStore()
const messageStore = useMessageStore()
const router = useRouter()
const route = useRoute()

const keyword = ref('')
const go = (path) => router.push(path)
function onSearch() {
  const kw = keyword.value.trim()
  router.push(kw ? { path: '/market', query: { keyword: kw } } : { path: '/market' })
}

/** /admin/* 由 AdminLayout（深色侧边栏）接管：隐藏前台导航、放开容器宽度 */
const isAdminArea = computed(() => route.path.startsWith('/admin'))
/** 落地首页需要全宽铺背景，放开 .app-body 的容器约束 */
const isLanding = computed(() => route.path === '/')
/** 头像首字 */
const initial = computed(() => (store.nickname || '我').slice(0, 1))

/**
 * 2026-11-18 迭代九：未读消息红点 —— 登录后拉取，30s 轮询 + 路由切换时刷新。
 * 迭代十一补首页入口时把计数抽到 {@link useMessageStore}：**全站只有这里轮询**，
 * 顶部头像徽标 / 下拉「我的消息」/ 首页 hero 按钮都读同一份数字，不会各自漂移。
 */
const unreadCount = computed(() => messageStore.unreadCount)
const unreadLabel = computed(() => messageStore.unreadLabel)
let unreadTimer = null

async function refreshUnread() {
  if (!store.isLogin) {
    messageStore.reset()
    return
  }
  await messageStore.refresh()
  // 迭代十五：下架提醒与未读红点共用一次轮询节拍（全站只在 App.vue 轮询，见上注释）
  checkOffShelfAlerts()
}

function startUnreadPolling() {
  stopUnreadPolling()
  refreshUnread()
  unreadTimer = setInterval(refreshUnread, 30_000)
}

function stopUnreadPolling() {
  if (unreadTimer) {
    clearInterval(unreadTimer)
    unreadTimer = null
  }
}

onMounted(startUnreadPolling)
onBeforeUnmount(() => {
  stopUnreadPolling()
  window.removeEventListener('scroll', onScroll)
})

// 登录态变化（登录/退出）与路由切换（进聊天页已读后）都刷新一次
watch(() => store.isLogin, (login) => {
  if (login) startUnreadPolling()
  else {
    stopUnreadPolling()
    messageStore.reset()
    // 退出后清除"低信誉弹窗已提示"标记，下次登录（可能是另一个账号）重新检测
    sessionStorage.removeItem(CREDIT_LOW_WARN_KEY)
  }
})
watch(() => route.path, () => {
  if (store.isLogin) refreshUnread()
})

// ---------------- 2026-11-20 迭代十五：交易商品下架提醒弹窗 ----------------
// 后端 GET /trades/off-shelf-alerts（契约 §8.10.11）：我参与中（待确认/交易中）
// 但商品已被下架的交易 —— 后端按"当前状态对账"返回，不埋事件，卖家自主下架 /
// 管理员违规下架 / 举报成立三条下架路径自动全覆盖。
// 去重：以 tradeId 记 localStorage「已提醒」，同一笔交易只弹一次；
// 交易取消 / 完成后后端不再返回，弹窗自然收敛。提醒失败静默，不打扰主流程。
const OFFSHELF_SEEN_KEY = 'campus_offshelf_alert_seen'
const OFFSHELF_SEEN_MAX = 100

function loadSeenOffShelf() {
  try {
    return new Set(JSON.parse(localStorage.getItem(OFFSHELF_SEEN_KEY) || '[]'))
  } catch {
    return new Set()
  }
}

async function checkOffShelfAlerts() {
  if (!store.isLogin) return
  try {
    const alerts = await listOffShelfAlerts()
    if (!Array.isArray(alerts) || alerts.length === 0) return
    const seen = loadSeenOffShelf()
    const fresh = alerts.filter((a) => !seen.has(String(a.id)))
    if (fresh.length === 0) return
    fresh.forEach((a) => seen.add(String(a.id)))
    // 只留最近 100 条，防止 localStorage 无限膨胀
    localStorage.setItem(OFFSHELF_SEEN_KEY, JSON.stringify([...seen].slice(-OFFSHELF_SEEN_MAX)))
    fresh.forEach((a) => {
      ElNotification({
        title: '交易商品已下架',
        message:
          `您以「${a.myRoleLabel}」身份参与的交易《${a.productTitle}》（${a.tradeStatusLabel}）` +
          '的商品已被下架。请尽快与对方沟通：可协商取消交易，或到「我的交易」申报违约处理。',
        type: 'warning',
        duration: 0
      })
    })
  } catch {
    // 拉取失败静默跳过：提醒是增强体验，真正的一致性由后端状态机保证
  }
}

// ---------------- 2026-11-18 违约 L1：信誉分低于 40 弹窗提醒 ----------------
// 后端已在 POST /trades、POST /trades/{id}/accept 拦截低分用户（campus.credit.trade-min-score，
// 默认 40，前端不可改）；这里只做**提醒**：登录/刷新后拉一次当前用户信誉分，
// 低于 40 弹窗告知"低于 40 分不能进行交易"。每个浏览器会话只弹一次，避免打扰。
// 阈值 40 与后端默认值保持一致；管理员不弹（后台账号不做 C 端交易）。
const CREDIT_LOW_THRESHOLD = 40
const CREDIT_LOW_WARN_KEY = 'campus_credit_low_warned'

async function checkCreditLow() {
  if (!store.isLogin || store.isAdmin) return
  if (sessionStorage.getItem(CREDIT_LOW_WARN_KEY)) return
  if (!store.userInfo?.id) return
  try {
    const credit = await getCredit(store.userInfo.id)
    const score = Number(credit?.creditScore)
    if (!Number.isFinite(score) || score >= CREDIT_LOW_THRESHOLD) return
    sessionStorage.setItem(CREDIT_LOW_WARN_KEY, '1')
    ElMessageBox.alert(
      `您的信誉分为 ${score} 分，已低于 ${CREDIT_LOW_THRESHOLD} 分 —— 低于 ${CREDIT_LOW_THRESHOLD} 分不能进行交易`
        + '（无法发起或接受订单）。请通过完成交易、获得对方好评来提升信誉分（5星 +2 / 4星 +1）。',
      '信誉分不足提醒',
      { confirmButtonText: '我知道了', type: 'warning' }
    ).catch(() => {})
  } catch {
    // 信誉明细拉取失败静默跳过，不打扰主流程（真正拦截由后端保证）
  }
}

// 登录（store.login 写入 userInfo）与刷新页面恢复登录态（restore 换回 userInfo）都会触发
watch(() => store.userInfo, (u) => {
  if (u) checkCreditLow()
})

/** 堆叠导航项：未登录只给公开入口，登录后追加个人中心 */
const navItems = computed(() => {
  const list = [
    { label: '首页', to: '/' },
    { label: '商品广场', to: '/market' },
    { label: '发布闲置', to: '/publish' }
  ]
  if (store.isLogin) {
    list.push({ label: '求购推荐', to: '/want-matches' })
    list.push({ label: '个人中心', to: '/profile' })
  }
  return list
})

/** 滚动后给导航加投影，强化吸顶分层 */
const scrolled = ref(false)
function onScroll() {
  scrolled.value = window.scrollY > 6
}
onMounted(() => {
  onScroll()
  window.addEventListener('scroll', onScroll, { passive: true })
})

const handleLogout = async () => {
  try {
    await ElMessageBox.confirm('确定要退出登录吗？', '提示', {
      type: 'warning',
      confirmButtonText: '退出',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }

  await store.logout()
  ElMessage.success('已退出登录')
  router.push('/login')
}
</script>

<style>
* {
  margin: 0;
  padding: 0;
  box-sizing: border-box;
}

body {
  font-family: var(--cm-font);
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  flex: none;
}

.app-body {
  max-width: var(--cm-container);
  margin: 0 auto;
  padding: 28px 20px 48px;
}

/* 管理后台区域由 AdminLayout 自己控制布局，容器约束与内边距全部放开 */
.app-body.admin-mode {
  max-width: none;
  padding: 0;
}

/* 落地首页：放开容器约束，让 hero / 分区背景可全宽铺开（内部用 .cm-container 收口） */
.app-body.landing-mode {
  max-width: none;
  padding: 0;
}
</style>

<style scoped>
.topbar {
  position: sticky;
  top: 0;
  z-index: 50;
  background: rgba(255, 255, 255, 0.8);
  backdrop-filter: saturate(180%) blur(14px);
  -webkit-backdrop-filter: saturate(180%) blur(14px);
  border-bottom: 1px solid transparent;
  transition: border-color 0.25s var(--cm-ease), box-shadow 0.25s var(--cm-ease);
}

.topbar-scrolled {
  border-bottom-color: var(--cm-border);
  box-shadow: var(--cm-shadow-sm);
}

.topbar-inner {
  display: flex;
  align-items: center;
  gap: 18px;
  height: 64px;
}

.nav-search {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 1;
  max-width: 360px;
  padding: 0 14px;
  height: 40px;
  background: var(--cm-surface-2);
  border: 1px solid transparent;
  border-radius: var(--cm-radius-pill);
  transition: border-color 0.2s, background 0.2s;
}

.nav-search:focus-within {
  background: var(--cm-surface);
  border-color: var(--cm-brand-soft);
}

.ns-ico {
  width: 18px;
  height: 18px;
  flex: none;
  fill: none;
  stroke: var(--cm-text-3);
  stroke-width: 2;
  stroke-linecap: round;
}

.ns-input {
  flex: 1;
  border: none;
  outline: none;
  background: transparent;
  font-size: var(--cm-text-sm);
  color: var(--cm-text);
  font-family: inherit;
}

.ns-input::placeholder {
  color: var(--cm-text-3);
}

.nav-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.publish-btn {
  font-weight: 700;
}

.pb-plus {
  font-size: 16px;
  line-height: 1;
  margin-right: 2px;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 10px 5px 6px;
  border-radius: var(--cm-radius-pill);
  cursor: pointer;
  transition: background 0.2s;
}

.user-chip:hover {
  background: var(--cm-surface-2);
}

.user-avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, var(--cm-brand), #fb7185);
  color: #fff;
  font-weight: 700;
  font-size: 14px;
  flex: none;
}

/* 2026-11-18 迭代九：导航头像（有上传头像时显示图片）与未读红点 */
.user-avatar-wrap {
  position: relative;
  display: inline-flex;
  flex: none;
}

.user-avatar-img {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  object-fit: cover;
  display: block;
}

.unread-dot {
  position: absolute;
  top: -4px;
  right: -6px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 8px;
  background: #ef4444;
  color: #fff;
  font-size: 10px;
  font-weight: 700;
  line-height: 16px;
  text-align: center;
  border: 2px solid #fff;
  box-sizing: content-box;
}

.msg-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.unread-dot.menu-dot {
  position: static;
  border: none;
}

.user-name {
  font-size: var(--cm-text-sm);
  font-weight: 600;
  color: var(--cm-text);
  max-width: 90px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-caret {
  color: var(--cm-text-3);
  font-size: 12px;
}

.admin-item {
  color: #4f46e5;
  font-weight: 600;
}

.nav-login {
  color: var(--cm-text-2);
  font-weight: 600;
}

@media (max-width: 720px) {
  .nav-search {
    display: none;
  }
  .user-name {
    display: none;
  }
  .brand-name {
    font-size: 16px;
  }
}
</style>
