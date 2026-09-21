import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'

const routes = [
  {
    path: '/',
    name: 'Home',
    component: () => import('@/views/Home.vue'),
    meta: { title: '首页' }
  },
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login.vue'),
    // guest：已登录用户不该再看到登录页
    meta: { title: '登录', guest: true }
  },
  {
    path: '/register',
    name: 'Register',
    component: () => import('@/views/Register.vue'),
    meta: { title: '注册', guest: true }
  },
  {
    path: '/profile',
    name: 'Profile',
    component: () => import('@/views/Profile.vue'),
    meta: { title: '个人中心', requiresAuth: true }
  },
  {
    path: '/publish',
    name: 'ProductPublish',
    component: () => import('@/views/ProductPublish.vue'),
    meta: { title: '发布闲置', requiresAuth: true }
  },
  {
    path: '/admin/categories',
    name: 'AdminCategoryManage',
    component: () => import('@/views/admin/CategoryManage.vue'),
    meta: { title: '分类管理', requiresAuth: true, requiresAdmin: true }
  },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

/**
 * 路由守卫。
 *
 * 说明：这里只做"有没有登录/是不是管理员"的**体验层**判断，
 * **不是权限控制** —— 真正的权限校验一律在后端（总指令第二十五条）。
 * 前端拦不住直接调接口的人，所以受保护接口被匿名/越权访问时必须由后端返回 401/403。
 *
 * requiresAdmin 必须 async：刷新直达管理页时 Pinia 是新实例，userInfo 为空、
 * 需先 await restore() 用令牌换回用户资料后才能判断角色；
 * 同步判断会把"已登录的管理员"误判成普通用户踢回首页（P3 实测踩坑）。
 */
router.beforeEach(async (to) => {
  const store = useUserStore()

  if (to.meta.requiresAuth && !store.isLogin) {
    // 带上 redirect，登录后回到原来想去的页面
    return { path: '/login', query: { redirect: to.fullPath } }
  }

  if (to.meta.requiresAdmin) {
    if (!store.isLogin) {
      return { path: '/login', query: { redirect: to.fullPath } }
    }
    // 令牌在但资料未恢复（刷新场景）：等待恢复完成再做角色判断
    if (!store.userInfo) {
      await store.restore()
    }
    if (!store.isAdmin) {
      return { path: '/' }
    }
  }

  if (to.meta.guest && store.isLogin) {
    return { path: '/' }
  }
})

router.afterEach((to) => {
  document.title = to.meta?.title ? `${to.meta.title} - 校园闲置交易平台` : '校园闲置交易平台'
})

export default router
