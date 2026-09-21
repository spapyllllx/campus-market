<template>
  <div class="market">
    <div class="market-head">
      <div>
        <h2 class="head-title">{{ isSearchPage ? '搜索结果' : '商品广场' }}</h2>
        <p class="head-sub">
          {{ isSearchPage ? '下面是符合筛选条件的在售商品' : '看看同学们都在出什么闲置（仅展示已通过审核的在售商品）' }}
        </p>
      </div>
      <el-button v-if="store.isLogin" type="primary" @click="router.push('/publish')">我也要发布</el-button>
    </div>

    <!-- 一级分类快捷入口：广场的主要使用方式是"按分类逛" -->
    <div v-if="topCategories.length" class="cate-row">
      <el-tag
        class="cate-chip"
        :effect="filters.categoryId === '' ? 'dark' : 'plain'"
        @click="pickCategory('')"
      >
        全部
      </el-tag>
      <el-tag
        v-for="cate in topCategories"
        :key="cate.id"
        class="cate-chip"
        :effect="filters.categoryId === String(cate.id) ? 'dark' : 'plain'"
        @click="pickCategory(cate.id)"
      >
        {{ cate.name }}
      </el-tag>
    </div>

    <ProductFilter :model-value="filters" :loading="loading" @search="handleSearch" />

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

    <div v-loading="loading" class="list-wrap">
      <div v-if="!loading && !errorMsg && records.length === 0" class="state-block">
        <el-empty :description="emptyText">
          <el-button v-if="hasAnyFilter" type="primary" @click="handleResetFromEmpty">清除筛选条件</el-button>
          <el-button v-else-if="store.isLogin" @click="router.push('/publish')">去发布第一件闲置</el-button>
        </el-empty>
      </div>

      <div v-else class="grid">
        <ProductCard v-for="item in records" :key="item.id" :product="item" />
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
 * 反面做法（用组件内部 state 存筛选）在"翻页后筛选条件被重置"这类问题上很难自证正确。
 *
 * 【为什么列表不显示卖家信息与相册】
 * 后端列表接口刻意不联查用户表与 product_image（避免 N+1），
 * 卡片只用 coverImage 与分类名 —— 这是契约约定，不是前端漏了字段。
 *
 * 【空状态要区分两种情况】
 * "平台还没有商品"和"你的筛选没命中"给用户的下一步完全不同：
 * 前者引导去发布，后者引导清空筛选。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ProductCard from '@/components/ProductCard.vue'
import ProductFilter from '@/components/ProductFilter.vue'
import { listPublicProducts } from '@/api/product'
import { getCategoryTree } from '@/api/category'
import { useUserStore } from '@/stores/user'
import { PRODUCT_SORT } from '@/constants/enums'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

/** 与路由 query 保持同步的字段（其余 query 忽略） */
const SYNC_KEYS = ['keyword', 'categoryId', 'minPrice', 'maxPrice', 'status', 'sort', 'pageNum']

const filters = reactive({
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
const hasAnyFilter = computed(
  () => Boolean(filters.keyword || filters.categoryId || filters.minPrice || filters.maxPrice || filters.status)
)
const emptyText = computed(() => (hasAnyFilter.value ? '没有找到符合条件的商品' : '暂时还没有在售的商品'))

// ------------------------------------------------------------------ 路由 ↔ 状态

function readRoute() {
  const q = route.query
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

async function handlePageChange(page) {
  pageNum.value = page
  await navigate(buildQuery())
  window.scrollTo({ top: 0, behavior: 'smooth' })
}
</script>

<style scoped>
.market {
  max-width: 1160px;
  margin: 0 auto;
}

.market-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.head-title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.head-sub {
  margin-top: 6px;
  font-size: 13px;
  color: #909399;
}

.cate-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 16px;
}

.cate-chip {
  cursor: pointer;
  user-select: none;
}

.state-block {
  margin-bottom: 16px;
}

.list-wrap {
  min-height: 220px;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 16px;
}

.pager-row {
  margin-top: 20px;
  display: flex;
  justify-content: center;
}
</style>
