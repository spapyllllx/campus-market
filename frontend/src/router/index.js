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
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

/**
 * 路由守卫。
 *
 * 说明：这里只做"有没有登录"的判断，属于用户体验层面的拦截，
 * **不是权限控制** —— 真正的权限校验一律在后端（总指令第二十五条）。
 * 前端拦不住直接调接口的人，所以受保护接口被匿名访问时必须由后端返回 401。
 */
router.beforeEach((to) => {
  const store = useUserStore()

  if (to.meta.requiresAuth && !store.isLogin) {
    // 带上 redirect，登录后回到原来想去的页面
    return { path: '/login', query: { redirect: to.fullPath } }
  }

  if (to.meta.guest && store.isLogin) {
    return { path: '/' }
  }
})

router.afterEach((to) => {
  document.title = to.meta?.title ? `${to.meta.title} - 校园闲置交易平台` : '校园闲置交易平台'
})

export default router
