<template>
  <div class="reviews-page">
    <div class="head">
      <div>
        <h2 class="head-title">我的评价</h2>
        <p class="head-sub">
          当前筛选下共 {{ total }} 条；「我发表的 / 我收到的」是两个维度
        </p>
      </div>
      <el-button @click="router.push('/trades')">去我的交易</el-button>
    </div>

    <!-- 筛选：role 两个 tab（我发表的 / 我收到的） -->
    <el-tabs v-model="roleFilter" class="role-tabs">
      <el-tab-pane name="written" label="我发表的" />
      <el-tab-pane name="received" label="我收到的" />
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
      <!-- 空态 -->
      <div v-if="!loading && !errorMsg && records.length === 0" class="state-block">
        <el-empty :description="emptyText" />
      </div>

      <div v-else class="review-list">
        <el-card
          v-for="item in records"
          :key="item.id"
          shadow="never"
          class="review-card"
        >
          <div class="review-head">
            <span class="review-product">{{ item.productTitle || '商品已下架' }}</span>
            <el-rate
              :model-value="item.rating"
              disabled
              :max="5"
              show-score
              score-template="{value} 星"
            />
          </div>
          <div class="review-peer">
            {{ roleFilter === 'written' ? '评价对象' : '评价人' }}：{{ item.peerNickname || '匿名同学' }}
          </div>
          <div class="review-content">{{ item.content || '（未填写评价内容）' }}</div>
          <!-- 2026-11-18 新增：晒图展示（无图不渲染；el-image 自带点击放大） -->
          <div v-if="item.images && item.images.length" class="review-images">
            <el-image
              v-for="(url, i) in item.images"
              :key="url"
              :src="url"
              :initial-index="i"
              :preview-src-list="item.images"
              fit="cover"
              class="review-image"
              preview-teleported
            />
          </div>
          <div class="review-foot">
            <span class="review-time">{{ formatTime(item.createTime) }}</span>
            <!-- 2026-11-18 新增：修改/删除自己的评价（仅“我发表的”tab 渲染；删除后不可重评该交易） -->
            <span v-if="roleFilter === 'written'" class="review-ops">
              <el-button link type="primary" @click="openEdit(item)">编辑</el-button>
              <el-button link type="danger" @click="handleDelete(item)">删除</el-button>
            </span>
          </div>
        </el-card>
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

    <!-- 2026-11-18 新增：编辑自己的评价弹窗（评分 + 内容；晒图暂不在弹窗内重传，保持原有晒图不变） -->
    <el-dialog v-model="editVisible" title="修改评价" width="480px">
      <el-form label-width="64px">
        <el-form-item label="评分">
          <el-rate v-model="editForm.rating" :max="5" show-text :texts="['很差', '较差', '一般', '较好', '很好']" />
        </el-form-item>
        <el-form-item label="内容">
          <el-input
            v-model="editForm.content"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            placeholder="说说这次交易的实际体验（≤500 字）"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="handleEditSave">保存修改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/**
 * 我的评价 —— P13 新增（接口契约 §8.11 GET /reviews）。
 *
 * 页面骨架照 `MyTrades.vue` 的四态（加载 / 空 / 错误 / 分页），
 * 但筛选维度只有「我发表的 / 我收到的」两个 tab（总指令第二十条明确要求区分双向）。
 *
 * 评分 rating 是 1~5 数字，用 `el-rate` 的 disabled 模式渲染，**不**给它加枚举常量
 * （接口契约 §8.11.5 与 constants/enums.js 注释一致）。
 *
 * 所有数据来自后端 `ReviewVO`（含 role / peerNickname 的视角推导），
 * 前端只展示、不自行按 reviewer/reviewee 挑对端（防错位）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listReviews, updateReview, deleteReview } from '@/api/review'

const router = useRouter()

const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const loading = ref(false)
const errorMsg = ref('')

/** 当前 tab：written（我发表的）/ received（我收到的）。两个 tab 都没有"全部"，与后端 role 语义对齐。 */
const roleFilter = ref('written')

const emptyText = computed(() =>
  roleFilter.value === 'written' ? '你还没有评价过任何人，完成一笔交易后就能评价啦' : '还没有人评价你，完成交易后会收到对方的评价'
)

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await listReviews({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      role: roleFilter.value
    })
    records.value = page?.records ?? []
    total.value = Number(page?.total) || 0
  } catch (e) {
    records.value = []
    total.value = 0
    errorMsg.value = e.message || '评价列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

/** 切换 tab 必须重置页码到 1：否则从第 3 页切 tab 会拿到空列表，看起来像"筛选坏了" */
function applyFilterChange() {
  pageNum.value = 1
  load()
}

function handlePageChange(page) {
  pageNum.value = page
  load()
}

watch(roleFilter, applyFilterChange)

// ---------------- 2026-11-18 新增：修改 / 删除自己的评价 ----------------

const editVisible = ref(false)
const editSaving = ref(false)
const editForm = ref({ id: null, rating: 5, content: '' })

function openEdit(item) {
  editForm.value = {
    id: item.id,
    rating: item.rating || 5,
    content: item.content || ''
  }
  editVisible.value = true
}

async function handleEditSave() {
  if (!editForm.value.rating) {
    ElMessage.warning('请先打分')
    return
  }
  editSaving.value = true
  try {
    await updateReview(editForm.value.id, editForm.value.rating, editForm.value.content)
    ElMessage.success('评价已更新，对方信誉分已同步调整')
    editVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(e.message || '修改评价失败，请稍后重试')
  } finally {
    editSaving.value = false
  }
}

async function handleDelete(item) {
  try {
    await ElMessageBox.confirm(
      '删除后该评价对对方信誉分的贡献也会消失，且不能对这笔交易重新评价。确定删除吗？',
      '删除评价',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return // 用户取消
  }
  try {
    await deleteReview(item.id)
    ElMessage.success('评价已删除')
    // 若当前页删到只剩这一条，回退一页避免停在空页
    if (records.value.length === 1 && pageNum.value > 1) pageNum.value -= 1
    load()
  } catch (e) {
    ElMessage.error(e.message || '删除评价失败，请稍后重试')
  }
}

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}

onMounted(load)
</script>

<style scoped>
.reviews-page {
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

.role-tabs {
  margin-bottom: 8px;
}

.state-block {
  margin-bottom: 16px;
}

.list-wrap {
  min-height: 200px;
}

.review-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.review-card {
  border-radius: 10px;
}

.review-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.review-product {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.review-peer {
  margin-top: 8px;
  font-size: 13px;
  color: #606266;
}

.review-content {
  margin-top: 8px;
  font-size: 14px;
  color: #303133;
  white-space: pre-wrap;
  word-break: break-word;
}

/* 2026-11-18 新增：晒图缩略图行 */
.review-images {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.review-image {
  width: 96px;
  height: 96px;
  border-radius: 6px;
  cursor: zoom-in;
}

.review-time {
  margin-top: 8px;
  font-size: 12px;
  color: #909399;
}

/* 2026-11-18 新增：卡片底部时间 + 操作按钮（编辑/删除）横排 */
.review-foot {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.review-ops {
  display: flex;
  align-items: center;
}

/* 编辑/删除为 link 按钮，去掉默认间距让两个按钮紧凑排列 */
.review-ops .el-button + .el-button {
  margin-left: 8px;
}

.pager-row {
  margin-top: 20px;
  display: flex;
  justify-content: center;
}
</style>
