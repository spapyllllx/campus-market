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
                <span class="user-avatar">{{ initial }}</span>
                <span class="user-name">{{ store.nickname }}</span>
                <span class="user-caret">▾</span>
              </div>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item @click="go('/profile')">个人中心</el-dropdown-item>
                  <el-dropdown-item @click="go('/products/my')">我的商品</el-dropdown-item>
                  <el-dropdown-item @click="go('/favorites')">我的收藏</el-dropdown-item>
                  <el-dropdown-item @click="go('/conversations')">我的消息</el-dropdown-item>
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
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import StackingNavbar from '@/components/StackingNavbar.vue'
import BrandLogo from '@/components/BrandLogo.vue'

const store = useUserStore()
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

/** 堆叠导航项：未登录只给公开入口，登录后追加个人中心 */
const navItems = computed(() => {
  const list = [
    { label: '首页', to: '/' },
    { label: '商品广场', to: '/market' },
    { label: '发布闲置', to: '/publish' }
  ]
  if (store.isLogin) list.push({ label: '个人中心', to: '/profile' })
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
onBeforeUnmount(() => window.removeEventListener('scroll', onScroll))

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
