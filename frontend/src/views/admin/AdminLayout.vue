<template>
  <div class="admin-shell">
    <aside class="admin-side">
      <div class="side-brand" @click="router.push('/')">
        <BrandLogo :size="26" variant="mono" />
        <div class="brand-text">
          <span class="t">换物局</span>
          <span class="sub">管理后台</span>
        </div>
      </div>

      <nav class="side-nav">
        <div
          v-for="item in navItems"
          :key="item.to"
          class="side-link"
          :class="{ 'is-active': route.path === item.to }"
          @click="router.push(item.to)"
        >
          <span class="dot" aria-hidden="true"></span>
          {{ item.label }}
        </div>
      </nav>

      <div class="side-foot">
        <button class="back-btn" @click="router.push('/')">← 返回前台</button>
        <div class="side-user">
          <span class="avatar">{{ avatarText }}</span>
          <div class="user-meta">
            <div class="name">{{ store.nickname }}</div>
            <div class="role">管理员</div>
          </div>
          <el-button link class="logout" @click="handleLogout">退出</el-button>
        </div>
      </div>
    </aside>

    <main class="admin-main">
      <router-view />
    </main>
  </div>
</template>

<script setup>
/**
 * 管理后台独立外壳（AdminLayout）。
 *
 * 【为什么要独立外壳】
 * 前台是「逛 + 买」的购物体验（顶部导航、暖玫红品牌色），
 * 后台是「审 + 管」的工作台体验（侧边栏、靛蓝主题）。
 * 两者共用一套顶部导航会让管理员"登录后和普通用户看不出区别"，
 * 所以 /admin/* 路由统一挂在这个布局下：前台隐藏顶部导航、后台隐藏前台导航，
 * 进入后台时视觉上有明显的"切换了工作区"的感觉。
 *
 * 权限说明：本组件只做体验层区分，真正的管理员校验在后端 /admin/** 双层鉴权 +
 * 路由守卫 requiresAdmin（见 router/index.js）。
 */
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import BrandLogo from '@/components/BrandLogo.vue'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const navItems = [
  { to: '/admin/stats', label: '数据统计' },
  { to: '/admin/products', label: '商品管理' },
  { to: '/admin/audits', label: '商品审核' },
  { to: '/admin/breaches', label: '违约处理' },
  { to: '/admin/reports', label: '举报处理' },
  { to: '/admin/categories', label: '分类管理' }
]

const avatarText = computed(() => (store.nickname || 'A').slice(0, 1).toUpperCase())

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

<style scoped>
.admin-shell {
  display: flex;
  min-height: 100vh;
  background: var(--cm-bg);
}

/* ---------- 深色侧边栏：与前台购物体验明确区分的工作区主题 ---------- */
.admin-side {
  width: 232px;
  flex: none;
  position: sticky;
  top: 0;
  height: 100vh;
  display: flex;
  flex-direction: column;
  padding: 20px 14px 16px;
  background: #1c1b2e;
  color: rgba(255, 255, 255, 0.86);
}

.side-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 8px 18px;
  cursor: pointer;
}

.side-brand :deep(.bl) {
  color: #fff;
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.brand-text .t {
  font-size: 15px;
  font-weight: 700;
  color: #fff;
}

.brand-text .sub {
  font-size: 12px;
  color: #a5b4fc;
}

.side-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.side-link {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 12px;
  border-radius: 10px;
  font-size: 14px;
  color: rgba(255, 255, 255, 0.72);
  cursor: pointer;
  user-select: none;
  transition: background var(--cm-duration) var(--cm-ease),
    color var(--cm-duration) var(--cm-ease);
}

.side-link:hover {
  background: rgba(255, 255, 255, 0.08);
  color: #fff;
}

.side-link.is-active {
  background: #6366f1;
  color: #fff;
  box-shadow: 0 8px 18px rgba(99, 102, 241, 0.35);
}

.side-link .dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.55;
}

/* ---------- 底部：返回前台 + 当前用户 ---------- */
.side-foot {
  margin-top: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.back-btn {
  border: 1px solid rgba(255, 255, 255, 0.18);
  background: transparent;
  color: rgba(255, 255, 255, 0.78);
  border-radius: 10px;
  padding: 9px 12px;
  font-size: 13px;
  cursor: pointer;
  transition: background var(--cm-duration) var(--cm-ease),
    color var(--cm-duration) var(--cm-ease);
}

.back-btn:hover {
  background: rgba(255, 255, 255, 0.08);
  color: #fff;
}

.side-user {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.06);
}

.avatar {
  width: 32px;
  height: 32px;
  flex: none;
  border-radius: 50%;
  background: linear-gradient(135deg, #6366f1, #8b5cf6);
  color: #fff;
  font-size: 14px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.user-meta {
  min-width: 0;
  flex: 1;
}

.user-meta .name {
  font-size: 13px;
  font-weight: 600;
  color: #fff;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.user-meta .role {
  font-size: 11px;
  color: #a5b4fc;
}

.logout {
  color: rgba(255, 255, 255, 0.6);
}

.logout:hover {
  color: #fff;
}

/* ---------- 内容区 ---------- */
.admin-main {
  flex: 1;
  min-width: 0;
  padding: 28px 32px 48px;
}
</style>
