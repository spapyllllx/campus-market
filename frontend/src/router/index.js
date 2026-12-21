import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'

const routes = [
  {
    // 落地首页（P5+UI）：平台介绍 / hero / 精选好物 / 交易流程，游客可直接浏览。
    // 真正的「商品广场」已迁到 /market，避免「一上来就是商品列表」缺乏引导。
    path: '/',
    name: 'Landing',
    component: () => import('@/views/Landing.vue'),
    meta: { title: '换物局 · 校园闲置交易平台' }
  },
  {
    // P5：商品广场（游客可直接浏览、搜索、筛选）。原首页，迁至独立路由。
    path: '/market',
    name: 'ProductMarket',
    component: () => import('@/views/ProductMarket.vue'),
    meta: { title: '商品广场' }
  },
  {
    // 与商品广场是同一个组件、同一个后端接口，只差一个"可分享/可回退"的搜索结果地址。
    // 拆成独立路由的价值在于：URL 能表达"这是一次搜索"，而不是"首页带了一堆参数"。
    path: '/search',
    name: 'ProductSearch',
    component: () => import('@/views/ProductMarket.vue'),
    meta: { title: '搜索结果' }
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
    path: '/products/my',
    name: 'MyProducts',
    component: () => import('@/views/MyProducts.vue'),
    meta: { title: '我的商品', requiresAuth: true }
  },
  {
    // P6：我的收藏。与「我的商品」是两件事 —— 一个是我发布的，一个是我收藏的。
    path: '/favorites',
    name: 'MyFavorites',
    component: () => import('@/views/MyFavorites.vue'),
    meta: { title: '我的收藏', requiresAuth: true }
  },
  {
    // 2026-11-20 迭代十五：求购推荐 —— 我的求购帖 × 商品广场在售匹配
    // （契约 §8.2.1 GET /products/want-recommendations）。告诉求购的人"你要的东西广场已经有了"。
    path: '/want-matches',
    name: 'MyWantMatches',
    component: () => import('@/views/MyWantMatches.vue'),
    meta: { title: '求购推荐', requiresAuth: true }
  },
  {
    // P10：我的会话列表（平台内沟通入口）
    path: '/conversations',
    name: 'ConversationList',
    component: () => import('@/views/ConversationList.vue'),
    meta: { title: '我的消息', requiresAuth: true }
  },
  {
    // P12：我的交易（发起 / 收到 × 进行中 / 已完成 / 已取消）。
    // 消费 P11 已交付的 GET /trades（P12 仅把 status 扩为多值以支持聚合档，契约 §8.10.3）。
    // 可带 ?productId=x 收窄到某件商品（商品详情页 / 聊天页的"查看该商品的交易记录"入口）。
    path: '/trades',
    name: 'MyTrades',
    component: () => import('@/views/MyTrades.vue'),
    meta: { title: '我的交易', requiresAuth: true }
  },
  {
    // P13：我的评价（我发表的 / 我收到的，双向）。
    // 消费 P13 新增的 GET /reviews（接口契约 §8.11）。只查"我参与"的评价，后端恒受"我的"约束。
    path: '/reviews',
    name: 'MyReviews',
    component: () => import('@/views/MyReviews.vue'),
    meta: { title: '我的评价', requiresAuth: true }
  },
  {
    // P10：与某个卖家的聊天页（消息与商品关联）
    path: '/conversations/:id',
    name: 'Chat',
    component: () => import('@/views/Chat.vue'),
    meta: { title: '聊天', requiresAuth: true }
  },
  {
    path: '/products/:id/edit',
    name: 'ProductEdit',
    component: () => import('@/views/ProductEdit.vue'),
    meta: { title: '编辑商品', requiresAuth: true }
  },
  {
    // P5 商品详情：在售/交易中游客可见；其余状态后端返回 403/401，页面显示提示。
    // 注意它必须排在 /products/my 之后 —— 虽然 vue-router 4 会按"静态段优先于动态段"自动排序，
    // 但显式靠后写能让人一眼看出两者不会互相遮蔽。
    path: '/products/:id',
    name: 'ProductDetail',
    component: () => import('@/views/ProductDetail.vue'),
    meta: { title: '商品详情' }
  },
  {
    // P9/P15 管理后台：统一挂在 AdminLayout（深色侧边栏工作台）下，
    // 与前台的顶部导航购物体验明确区分 —— 管理员登录后进入的是"另一个工作区"。
    // requiresAdmin 只是体验层守卫，真正的权限校验在后端（/admin/** 双层鉴权）
    path: '/admin',
    component: () => import('@/views/admin/AdminLayout.vue'),
    children: [
      { path: '', redirect: '/admin/stats' },
      {
        // P15：管理员数据统计（数据概览 + 全平台统计，纯数字卡片）。
        // 所有数字来自后端聚合 SQL（§8.13），前端零聚合、零静态数字。
        path: 'stats',
        name: 'AdminStats',
        component: () => import('@/views/admin/AdminStats.vue'),
        meta: { title: '数据统计', requiresAuth: true, requiresAdmin: true }
      },
      {
        // 2026-11-19 新增：管理员商品管理（全量商品浏览 + 违规下架，理由必填）。
        // 补的洞：待复核队列只收 MANUAL_REVIEW 商品，已上架的问题商品此前无处置入口。
        path: 'products',
        name: 'AdminProductManage',
        component: () => import('@/views/admin/ProductManage.vue'),
        meta: { title: '商品管理', requiresAuth: true, requiresAdmin: true }
      },
      {
        // P9：管理员商品审核工作台（待复核队列 + 人工通过/拒绝 + 审核历史）。
        path: 'audits',
        name: 'AdminAuditManage',
        component: () => import('@/views/admin/AuditManage.vue'),
        meta: { title: '商品审核', requiresAuth: true, requiresAdmin: true }
      },
      {
        path: 'categories',
        name: 'AdminCategoryManage',
        component: () => import('@/views/admin/CategoryManage.vue'),
        meta: { title: '分类管理', requiresAuth: true, requiresAdmin: true }
      },
      {
        // 2026-11-18 违约与售后处理 L1：违约处理工作台（待处理申报 + 确认扣分 + 信誉日志）
        path: 'breaches',
        name: 'AdminBreachManage',
        component: () => import('@/views/admin/BreachManage.vue'),
        meta: { title: '违约处理', requiresAuth: true, requiresAdmin: true }
      },
      {
        // 2026-11-18 举报功能：商品举报处理（成立→下架 / 驳回→不变）
        path: 'reports',
        name: 'AdminReportManage',
        component: () => import('@/views/admin/ReportManage.vue'),
        meta: { title: '举报处理', requiresAuth: true, requiresAdmin: true }
      }
    ]
  },
  {
    // P0 阶段的工程骨架自检页（测后端连通性）。P5 起首页让给商品广场，
    // 这个页面仍有排障价值，因此保留路由但不在导航里暴露。
    path: '/dev/health',
    name: 'DevHealth',
    component: () => import('@/views/Home.vue'),
    meta: { title: '开发自检' }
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
  document.title = to.meta?.title ? `${to.meta.title} - 换物局` : '换物局'
})

export default router
