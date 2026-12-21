<template>
  <el-card class="my-products-card">
    <template #header>
      <div class="header-row">
        <span>我的发布</span>
        <div class="header-actions">
          <el-button type="primary" @click="router.push('/publish')">发布出售</el-button>
          <el-button type="success" plain @click="router.push('/publish?type=WANT')">发布求购</el-button>
        </div>
      </div>
    </template>

    <el-tabs v-model="activeGroup">
      <el-tab-pane
        v-for="group in GROUPS"
        :key="group.key"
        :name="group.key"
        :label="groupLabel(group)"
      />
    </el-tabs>

    <el-table v-loading="loading" :data="records" style="width: 100%">
      <el-table-column label="图片" width="90">
        <template #default="{ row }">
          <img v-if="row.coverImage" :src="row.coverImage" class="list-thumb" alt="商品主图" />
          <span v-else class="no-image">无图</span>
        </template>
      </el-table-column>

      <el-table-column prop="title" label="标题" min-width="180" show-overflow-tooltip />

      <!-- 2026-11-19 求购/需求广场：出售帖与求购帖在同一个列表里，必须一眼看出是哪一种 -->
      <el-table-column label="类型" width="80">
        <template #default="{ row }">
          <el-tag
            :type="row.productType === PRODUCT_TYPE.WANT ? 'success' : 'info'"
            size="small"
            effect="plain"
          >
            {{ row.productTypeLabel || '出售' }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column prop="categoryName" label="分类" width="130" show-overflow-tooltip />

      <el-table-column :label="'价格'" width="100">
        <template #default="{ row }">￥{{ row.price }}</template>
      </el-table-column>

      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status)" size="small">{{ row.statusLabel }}</el-tag>
        </template>
      </el-table-column>

      <!-- P7：拒绝原因只对发布者可见（后端只在本人的接口里返回该字段），帮助用户知道改什么 -->
      <el-table-column label="拒绝原因" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <span v-if="row.status === PRODUCT_STATUS.REJECTED && row.rejectReason" class="reject-reason">
            {{ row.rejectReason }}
          </span>
          <span v-else class="no-image">—</span>
        </template>
      </el-table-column>

      <el-table-column label="更新时间" width="170">
        <template #default="{ row }">{{ row.updateTime }}</template>
      </el-table-column>

      <el-table-column label="操作" width="300" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openAuditDialog(row)">审核记录</el-button>
          <el-button v-if="canEdit(row)" link type="primary" size="small" @click="goEdit(row)">编辑</el-button>
          <el-button v-if="row.status === PRODUCT_STATUS.ON_SALE" link type="warning" size="small"
                     @click="handleOffShelf(row)">下架</el-button>
          <el-button v-if="row.status === PRODUCT_STATUS.OFF_SHELF" link type="success" size="small"
                     @click="handleReApply(row)">重新上架</el-button>
          <el-button v-if="canDelete(row)" link type="danger" size="small"
                     @click="handleDelete(row)">删除</el-button>
          <span v-if="isLocked(row)" class="locked-tip">已锁定</span>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="该分组下暂无商品" />
      </template>
    </el-table>

    <div class="pager-row">
      <el-pagination
        background
        layout="total, prev, pager, next"
        :total="total"
        :current-page="pageNum"
        :page-size="pageSize"
        @current-change="handlePageChange"
      />
    </div>

    <!-- P7：审核记录对话框（GET /products/{id}/audits，仅所有者可查） -->
    <el-dialog v-model="auditDialogVisible" :title="`审核记录 — ${auditProduct?.title || ''}`" width="720px">
      <el-table v-loading="auditLoading" :data="auditRecords" style="width: 100%">
        <el-table-column prop="auditTime" label="审核时间" width="170" />
        <el-table-column label="结论" width="110">
          <template #default="{ row }">
            <el-tag :type="row.auditResult === 'PASS' ? 'success' : row.auditResult === 'REJECT' ? 'danger' : 'warning'"
                    size="small">{{ row.auditResultLabel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="auditSourceLabel" label="来源" width="90" />
        <el-table-column prop="auditComment" label="审核意见" min-width="240" show-overflow-tooltip />
        <template #empty>
          <el-empty description="该商品暂无审核记录" />
        </template>
      </el-table>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 我的商品页 —— P4 落地 · P7 扩展。
 *
 * 「按状态分组」的实现方式：
 *   标签页 = 业务分组（分组 → 一组后端状态枚举），分组计数来自 GET /products/my/stats。
 *   之所以不直接按枚举一状态一个标签，是因为业务上"待审核"要同时涵盖
 *   待审核 / AI审核中 / 人工复核中（P7 起同步审核让前两个成事务内瞬时态，
 *   但 MANUAL_REVIEW（转人工复核）会真实停留，分组逻辑保持不变）。
 *
 * P7 扩展：
 *   - 列表新增「拒绝原因」列（REJECTED 行展示 rejectReason，仅所有者可见）；
 *   - 操作列新增「审核记录」入口（GET /products/{id}/audits），可查看每次发布 /
 *     编辑 / 重新申请的审核结论与意见。
 *
 * 状态文案一律用后端返回的 statusLabel，前端不自行翻译枚举（总指令第二十七条）。
 * 按钮的显示只是体验优化，真正的权限与状态校验都在后端（总指令第二十五条）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { deleteProduct, getMyProductStats, getProductAudits, listMyProducts, updateProductStatus } from '@/api/product'
import { PRODUCT_STATUS, PRODUCT_TYPE } from '@/constants/enums'

const router = useRouter()

const GROUPS = [
  { key: 'ALL', label: '全部', statuses: [] },
  { key: 'PENDING', label: '待审核',
    statuses: [PRODUCT_STATUS.PENDING_REVIEW, PRODUCT_STATUS.AI_REVIEWING,
      PRODUCT_STATUS.MANUAL_REVIEW, PRODUCT_STATUS.APPROVED] },
  { key: 'ON_SALE', label: '在售 / 正在求购', statuses: [PRODUCT_STATUS.ON_SALE] },
  { key: 'REJECTED', label: '审核拒绝', statuses: [PRODUCT_STATUS.REJECTED] },
  { key: 'TRADING', label: '交易中', statuses: [PRODUCT_STATUS.TRADING] },
  { key: 'SOLD', label: '已售出', statuses: [PRODUCT_STATUS.SOLD] },
  { key: 'OFF_SHELF', label: '已下架', statuses: [PRODUCT_STATUS.OFF_SHELF] },
  { key: 'DRAFT', label: '草稿', statuses: [PRODUCT_STATUS.DRAFT] }
]

/** 交易中/已售出：后端锁死编辑与删除，前端不再给按钮 */
const LOCKED_STATUSES = [PRODUCT_STATUS.TRADING, PRODUCT_STATUS.SOLD]

const activeGroup = ref('ALL')
const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const loading = ref(false)
const stats = ref({})

const currentGroup = computed(() => GROUPS.find((g) => g.key === activeGroup.value) || GROUPS[0])

function groupCount(group) {
  if (!group.statuses.length) {
    // "全部" = 所有状态计数之和
    return Object.values(stats.value).reduce((sum, n) => sum + (Number(n) || 0), 0)
  }
  return group.statuses.reduce((sum, s) => sum + (Number(stats.value[s]) || 0), 0)
}

function groupLabel(group) {
  return `${group.label}（${groupCount(group)}）`
}

function isLocked(row) {
  return LOCKED_STATUSES.includes(row.status)
}

function canEdit(row) {
  return !isLocked(row)
}

/** 在售必须先下架再删除（与后端 requireDeletableStatus 一致） */
function canDelete(row) {
  return !isLocked(row) && row.status !== PRODUCT_STATUS.ON_SALE
}

function statusTagType(status) {
  switch (status) {
    case PRODUCT_STATUS.ON_SALE:
      return 'success'
    case PRODUCT_STATUS.REJECTED:
      return 'danger'
    case PRODUCT_STATUS.PENDING_REVIEW:
    case PRODUCT_STATUS.AI_REVIEWING:
    case PRODUCT_STATUS.MANUAL_REVIEW:
      return 'warning'
    case PRODUCT_STATUS.TRADING:
      return 'primary'
    default:
      return 'info'
  }
}

async function loadStats() {
  try {
    stats.value = await getMyProductStats()
  } catch (e) {
    // 统计失败不该阻断列表展示
    console.error('[my-products] 状态统计加载失败', e)
  }
}

async function loadList() {
  loading.value = true
  try {
    const page = await listMyProducts({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      statuses: currentGroup.value.statuses
    })
    records.value = page.records || []
    total.value = Number(page.total) || 0
  } catch (e) {
    records.value = []
    total.value = 0
    ElMessage.error(e.message || '商品列表加载失败')
  } finally {
    loading.value = false
  }
}

async function refresh() {
  await Promise.all([loadList(), loadStats()])
}

function handlePageChange(page) {
  pageNum.value = page
  loadList()
}

watch(activeGroup, () => {
  pageNum.value = 1
  loadList()
})

onMounted(refresh)

function goEdit(row) {
  router.push(`/products/${row.id}/edit`)
}

// ------------------------------------------------------------------ 审核记录（P7）

const auditDialogVisible = ref(false)
const auditLoading = ref(false)
const auditRecords = ref([])
const auditProduct = ref(null)

async function openAuditDialog(row) {
  auditProduct.value = row
  auditDialogVisible.value = true
  auditLoading.value = true
  auditRecords.value = []
  try {
    auditRecords.value = (await getProductAudits(row.id)) || []
  } catch (e) {
    ElMessage.error(e.message || '审核记录加载失败')
  } finally {
    auditLoading.value = false
  }
}

async function handleOffShelf(row) {
  try {
    await ElMessageBox.confirm(`确定要下架「${row.title}」吗？下架后其他同学将看不到该商品。`, '下架确认', {
      type: 'warning',
      confirmButtonText: '下架',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    const updated = await updateProductStatus(row.id, PRODUCT_STATUS.OFF_SHELF)
    ElMessage.success(updated?.responseMessage || '商品已下架')
    await refresh()
  } catch (e) {
    ElMessage.error(e.message || '下架失败')
  }
}

async function handleReApply(row) {
  try {
    await ElMessageBox.confirm(
      `重新上架「${row.title}」需要再次通过审核，确定继续吗？`, '重新上架确认', {
        type: 'warning',
        confirmButtonText: '重新上架',
        cancelButtonText: '取消'
      })
  } catch {
    return
  }
  try {
    // P7：重新申请上架会触发同步审核并直接落终态，提示语用后端返回的结论原文
    const updated = await updateProductStatus(row.id, PRODUCT_STATUS.PENDING_REVIEW)
    ElMessage.success(updated?.responseMessage || '商品已重新提交审核')
    await refresh()
  } catch (e) {
    ElMessage.error(e.message || '操作失败')
  }
}

async function handleDelete(row) {
  try {
    await ElMessageBox.confirm(`确定要删除「${row.title}」吗？删除后不可恢复。`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await deleteProduct(row.id)
    ElMessage.success('商品已删除')
    await refresh()
  } catch (e) {
    ElMessage.error(e.message || '删除失败')
  }
}
</script>

<style scoped>
.my-products-card {
  max-width: 1100px;
  margin: 0 auto;
}

.header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

/* 出售 / 求购两个发布入口并排 */
.header-actions {
  display: flex;
  gap: 8px;
}

.list-thumb {
  width: 56px;
  height: 56px;
  object-fit: cover;
  border-radius: 4px;
  display: block;
}

.no-image {
  font-size: 12px;
  color: #c0c4cc;
}

.locked-tip {
  font-size: 12px;
  color: #c0c4cc;
}

.pager-row {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
</style>
