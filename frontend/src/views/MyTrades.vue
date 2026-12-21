<template>
  <div class="trades-page">
    <div class="head">
      <div>
        <h2 class="head-title">我的交易</h2>
        <p class="head-sub">
          当前筛选下共 {{ total }} 笔；「发起 / 收到」与「状态」是两个可叠加的维度
        </p>
      </div>
      <el-button @click="router.push('/')">去商品广场逛逛</el-button>
    </div>

    <!-- 参数 D：从商品详情页 / 聊天页带 productId 进来时，明确告诉用户"这是被收窄的结果"，
         并给一个一键回到全部交易的出口 —— 否则用户会以为"我的交易怎么只有一笔"。 -->
    <div v-if="productIdFilter" class="scope-row">
      <el-tag type="info" size="small" effect="plain">
        只看该商品（ID {{ productIdFilter }}）
      </el-tag>
      <el-button link type="primary" size="small" @click="clearProductFilter">查看全部交易</el-button>
    </div>

    <!-- 筛选：role（分段按钮）+ status（标签页）。两个维度都直接映射后端参数，前端不推导状态机。 -->
    <div class="filter-row">
      <el-radio-group v-model="roleFilter" size="small">
        <el-radio-button
          v-for="option in ROLE_OPTIONS"
          :key="option.value"
          :value="option.value"
        >
          {{ option.label }}
        </el-radio-button>
      </el-radio-group>
    </div>

    <el-tabs v-model="statusFilter">
      <el-tab-pane
        v-for="group in STATUS_GROUPS"
        :key="group.key"
        :name="group.key"
        :label="group.label"
      />
    </el-tabs>

    <!-- 错误态：给重试入口而不是白屏 -->
    <el-alert
      v-if="errorMsg"
      class="state-block"
      type="error"
      :closable="false"
      show-icon
      :title="errorMsg"
    >
      <template #default>
        <el-button link type="primary" @click="load">重新加载</el-button>
      </template>
    </el-alert>

    <div v-loading="loading" class="list-wrap">
      <!-- 空态：区分"一笔交易都没有"与"这个筛选条件下没有" —— 前者引导去逛商品，后者引导换筛选 -->
      <div v-if="!loading && !errorMsg && records.length === 0" class="state-block">
        <el-empty :description="emptyText">
          <el-button v-if="hasFilter" @click="resetFilters">清空筛选</el-button>
          <el-button v-else type="primary" @click="router.push('/')">去商品广场看看</el-button>
        </el-empty>
      </div>

      <div v-else class="trade-list">
        <TradeCard
          v-for="item in records"
          :key="item.id"
          :trade="item"
          @changed="handleChanged"
        />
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
 * 我的交易 —— P12 新增（接口契约 §8.10.3 `GET /trades`）。
 *
 * 【与「我的商品」「我的收藏」的分工】
 * 三者都是"个人数据"页，主体不同：我的商品 = 我发布的；我的收藏 = 我收藏的；
 * 本页 = 我参与的交易（买 / 卖双向）。页面骨架照 `MyFavorites.vue` 的四态，分组写法照 `MyProducts.vue`。
 *
 * 【为什么 tab 用聚合档而不是一个状态一个 tab】
 * 「我的商品」用的是聚合分组（待审核 = 待审核 + AI审核中 + 人工复核 + 已通过），
 * 本页与之对齐（「进行中」= 待确认 + 已接受 + 交易中），交互口径一致。
 * 后端为此把 `TradeQuery.status` 由单值扩为多值（P12 的唯一后端改动，契约 §8.10.3），
 * 所以这里传的是**逗号分隔的枚举名**，不是前端自己拼 SQL。
 *
 * 【为什么不用前端拼中文状态】
 * 卡片上的状态中文一律来自后端 `statusLabel`（`TradeCard` 负责展示）；
 * 本页只负责"按状态筛选"，tab 文案是**业务分组名**（与「我的商品」的「待审核」同类），
 * 不动状态机、不判断"能不能点"（那是后端 `can*` 的事，见 TradeCard）。
 *
 * 【动作后的刷新】
 * `TradeCard` 完成流转后 `emit('changed', 最新 TradeVO)`；本页**重载当前页**并保持
 * `pageNum` 与两个筛选维度不变 —— 用户在"已接受"档点了确认，刷新后应还留在原档看到结果。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { listTrades } from '@/api/trade'
import { TRADE_STATUS } from '@/constants/enums'
import TradeCard from '@/components/TradeCard.vue'

const route = useRoute()
const router = useRouter()

/** role 维度：全部 / 我发起的 / 我收到的（后端 role=initiated|received） */
const ROLE_OPTIONS = [
  { value: '', label: '全部' },
  { value: 'initiated', label: '我发起的' },
  { value: 'received', label: '我收到的' }
]

/**
 * status 维度：聚合档。
 * value 为空数组 = 不带 status 参数（后端返回全部状态）。
 * 顺序即展示顺序：先活跃、后终态。
 */
const STATUS_GROUPS = [
  { key: 'ALL', label: '全部', statuses: [] },
  { key: 'ACTIVE', label: '进行中',
    statuses: [TRADE_STATUS.PENDING, TRADE_STATUS.ACCEPTED, TRADE_STATUS.TRADING] },
  { key: 'COMPLETED', label: '已完成', statuses: [TRADE_STATUS.COMPLETED] },
  { key: 'CANCELLED', label: '已取消', statuses: [TRADE_STATUS.CANCELLED] }
]

const records = ref([])
const total = ref(0)
const pageNum = ref(1)
/** 参数 C：固定 10（后端缺省值），不做 10/20/50 切换器 —— 后端 pageSize 上限 100，多档只会多出无效组合 */
const pageSize = ref(10)
const loading = ref(false)
const errorMsg = ref('')

const roleFilter = ref('')
const statusFilter = ref('ALL')
/** 参数 D：从商品详情页 / 聊天页带进来的 productId 收窄（列表页自己的筛选维度只有 role + status） */
const productIdFilter = ref(null)

const currentGroup = computed(
  () => STATUS_GROUPS.find((g) => g.key === statusFilter.value) || STATUS_GROUPS[0]
)

const hasFilter = computed(
  () => Boolean(roleFilter.value) || statusFilter.value !== 'ALL' || Boolean(productIdFilter.value)
)

const emptyText = computed(() =>
  hasFilter.value ? '这个筛选条件下还没有交易' : '你还没有任何交易记录'
)

function statusParam() {
  // 空数组 → 不传该参数（不要传空串，那会被后端当成"有值但非法"）
  const statuses = currentGroup.value.statuses
  return statuses.length ? statuses.join(',') : undefined
}

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await listTrades({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      role: roleFilter.value || undefined,
      status: statusParam(),
      productId: productIdFilter.value ?? undefined
    })
    records.value = page?.records ?? []
    total.value = Number(page?.total) || 0
  } catch (e) {
    records.value = []
    total.value = 0
    errorMsg.value = e.message || '交易列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

/** 任一筛选维度变化都必须把页码归 1：否则从第 3 页切档会拿到空列表，看起来像"筛选坏了" */
function applyFilterChange() {
  pageNum.value = 1
  load()
}

function handlePageChange(page) {
  pageNum.value = page
  load()
}

/**
 * 交易卡片里的流转成功后：把筛选档切到最新状态所属的组再刷新。
 *
 * <p>2026-11-18 实测反馈：在「进行中」档点「确认完成」后，交易离开该档，
 * 用户看到的是"卡片凭空消失"，不知道要去「已完成」找「去评价」入口。
 * 现在流转成功后跟着交易走：完成 → 自动切「已完成」（去评价按钮就在眼前）、
 * 取消 → 自动切「已取消」。若最新状态仍属当前档，则只重载当前页。
 */
async function handleChanged(latest) {
  if (latest?.status) {
    const group = STATUS_GROUPS.find((g) => g.statuses.includes(latest.status))
    if (group && group.key !== statusFilter.value) {
      statusFilter.value = group.key // watcher 会自动归 1 页并重载
      return
    }
  }
  await load()
}

function resetFilters() {
  roleFilter.value = ''
  statusFilter.value = 'ALL'
  productIdFilter.value = null
  syncQuery(null)
  applyFilterChange()
}

function clearProductFilter() {
  productIdFilter.value = null
  syncQuery(null)
  applyFilterChange()
}

/** 把 productId 同步回 URL —— 让"只看某商品的交易"这个视图可分享、可回退 */
function syncQuery(value) {
  const query = { ...route.query }
  if (value === null || value === undefined) {
    delete query.productId
  } else {
    query.productId = String(value)
  }
  router.replace({ path: '/trades', query })
}

watch(roleFilter, applyFilterChange)
watch(statusFilter, applyFilterChange)

/**
 * 解析 URL 上的 productId。
 *
 * 注意这里**不能**只靠下面那个 watcher 的 `immediate: true` 来触发首次加载：
 * 裸 `/trades`（无 query）时旧值和新值都是 null，会被"值没变就不重载"的短路 return 吃掉，
 * 结果是**首次进入页面永远不加载列表**（P12 E2E 首轮实测到的真实缺陷：
 * 必须点一下 tab 才出数据）。所以首次加载由 `onMounted` 显式负责，
 * watcher 只管"页内 URL 变化"（浏览器前进/后退、外部入口跳进来）。
 */
function parseProductId(raw) {
  if (raw === undefined || raw === null || raw === '') return null
  const n = Number(raw)
  return Number.isFinite(n) ? n : null
}

watch(
  () => route.query.productId,
  (value) => {
    const next = parseProductId(value)
    if (next === productIdFilter.value) return
    productIdFilter.value = next
    pageNum.value = 1
    load()
  }
)

onMounted(() => {
  productIdFilter.value = parseProductId(route.query.productId)
  load()
})
</script>

<style scoped>
.trades-page {
  max-width: 900px;
  margin: 0 auto;
}

.head {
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

.scope-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.filter-row {
  margin-bottom: 4px;
}

.state-block {
  margin-bottom: 16px;
}

.list-wrap {
  min-height: 200px;
}

.pager-row {
  margin-top: 20px;
  display: flex;
  justify-content: center;
}
</style>
