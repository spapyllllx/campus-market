<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <span>举报处理</span>
        <div>
          <el-button @click="load">刷新</el-button>
        </div>
      </div>
    </template>

    <el-tabs v-model="activeTab" @tab-change="handleTabChange">
      <el-tab-pane :label="`待处理（${pendingTotal}）`" name="PENDING" />
      <el-tab-pane :label="`已成立（${acceptedTotal}）`" name="ACCEPTED" />
      <el-tab-pane :label="`已驳回（${rejectedTotal}）`" name="REJECTED" />
      <el-tab-pane label="全部" name="ALL" />
    </el-tabs>

    <el-form inline class="filter-bar" @submit.prevent>
      <el-form-item label="举报原因">
        <el-select v-model="reasonFilter" placeholder="全部原因" clearable style="width: 220px" @change="handleFilterChange">
          <el-option
            v-for="opt in REPORT_REASON_OPTIONS"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
      </el-form-item>
    </el-form>

    <el-alert
      v-if="activeTab === 'PENDING'"
      type="info"
      :closable="false"
      show-icon
      title="「举报成立」会把商品下架（OFF_SHELF）；「举报不成立」不会改动商品。处理结果不可翻转，请核对后操作。"
      class="tab-tip"
    />

    <el-table v-loading="loading" :data="records" border>
      <el-table-column label="被举报商品" min-width="220">
        <template #default="{ row }">
          <div class="cell-main">{{ row.productTitle || '（商品已删除）' }}</div>
          <div class="cell-sub">商品ID {{ row.targetId }}</div>
        </template>
      </el-table-column>
      <el-table-column label="商品状态" width="110" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.productStatus" size="small" :type="statusTagType(row.productStatus)">
            {{ row.productStatusLabel }}
          </el-tag>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="举报原因" width="130" align="center">
        <template #default="{ row }">
          <el-tag size="small" type="warning" effect="plain">{{ row.reasonTypeLabel }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="补充说明" min-width="220">
        <template #default="{ row }">
          <span class="desc-text">{{ row.description || '（未填写）' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="举报人" width="120">
        <template #default="{ row }">{{ row.reporterNickname || '匿名' }}</template>
      </el-table-column>
      <el-table-column label="举报时间" width="160">
        <template #default="{ row }">{{ formatTime(row.createTime) }}</template>
      </el-table-column>
      <el-table-column label="处理情况" width="150">
        <template #default="{ row }">
          <el-tag size="small" :type="reportStatusTagType(row.status)">{{ row.statusLabel }}</el-tag>
          <div v-if="row.handleNote" class="cell-sub">{{ row.handleNote }}</div>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="150" align="center">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING'">
            <el-button
              size="small"
              type="danger"
              :loading="actingId === row.id"
              @click="handle(row, 'ACCEPT')"
            >
              成立
            </el-button>
            <el-button
              size="small"
              :loading="actingId === row.id"
              @click="handle(row, 'REJECT')"
            >
              驳回
            </el-button>
          </template>
          <span v-else class="cell-sub">已处理</span>
        </template>
      </el-table-column>
    </el-table>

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
  </el-card>
</template>

<script setup>
/**
 * 管理员举报处理页（2026-11-18 举报功能）。
 *
 * 与「违约处理」的分工：
 *   违约 = 交易内不按约履行 → 扣信誉分；
 *   举报 = 商品本身有问题 → 成立则下架商品。
 *
 * 处置口径：
 *   - 只有 PENDING 可操作，已处理的只读（后端重复处理 409，前端也不给按钮）；
 *   - 「成立」调用后端后商品会变 OFF_SHELF，列表里商品状态列会如实反映（数据以后端为准）。
 */
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { REPORT_REASON_OPTIONS, handleReport, listAdminReports } from '@/api/report'

const activeTab = ref('PENDING')
const reasonFilter = ref('')
const loading = ref(false)
const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const actingId = ref(null)

const pendingTotal = ref(0)
const acceptedTotal = ref(0)
const rejectedTotal = ref(0)

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}

function statusTagType(status) {
  if (status === 'ON_SALE') return 'success'
  if (status === 'TRADING') return 'warning'
  if (status === 'OFF_SHELF') return 'info'
  return 'info'
}

function reportStatusTagType(status) {
  if (status === 'PENDING') return 'warning'
  if (status === 'ACCEPTED') return 'danger'
  return 'info'
}

async function load() {
  loading.value = true
  try {
    const data = await listAdminReports({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      status: activeTab.value === 'ALL' ? '' : activeTab.value,
      reasonType: reasonFilter.value
    })
    records.value = data?.records || []
    total.value = data?.total || 0
  } catch (e) {
    ElMessage.error(e.message || '加载举报列表失败')
    records.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
  loadCounts()
}

/** 三个 tab 的数量各自取一次（pageSize=1 拿 total），标签数字才不会"点进去才准" */
async function loadCounts() {
  try {
    const [pending, accepted, rejected] = await Promise.all([
      listAdminReports({ pageNum: 1, pageSize: 1, status: 'PENDING', reasonType: reasonFilter.value }),
      listAdminReports({ pageNum: 1, pageSize: 1, status: 'ACCEPTED', reasonType: reasonFilter.value }),
      listAdminReports({ pageNum: 1, pageSize: 1, status: 'REJECTED', reasonType: reasonFilter.value })
    ])
    pendingTotal.value = pending?.total || 0
    acceptedTotal.value = accepted?.total || 0
    rejectedTotal.value = rejected?.total || 0
  } catch {
    // 计数失败不影响主列表
  }
}

function handleTabChange() {
  pageNum.value = 1
  load()
}

function handleFilterChange() {
  pageNum.value = 1
  load()
}

function handlePageChange(page) {
  pageNum.value = page
  load()
}

async function handle(row, action) {
  const accept = action === 'ACCEPT'
  const ok = await ElMessageBox.confirm(
    accept
      ? `确认举报成立？商品「${row.productTitle || row.targetId}」将被下架（不再对外可见）。`
      : `确认举报不成立？商品「${row.productTitle || row.targetId}」将保持原状。`,
    accept ? '举报成立' : '驳回举报',
    { type: 'warning', confirmButtonText: accept ? '成立并下架' : '驳回', cancelButtonText: '再核对一下' }
  ).then(() => true).catch(() => false)
  if (!ok) return

  actingId.value = row.id
  try {
    const result = await handleReport(row.id, action, '')
    ElMessage.success(result?.responseMessage || (accept ? '举报已受理，商品已下架' : '举报已驳回'))
    load()
  } catch (e) {
    // 409（已被其他管理员处理过）、403（非管理员）：直接展示后端文案
    ElMessage.error(e.message || '处理失败')
  } finally {
    actingId.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.filter-bar {
  margin-bottom: 8px;
}

.tab-tip {
  margin-bottom: 12px;
}

.cell-main {
  font-size: 13px;
  color: #303133;
}

.cell-sub {
  font-size: 12px;
  color: #909399;
  margin-top: 2px;
}

.desc-text {
  color: #606266;
  line-height: 1.4;
}

.pager-row {
  display: flex;
  justify-content: flex-end;
  margin-top: 14px;
}
</style>
