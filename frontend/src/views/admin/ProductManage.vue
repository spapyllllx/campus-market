<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <span>商品管理（全量商品浏览 + 违规下架）</span>
        <el-button @click="reload">刷新</el-button>
      </div>
    </template>

    <el-form inline class="filter-bar" @submit.prevent>
      <el-form-item label="关键词">
        <el-input
          v-model="query.keyword"
          placeholder="按商品标题模糊搜索"
          clearable
          style="width: 200px"
          @keyup.enter="search"
          @clear="search"
        />
      </el-form-item>
      <el-form-item label="类型">
        <el-select v-model="query.type" clearable placeholder="全部" style="width: 120px" @change="search">
          <el-option label="出售" value="SALE" />
          <el-option label="求购" value="WANT" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="query.status" clearable placeholder="全部" style="width: 150px" @change="search">
          <el-option
            v-for="(label, value) in PRODUCT_STATUS_LABEL"
            :key="value"
            :label="label"
            :value="value"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </el-form-item>
    </el-form>

    <el-table v-loading="loading" :data="records" border>
      <el-table-column label="商品" min-width="230">
        <template #default="{ row }">
          <div class="product-cell">
            <el-image
              v-if="row.coverImage"
              :src="row.coverImage"
              fit="cover"
              class="thumb"
              :preview-src-list="[row.coverImage]"
              preview-teleported
            />
            <div v-else class="thumb thumb-empty">{{ row.productType === 'WANT' ? '求购' : '无图' }}</div>
            <div class="product-meta">
              <div class="product-title">{{ row.title }}</div>
              <div class="product-sub">{{ row.categoryName || '—' }}</div>
            </div>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="类型" width="90" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.productType === 'WANT' ? 'success' : 'primary'">
            {{ row.productTypeLabel || '—' }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column label="价格" width="120" align="right">
        <template #default="{ row }">
          <span class="price-label">{{ row.priceLabel }}</span> ¥{{ formatPrice(row.price) }}
        </template>
      </el-table-column>

      <el-table-column label="状态" width="120">
        <template #default="{ row }">
          <el-tag size="small" :type="statusTagType(row.status)">
            {{ row.statusLabel || '—' }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column label="不可见原因" min-width="170" show-overflow-tooltip>
        <template #default="{ row }">{{ row.rejectReason || '—' }}</template>
      </el-table-column>

      <el-table-column label="卖家" width="160">
        <template #default="{ row }">
          <div>{{ row.sellerNickname || '—' }}</div>
          <div class="product-sub">信誉分 {{ row.sellerCreditScore ?? '-' }}</div>
        </template>
      </el-table-column>

      <el-table-column label="发布时间" width="180">
        <template #default="{ row }">{{ formatTime(row.createTime) }}</template>
      </el-table-column>

      <el-table-column label="操作" width="150" align="center">
        <template #default="{ row }">
          <el-button
            v-if="row.status === 'ON_SALE'"
            size="small"
            type="danger"
            plain
            @click="openOffShelf(row)"
          >违规下架</el-button>
          <router-link
            v-if="row.status === 'MANUAL_REVIEW'"
            :to="`/admin/audits`"
            class="audit-link"
          >去复核</router-link>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="没有符合条件的商品" />
      </template>
    </el-table>

    <el-pagination
      v-if="total > 0"
      class="pager"
      layout="total, prev, pager, next"
      :total="total"
      :current-page="pageNum"
      :page-size="pageSize"
      @current-change="handlePageChange"
    />

    <!-- 下架对话框：理由必填（后端 400 兜底），展示给发布者 -->
    <el-dialog v-model="offShelfVisible" title="违规下架" width="520px" :close-on-click-modal="false">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="下架后商品立即退出公开市场。下架理由会以「管理员下架：<理由>」展示给发布者，请填写清楚。"
      />
      <div class="off-shelf-target">目标商品：{{ current?.title }}</div>
      <el-input
        v-model="offShelfReason"
        type="textarea"
        :rows="3"
        maxlength="255"
        show-word-limit
        placeholder="例如：商品内容命中平台违禁规则，禁止在平台交易"
      />
      <template #footer>
        <el-button @click="offShelfVisible = false">取消</el-button>
        <el-button type="danger" :loading="submitting" @click="submitOffShelf">确认下架</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 管理员商品管理页（2026-11-19 新增板块，spapy 截图反馈）。
 *
 * 解决的问题：商品审核工作台只收 MANUAL_REVIEW 商品；一个已上架的问题商品
 * （如实测混进平台的违禁求购帖）此前在后台没有任何入口能看到、能下架。
 *
 * 边界与纪律：
 *  - 人工通过/拒绝归「商品审核」页，本页只做浏览 + 违规下架（理由必填）；
 *  - 状态文案用后端 statusLabel（求购帖显示「正在求购」），前端不自行翻译枚举；
 *  - 交易中的商品后端会 409 拒绝下架（涉及进行中的交易），提示语用后端原文。
 */
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listAdminProducts, offShelfAdminProduct } from '@/api/adminProduct'
import { PRODUCT_STATUS_LABEL } from '@/constants/enums'

const loading = ref(false)
const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const query = reactive({ keyword: '', status: '', type: '' })

const offShelfVisible = ref(false)
const current = ref(null)
const offShelfReason = ref('')
const submitting = ref(false)

function formatTime(value) {
  if (!value) return '—'
  return String(value).replace('T', ' ').slice(0, 19)
}

function formatPrice(value) {
  if (value === null || value === undefined || value === '') return '—'
  return Number(value).toFixed(2)
}

function statusTagType(status) {
  if (status === 'ON_SALE') return 'success'
  if (status === 'REJECTED' || status === 'OFF_SHELF') return 'danger'
  if (status === 'TRADING' || status === 'MANUAL_REVIEW') return 'warning'
  return 'info'
}

async function load() {
  loading.value = true
  try {
    const page = await listAdminProducts({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      keyword: query.keyword,
      status: query.status,
      type: query.type
    })
    records.value = page?.records || []
    total.value = page?.total || 0
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function search() {
  pageNum.value = 1
  load()
}

function reset() {
  query.keyword = ''
  query.status = ''
  query.type = ''
  search()
}

function handlePageChange(page) {
  pageNum.value = page
  load()
}

function reload() {
  load()
}

function openOffShelf(row) {
  current.value = row
  offShelfReason.value = ''
  offShelfVisible.value = true
}

async function submitOffShelf() {
  const reason = offShelfReason.value.trim()
  if (!reason) {
    ElMessage.warning('请填写下架理由：它会展示给发布者')
    return
  }
  submitting.value = true
  try {
    const ok = await ElMessageBox.confirm(
      `确认下架「${current.value?.title}」？商品将立即退出公开市场。`,
      '确认违规下架',
      { type: 'warning', confirmButtonText: '确认下架', cancelButtonText: '取消' }
    ).then(() => true).catch(() => false)
    if (!ok) return
    const result = await offShelfAdminProduct(current.value.id, reason)
    ElMessage.success(result?.responseMessage || '商品已下架')
    offShelfVisible.value = false
    await load()
  } catch (e) {
    // 409（交易中/非在售状态）、400（理由为空）都由后端给出原因
    ElMessage.error(e.message)
  } finally {
    submitting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.filter-bar {
  margin-bottom: 4px;
}

.product-cell {
  display: flex;
  gap: 10px;
  align-items: center;
}

.thumb {
  width: 56px;
  height: 56px;
  border-radius: 4px;
  flex-shrink: 0;
}

.thumb-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  background-color: #f5f7fa;
  color: #909399;
  font-size: 12px;
  border: 1px dashed #dcdfe6;
}

.product-meta {
  min-width: 0;
}

.product-title {
  font-weight: 500;
  word-break: break-all;
}

.product-sub {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
}

.price-label {
  color: #909399;
  font-size: 12px;
  margin-right: 2px;
}

.pager {
  margin-top: 16px;
  justify-content: flex-end;
}

.off-shelf-target {
  margin: 12px 0 8px;
  font-weight: 500;
  color: #303133;
  word-break: break-all;
}

.audit-link {
  color: #409eff;
  font-size: 12px;
}
</style>
