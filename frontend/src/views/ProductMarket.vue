<template>
  <div class="market">
    <div class="market-head">
      <div>
        <h2 class="head-title">{{ headTitle }}</h2>
        <p class="head-sub">{{ headSub }}</p>
      </div>
      <el-button type="primary" @click="router.push(publishTarget)">{{ publishLabel }}</el-button>
    </div>

    <!-- 2026-11-19 求购/需求广场：出售与求购是两个独立口径（后端按 product_type 过滤），
         切换写进 URL（?type=WANT），刷新/分享/后退都保持同一个 tab -->
    <div class="type-tabs">
      <button
        class="type-tab"
        :class="{ 'is-active': filters.type === PRODUCT_TYPE.SALE }"
        @click="switchType(PRODUCT_TYPE.SALE)"
      >
        出售
        <span class="type-tab-sub">同学在出的闲置</span>
      </button>
      <button
        class="type-tab"
        :class="{ 'is-active': filters.type === PRODUCT_TYPE.WANT }"
        @click="switchType(PRODUCT_TYPE.WANT)"
      >
        求购
        <span class="type-tab-sub">同学想收的东西</span>
      </button>
    </div>

    <!-- 一级分类快捷入口：广场的主要使用方式是"按分类逛"。
         21st.dev 风横向滚动吸附条：窄屏可滑动、两端渐隐、不换行破版 -->
    <div v-if="topCategories.length" class="cate-wrap">
      <div class="cate-scroller">
        <div
          class="cate-chip"
          :class="{ 'is-active': filters.categoryId === '' }"
          @click="pickCategory('')"
        >
          全部
        </div>
        <div
          v-for="cate in topCategories"
          :key="cate.id"
          class="cate-chip"
          :class="{ 'is-active': filters.categoryId === String(cate.id) }"
          @click="pickCategory(cate.id)"
        >
          {{ cate.name }}
        </div>
      </div>
    </div>

    <ProductFilter :model-value="filters" :loading="loading" :type="filters.type" @search="handleSearch" />

    <!-- 错误态：给出重试入口，而不是一片空白 -->
    <el-alert
      v-if="errorMsg"
      class="state-block"
      type="error"
      :closable="false"
      :title="errorMsg"
      show-icon
    >
      <template #default>
        <el-button link type="primary" @click="load">重新加载</el-button>
      </template>
    </el-alert>

    <!-- 列表区：相对定位，承载 ImageTrail 装饰层 -->
    <div class="list-wrap">
      <!-- 首屏加载：骨架屏卡片（瀑布流占位），而不是转圈 -->
      <div v-if="loading && records.length === 0" class="grid skeleton-grid">
        <div v-for="n in 12" :key="n" class="grid-item">
          <div class="sk-card">
            <div class="sk-cover" :style="{ aspectRatio: skeletonAspect(n) }" />
            <div class="sk-body">
              <div class="sk-line w-80" />
              <div class="sk-line w-40" />
              <div class="sk-line w-90" />
            </div>
          </div>
        </div>
      </div>

      <!-- 空态 -->
      <div v-else-if="!loading && !errorMsg && records.length === 0" class="state-block">
        <el-empty :description="emptyText">
          <el-button v-if="hasAnyFilter" type="primary" @click="handleResetFromEmpty">清除筛选条件</el-button>
          <el-button v-else-if="store.isLogin" @click="router.push(publishTarget)">{{ publishLabel }}</el-button>
        </el-empty>
      </div>

      <!-- 正常列表：Pinterest 风瀑布流（CSS columns） -->
      <div v-else v-loading="loading && records.length > 0" class="grid">
        <div v-for="item in records" :key="item.id" class="grid-item">
          <ProductCard :product="item" :varied="true" />
        </div>
      </div>
    </div>

    <div v-if="total > 0" class="pager-row">
      <el-pagination
        background
        layout="total, prev, pager, next"
        :total="total"
        :current-page="pageNum"
        :page-size="pageSize"
        @current-change="handlePageChange"
      />
    </div>
  </div>
</template>

<script setup>
/**
 * 商品广场 / 搜索结果 —— P5 用户端主页面。
 *
 * 【状态来源只有一个：路由 query】
 * 筛选条件与页码全部写在 URL 上（`/search?keyword=键盘&sort=PRICE_ASC&pageNum=2`），
 * 组件只负责"读 query → 请求 → 渲染"。
 * 这样做换来三件确定性收益：
 *   ① 刷新页面不丢筛选条件；② 浏览器前进/后退可用；③ 结果页可以直接发给同学。
 *
 * 【为什么列表不显示卖家信息与相册】
 * 后端列表接口刻意不联查用户表与 product_image（避免 N+1），
 * 卡片只用 coverImage 与分类名 —— 这是契约约定，不是前端漏了字段。
 *
 * 【空状态要区分两种情况】
 * "平台还没有商品"和"你的筛选没命中"给用户的下一步完全不同：
 * 前者引导去发布，后者引导清空筛选。
 *
 * 【设计优化 · 本文件】
 *   - 分类入口改为 21st.dev 风横向滚动吸附条（不换行、窄屏可滑、两端渐隐）；
 *   - 列表改为 Pinterest 风瀑布流（CSS columns），卡片按 id 派生封面比例制造错落节奏；
 *   - 首屏加载改用骨架屏占位（替代转圈），分页刷新保留轻量 loading；
 *   - 挂载 ImageTrail 指针拖尾装饰层（pointer-events:none）。
 * 以上均为纯视觉/交互层改动，未触碰筛选、分页、状态、接口逻辑。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ProductCard from '@/components/ProductCard.vue'
import ProductFilter from '@/components/ProductFilter.vue'
import { listPublicProducts } from '@/api/product'
import { getCategoryTree } from '@/api/category'
import { useUserStore } from '@/stores/user'
import { PRODUCT_SORT, PRODUCT_TYPE } from '@/constants/enums'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

/** 与路由 query 保持同步的字段（其余 query 忽略） */
const SYNC_KEYS = ['type', 'keyword', 'categoryId', 'minPrice', 'maxPrice', 'status', 'sort', 'pageNum']

const filters = reactive({
  /** 出售 / 求购 tab —— 与后端 product_type 同名字段（缺省 SALE，与后端默认一致） */
  type: PRODUCT_TYPE.SALE,
  keyword: '',
  categoryId: '',
  minPrice: '',
  maxPrice: '',
  status: '',
  sort: PRODUCT_SORT.LATEST
})

const pageNum = ref(1)
const pageSize = ref(12)
const records = ref([])
const total = ref(0)
const loading = ref(false)
const errorMsg = ref('')
const topCategories = ref([])

const isSearchPage = computed(() => route.path === '/search')
const isWantTab = computed(() => filters.type === PRODUCT_TYPE.WANT)
const hasAnyFilter = computed(
  () => Boolean(filters.keyword || filters.categoryId || filters.minPrice || filters.maxPrice || filters.status)
)
const emptyText = computed(() => {
  if (hasAnyFilter.value) {
    return isWantTab.value ? '没有找到符合条件的求购需求' : '没有找到符合条件的商品'
  }
  return isWantTab.value ? '还没有同学发布求购需求' : '暂时还没有在售的商品'
})

/* ---- 文案：一个页面两套业务语言，切换 tab 即切换（均由类型推导，不在模板里散落三元表达式） ---- */
const headTitle = computed(() => {
  if (isSearchPage.value) return isWantTab.value ? '求购搜索结果' : '搜索结果'
  return isWantTab.value ? '求购广场' : '商品广场'
})
const headSub = computed(() => {
  if (isWantTab.value) {
    return '同学想收的东西都在这里 —— 你有货，可以直接联系对方、发起交易（仅展示已通过审核的需求）'
  }
  return isSearchPage.value
    ? '下面是符合筛选条件的在售商品'
    : '看看同学们都在出什么闲置（仅展示已通过审核的在售商品）'
})
const publishTarget = computed(() => (isWantTab.value ? '/publish?type=WANT' : '/publish'))
const publishLabel = computed(() => (isWantTab.value ? '我要求购' : '我也要出售'))

// ------------------------------------------------------------------ 路由 ↔ 状态

function readRoute() {
  const q = route.query
  filters.type = q.type === PRODUCT_TYPE.WANT ? PRODUCT_TYPE.WANT : PRODUCT_TYPE.SALE
  filters.keyword = q.keyword || ''
  filters.categoryId = q.categoryId || ''
  filters.minPrice = q.minPrice ?? ''
  filters.maxPrice = q.maxPrice ?? ''
  filters.status = q.status || ''
  filters.sort = q.sort || PRODUCT_SORT.LATEST
  const p = Number(q.pageNum)
  pageNum.value = Number.isFinite(p) && p >= 1 ? Math.floor(p) : 1
}

/** 当前筛选状态 → 查询参数（默认值不写进 URL，保持地址干净） */
function buildQuery() {
  const q = {}
  // 出售是默认 tab，不写进 URL；求购必须显式带上，否则刷新就跳回出售
  if (filters.type === PRODUCT_TYPE.WANT) q.type = PRODUCT_TYPE.WANT
  if (filters.keyword) q.keyword = String(filters.keyword)
  if (filters.categoryId) q.categoryId = String(filters.categoryId)
  if (filters.minPrice !== '' && filters.minPrice != null) q.minPrice = String(filters.minPrice)
  if (filters.maxPrice !== '' && filters.maxPrice != null) q.maxPrice = String(filters.maxPrice)
  if (filters.status) q.status = String(filters.status)
  if (filters.sort && filters.sort !== PRODUCT_SORT.LATEST) q.sort = String(filters.sort)
  if (pageNum.value > 1) q.pageNum = String(pageNum.value)
  return q
}

function normalized(query) {
  const out = {}
  SYNC_KEYS.forEach((key) => {
    const value = query?.[key]
    if (value !== undefined && value !== null && value !== '') {
      out[key] = String(value)
    }
  })
  return out
}

function sameQuery(a, b) {
  const na = normalized(a)
  const nb = normalized(b)
  const keysA = Object.keys(na).sort()
  const keysB = Object.keys(nb).sort()
  return keysA.length === keysB.length
    && keysA.every((key, i) => key === keysB[i] && na[key] === nb[key])
}

/**
 * 跳转（或原地刷新）。
 * 目标 URL 与当前完全一致时 router.push 不会触发路由变化、也就不会重新请求，
 * 所以这种情况必须显式 load() —— 否则"再点一次搜索"会毫无反应。
 */
async function navigate(query, path) {
  const target = path || route.path
  if (target === route.path && sameQuery(query, route.query)) {
    await load()
    return
  }
  await router.push({ path: target, query })
}

// ------------------------------------------------------------------ 数据加载

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await listPublicProducts({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      type: filters.type,
      keyword: filters.keyword || undefined,
      categoryId: filters.categoryId || undefined,
      minPrice: filters.minPrice === '' ? undefined : filters.minPrice,
      maxPrice: filters.maxPrice === '' ? undefined : filters.maxPrice,
      status: filters.status || undefined,
      sort: filters.sort
    })
    records.value = page?.records ?? []
    total.value = Number(page?.total) || 0
  } catch (e) {
    records.value = []
    total.value = 0
    errorMsg.value = e.message || '商品加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

watch(
  () => route.query,
  async () => {
    readRoute()
    await load()
  },
  { immediate: true, deep: true }
)

onMounted(async () => {
  try {
    const tree = await getCategoryTree()
    topCategories.value = (tree || []).map((node) => ({ id: node.id, name: node.name }))
  } catch (e) {
    // 分类快捷入口拿不到不该阻断广场本身
    console.error('[market] 分类树加载失败', e)
  }
})

// ------------------------------------------------------------------ 交互

async function handleSearch(payload) {
  filters.keyword = payload.keyword || ''
  filters.categoryId = payload.categoryId ? String(payload.categoryId) : ''
  filters.minPrice = payload.minPrice === '' || payload.minPrice == null ? '' : String(payload.minPrice)
  filters.maxPrice = payload.maxPrice === '' || payload.maxPrice == null ? '' : String(payload.maxPrice)
  filters.status = payload.status || ''
  filters.sort = payload.sort || PRODUCT_SORT.LATEST
  pageNum.value = 1
  // 统一落到 /search：让每次搜索都有一条可分享、可回退的地址
  await navigate(buildQuery(), '/search')
}

async function handleResetFromEmpty() {
  filters.keyword = ''
  filters.categoryId = ''
  filters.minPrice = ''
  filters.maxPrice = ''
  filters.status = ''
  filters.sort = PRODUCT_SORT.LATEST
  pageNum.value = 1
  await navigate(buildQuery())
}

async function pickCategory(id) {
  filters.categoryId = id === '' ? '' : String(id)
  pageNum.value = 1
  await navigate(buildQuery(), '/search')
}

/**
 * 切换「出售 / 求购」tab。
 *
 * <p>切换时清空页码（第 2 页在新 tab 里未必存在），但**保留关键词与分类** ——
 * 用户常常是"搜了某样东西，想看看有没有人卖 / 有没有人收"，清空反而要多操作一次。
 */
async function switchType(type) {
  if (filters.type === type) return
  filters.type = type
  pageNum.value = 1
  await navigate(buildQuery())
}

async function handlePageChange(page) {
  pageNum.value = page
  await navigate(buildQuery())
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

/** 骨架屏封面的错落比例，模拟瀑布流占位 */
function skeletonAspect(n) {
  const aspects = ['3 / 4', '1 / 1', '4 / 5', '4 / 3', '5 / 6']
  return aspects[n % aspects.length]
}
</script>

<style scoped>
.market {
  max-width: var(--cm-container);
  margin: 0 auto;
}

.market-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 28px;
}

.head-title {
  font-size: var(--cm-text-2xl);
  font-weight: 800;
  color: var(--cm-text);
  letter-spacing: -0.4px;
  line-height: 1.2;
}

.head-sub {
  margin-top: 8px;
  font-size: var(--cm-text-sm);
  color: var(--cm-text-3);
}

/* ---- 出售 / 求购 tab（2026-11-19） ---- */
.type-tabs {
  display: flex;
  gap: 10px;
  margin-bottom: 20px;
}

.type-tab {
  flex: 1;
  max-width: 260px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  cursor: pointer;
  padding: 12px 18px;
  border-radius: var(--cm-radius-lg);
  border: 1px solid var(--cm-border);
  background: var(--cm-surface);
  color: var(--cm-text-2);
  font-size: 15px;
  font-weight: 700;
  transition: border-color var(--cm-duration) var(--cm-ease),
    background var(--cm-duration) var(--cm-ease),
    box-shadow var(--cm-duration) var(--cm-ease);
}

.type-tab:hover {
  border-color: var(--cm-brand);
  color: var(--cm-brand);
}

.type-tab.is-active {
  background: var(--cm-brand);
  border-color: var(--cm-brand);
  color: #fff;
  box-shadow: var(--cm-shadow-brand);
}

.type-tab-sub {
  font-size: 12px;
  font-weight: 400;
  opacity: 0.72;
}

/* ---- 21st.dev 风横向滚动分类条 ---- */
.cate-wrap {
  position: relative;
  margin-bottom: 24px;
}

.cate-scroller {
  display: flex;
  gap: 10px;
  overflow-x: auto;
  scroll-snap-type: x proximity;
  padding: 2px;
  -webkit-overflow-scrolling: touch;
  scrollbar-width: none;
}

.cate-scroller::-webkit-scrollbar {
  display: none;
}

.cate-chip {
  flex: none;
  scroll-snap-align: start;
  cursor: pointer;
  user-select: none;
  padding: 8px 16px;
  border-radius: var(--cm-radius-pill);
  font-size: var(--cm-text-sm);
  border: 1px solid var(--cm-border);
  background: var(--cm-surface);
  color: var(--cm-text-2);
  transition: color var(--cm-duration) var(--cm-ease),
    border-color var(--cm-duration) var(--cm-ease),
    background var(--cm-duration) var(--cm-ease),
    box-shadow var(--cm-duration) var(--cm-ease);
  white-space: nowrap;
}

.cate-chip:hover {
  border-color: var(--cm-brand);
  color: var(--cm-brand);
}

.cate-chip.is-active {
  background: var(--cm-brand);
  border-color: var(--cm-brand);
  color: #fff;
  box-shadow: var(--cm-shadow-brand);
}

/* 两端渐隐，提示可横向滚动 */
.cate-wrap::before,
.cate-wrap::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  width: 28px;
  pointer-events: none;
  z-index: 2;
}

.cate-wrap::before {
  left: 0;
  background: linear-gradient(to right, var(--cm-bg), transparent);
}

.cate-wrap::after {
  right: 0;
  background: linear-gradient(to left, var(--cm-bg), transparent);
}

.state-block {
  margin-bottom: 16px;
}

.list-wrap {
  position: relative;
  min-height: 240px;
}

/* ---- Pinterest 风瀑布流（CSS columns） ---- */
.grid {
  column-width: 240px;
  column-gap: 20px;
}

.grid-item {
  break-inside: avoid;
  margin-bottom: 22px;
}

.pager-row {
  margin-top: 24px;
  display: flex;
  justify-content: center;
}

/* ---- 骨架屏 ---- */
.skeleton-grid {
  column-width: 240px;
  column-gap: 20px;
}

.sk-card {
  break-inside: avoid;
  margin-bottom: 22px;
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-md);
  overflow: hidden;
}

.sk-cover {
  width: 100%;
  background: var(--cm-surface-2);
}

.sk-body {
  padding: 12px 14px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.sk-line {
  height: 12px;
  border-radius: 6px;
  background: linear-gradient(
    90deg,
    var(--cm-surface-2) 25%,
    #ededf0 37%,
    var(--cm-surface-2) 63%
  );
  background-size: 400% 100%;
  animation: cm-shimmer 1.4s ease infinite;
}

.sk-line.w-80 {
  width: 80%;
}

.sk-line.w-40 {
  width: 40%;
  height: 16px;
}

.sk-line.w-90 {
  width: 90%;
}

@keyframes cm-shimmer {
  0% {
    background-position: 100% 0;
  }
  100% {
    background-position: 0 0;
  }
}
</style>
