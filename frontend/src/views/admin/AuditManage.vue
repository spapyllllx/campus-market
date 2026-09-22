<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <span>商品审核工作台</span>
        <div>
          <el-button @click="reloadCurrent">刷新</el-button>
        </div>
      </div>
    </template>

    <el-tabs v-model="activeTab" @tab-change="handleTabChange">
      <!-- ---------------- 待复核队列 ---------------- -->
      <el-tab-pane :label="`待复核队列（${pendingTotal}）`" name="pending">
        <el-form inline class="filter-bar" @submit.prevent>
          <el-form-item label="商品名称">
            <el-input
              v-model="pendingKeyword"
              placeholder="按商品名称模糊搜索"
              clearable
              style="width: 220px"
              @keyup.enter="searchPending"
              @clear="searchPending"
            />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" @click="searchPending">查询</el-button>
          </el-form-item>
        </el-form>

        <el-table v-loading="pendingLoading" :data="pendingList" border>
          <el-table-column label="商品" min-width="220">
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
                <div v-else class="thumb thumb-empty">无图</div>
                <div class="product-meta">
                  <div class="product-title">{{ row.title }}</div>
                  <div class="product-sub">
                    {{ row.categoryName || '—' }} · ¥{{ formatPrice(row.price) }}
                  </div>
                </div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag size="small" type="warning">
                {{ row.statusLabel || row.status || '—' }}
              </el-tag>
            </template>
          </el-table-column>

          <el-table-column label="卖家" width="150">
            <template #default="{ row }">
              <div>{{ row.sellerNickname || '—' }}</div>
              <div class="product-sub">
                信誉分：{{ row.sellerCreditScore === null || row.sellerCreditScore === undefined ? '-' : row.sellerCreditScore }}
              </div>
            </template>
          </el-table-column>

          <el-table-column label="AI 审核结论" width="190">
            <template #default="{ row }">
              <div class="audit-cell">
                <el-tag size="small" type="warning">
                  {{ row.auditResultLabel || labelOf(AUDIT_RESULT_LABEL, row.auditResult) || '—' }}
                </el-tag>
                <span class="product-sub">
                  风险分 {{ row.riskScore === null || row.riskScore === undefined ? '-' : row.riskScore }}
                  <el-tag size="small" :type="riskTagType(row.riskLevel)" class="risk-tag">
                    {{ row.riskLevelLabel || labelOf(RISK_LEVEL_LABEL, row.riskLevel) || '—' }}
                  </el-tag>
                </span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="风险类型" min-width="180">
            <template #default="{ row }">
              <template v-if="row.riskTypes && row.riskTypes.length">
                <el-tag
                  v-for="type in row.riskTypes"
                  :key="type"
                  size="small"
                  type="info"
                  class="type-tag"
                >{{ type }}</el-tag>
              </template>
              <span v-else>—</span>
            </template>
          </el-table-column>

          <el-table-column label="进入复核时间" width="180">
            <template #default="{ row }">{{ formatTime(row.auditTime) }}</template>
          </el-table-column>

          <el-table-column label="操作" width="110" align="center">
            <template #default="{ row }">
              <el-button size="small" type="primary" @click="openReview(row)">复核</el-button>
            </template>
          </el-table-column>

          <template #empty>
            <el-empty description="当前没有待人工复核的商品" />
          </template>
        </el-table>

        <el-pagination
          v-if="pendingTotal > 0"
          class="pager"
          layout="total, prev, pager, next"
          :total="pendingTotal"
          :current-page="pendingPage"
          :page-size="pendingPageSize"
          @current-change="handlePendingPageChange"
        />
      </el-tab-pane>

      <!-- ---------------- 审核历史 ---------------- -->
      <el-tab-pane label="审核历史" name="history">
        <el-form inline class="filter-bar" @submit.prevent>
          <el-form-item label="审核结论">
            <el-select v-model="historyQuery.auditResult" clearable placeholder="全部" style="width: 150px">
              <el-option
                v-for="(label, value) in AUDIT_RESULT_LABEL"
                :key="value"
                :label="label"
                :value="value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="结论来源">
            <el-select v-model="historyQuery.auditSource" clearable placeholder="全部" style="width: 140px">
              <el-option
                v-for="(label, value) in AUDIT_SOURCE_LABEL"
                :key="value"
                :label="label"
                :value="value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="人工复核">
            <el-select v-model="historyQuery.manualReviewed" clearable placeholder="全部" style="width: 140px">
              <el-option label="已经人工复核" :value="1" />
              <el-option label="未经人工复核" :value="0" />
            </el-select>
          </el-form-item>
          <el-form-item label="商品名称">
            <el-input
              v-model="historyQuery.keyword"
              placeholder="按审核时的名称快照搜索"
              clearable
              style="width: 200px"
              @keyup.enter="searchHistory"
              @clear="searchHistory"
            />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" @click="searchHistory">查询</el-button>
            <el-button @click="resetHistory">重置</el-button>
          </el-form-item>
        </el-form>

        <el-table v-loading="historyLoading" :data="historyList" border>
          <el-table-column prop="productTitle" label="商品名称（审核时快照）" min-width="200" />
          <el-table-column label="审核结论" width="150">
            <template #default="{ row }">
              <el-tag size="small" :type="resultTagType(row.auditResult)">
                {{ row.auditResultLabel || '—' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="结论来源" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="row.auditSource === 'MANUAL' ? 'warning' : 'info'">
                {{ row.auditSourceLabel || '—' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="终裁结论" width="120">
            <template #default="{ row }">
              {{ row.finalResultLabel || '—' }}
            </template>
          </el-table-column>
          <el-table-column label="是否人工复核" width="120" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.manualReviewed === 1 ? 'success' : 'info'">
                {{ row.manualReviewed === 1 ? '是' : '否' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="复核人" width="130">
            <template #default="{ row }">{{ row.reviewerNickname || '—' }}</template>
          </el-table-column>
          <el-table-column prop="auditComment" label="审核意见" min-width="220" show-overflow-tooltip />
          <el-table-column label="审核时间" width="180">
            <template #default="{ row }">{{ formatTime(row.auditTime) }}</template>
          </el-table-column>

          <template #empty>
            <el-empty description="没有符合条件的审核记录" />
          </template>
        </el-table>

        <el-pagination
          v-if="historyTotal > 0"
          class="pager"
          layout="total, prev, pager, next"
          :total="historyTotal"
          :current-page="historyPage"
          :page-size="historyPageSize"
          @current-change="handleHistoryPageChange"
        />
      </el-tab-pane>
    </el-tabs>

    <!-- ---------------- 复核对话框 ---------------- -->
    <el-dialog v-model="dialogVisible" title="人工复核" width="860px" top="5vh">
      <template v-if="current">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="商品名称">{{ current.title }}</el-descriptions-item>
          <el-descriptions-item label="分类">{{ current.categoryName || '—' }}</el-descriptions-item>
          <el-descriptions-item label="售价">¥{{ formatPrice(current.price) }}</el-descriptions-item>
          <el-descriptions-item label="进入复核时间">{{ formatTime(current.auditTime) }}</el-descriptions-item>
          <el-descriptions-item label="卖家">
            {{ current.sellerNickname || '—' }}
            <span class="product-sub">
              （信誉分
              {{ current.sellerCreditScore === null || current.sellerCreditScore === undefined ? '-' : current.sellerCreditScore }}）
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="商品创建时间">{{ formatTime(current.createTime) }}</el-descriptions-item>
          <el-descriptions-item label="当前状态" :span="2">
            <el-tag size="small" type="warning">
              {{ current.statusLabel || current.status || '—' }}
            </el-tag>
          </el-descriptions-item>
        </el-descriptions>

        <el-divider content-position="left">商品内容</el-divider>
        <div v-loading="detailLoading" class="detail-block">
          <div class="detail-text">{{ detail?.description || '（无描述）' }}</div>
          <div v-if="detailImages.length" class="detail-images">
            <el-image
              v-for="(img, index) in detailImages"
              :key="index"
              :src="img"
              fit="cover"
              class="detail-image"
              :preview-src-list="detailImages"
              :initial-index="index"
              preview-teleported
            />
          </div>
          <div v-else class="product-sub">（该商品没有任何图片 —— 这也是它被转人工的原因之一）</div>
        </div>

        <el-divider content-position="left">AI 审核结论</el-divider>
        <el-alert
          v-if="current.success === 0"
          type="error"
          :closable="false"
          class="audit-alert"
          :title="`审核器调用失败，已自动转入人工复核：${current.errorMessage || '未知原因'}`"
        />
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="审核结论">
            {{ current.auditResultLabel || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="审核器版本">{{ current.agentVersion || '—' }}</el-descriptions-item>
          <el-descriptions-item label="风险分">
            {{ current.riskScore === null || current.riskScore === undefined ? '-' : current.riskScore }}
            <el-tag size="small" :type="riskTagType(current.riskLevel)" class="risk-tag">
              {{ current.riskLevelLabel || '—' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="审核耗时">
            {{ current.durationMs === null || current.durationMs === undefined ? '—' : current.durationMs + ' ms' }}
          </el-descriptions-item>
          <el-descriptions-item label="风险类型" :span="2">
            <template v-if="current.riskTypes && current.riskTypes.length">
              <el-tag
                v-for="type in current.riskTypes"
                :key="type"
                size="small"
                type="info"
                class="type-tag"
              >{{ type }}</el-tag>
            </template>
            <span v-else>—</span>
          </el-descriptions-item>
          <el-descriptions-item label="处置建议" :span="2">
            {{ current.suggestion || '—' }}
          </el-descriptions-item>
        </el-descriptions>

        <div v-if="current.reasons && current.reasons.length" class="reason-block">
          <div class="block-title">审核原因</div>
          <ul class="reason-list">
            <li v-for="(reason, index) in current.reasons" :key="index">{{ reason }}</li>
          </ul>
        </div>

        <el-divider content-position="left">Agent 调用记录（历次，含模型原始输出）</el-divider>
        <div v-loading="logsLoading">
          <el-empty v-if="!logs.length" description="没有 Agent 调用记录" :image-size="60" />
          <el-collapse v-else>
            <el-collapse-item
              v-for="(log, index) in logs"
              :key="log.id"
              :name="log.id"
              :title="logTitle(log, index)"
            >
              <el-descriptions :column="2" border size="small">
                <el-descriptions-item label="结论">{{ log.result }}</el-descriptions-item>
                <el-descriptions-item label="风险分 / 等级">
                  {{ log.riskScore }} / {{ log.riskLevelLabel || log.riskLevel }}
                </el-descriptions-item>
                <el-descriptions-item label="审核器">{{ log.agentVersion || '—' }}</el-descriptions-item>
                <el-descriptions-item label="调用结果">
                  {{ log.success === 1 ? '成功' : '失败' }}
                  <span v-if="log.durationMs !== null && log.durationMs !== undefined">（{{ log.durationMs }} ms）</span>
                </el-descriptions-item>
                <el-descriptions-item label="风险类型" :span="2">
                  {{ (log.riskTypes || []).join('、') || '—' }}
                </el-descriptions-item>
              </el-descriptions>
              <div v-if="log.errorMessage" class="log-error">错误信息：{{ log.errorMessage }}</div>
              <div class="block-title">原因</div>
              <ul class="reason-list">
                <li v-for="(reason, i) in log.reasons || []" :key="i">{{ reason }}</li>
              </ul>
              <div class="block-title">模型原始输出（raw_output）</div>
              <pre class="raw-output">{{ log.rawOutput || '（规则引擎无原始输出；AI 版才有模型返回原文）' }}</pre>
            </el-collapse-item>
          </el-collapse>
        </div>

        <el-divider content-position="left">复核意见</el-divider>
        <el-input
          v-model="comment"
          type="textarea"
          :rows="3"
          maxlength="500"
          show-word-limit
          placeholder="通过时可选（说明复核依据）；拒绝时必填 —— 该内容会作为拒绝原因展示给卖家"
        />
      </template>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="danger" :loading="submitting" @click="handleReject">人工拒绝</el-button>
        <el-button type="primary" :loading="submitting" @click="handleApprove">人工通过</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 管理员商品审核工作台 —— P9（接口契约 §8.8）。
 *
 * 两条业务主线都收口在这一个页面里：
 *  - 「待复核队列」：转人工的商品 → 打开复核对话框 → 人工通过 / 人工拒绝；
 *  - 「审核历史」：事后追溯（AI 行 + 人工行、复核人、终裁结论）。
 *
 * 三条前端纪律（沿用本项目既有惯例）：
 *  1. **提示语一律用后端 message 原文**（统一挂在 responseMessage 上），不自己拼
 *     "审核通过/拒绝"的文案 —— 状态与文案的对应关系只在后端维护；
 *  2. **不判断业务规则**：能不能通过、风险等级怎么算、失败是 403 还是 409，
 *     全部由后端决定，前端只如实展示 `e.message`；
 *  3. **风险等级只做展示**：阈值在后端（RiskLevel#fromScore），前端不得自行分级。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  approveAudit,
  listAgentLogs,
  listAuditHistory,
  listPendingAudits,
  rejectAudit
} from '@/api/adminAudit'
import { getProductDetail } from '@/api/product'
import {
  AUDIT_RESULT_LABEL,
  AUDIT_SOURCE_LABEL,
  RISK_LEVEL_LABEL,
  labelOf
} from '@/constants/enums'

const activeTab = ref('pending')

// ---------------- 待复核队列 ----------------
const pendingList = ref([])
const pendingLoading = ref(false)
const pendingTotal = ref(0)
const pendingPage = ref(1)
const pendingPageSize = ref(10)
const pendingKeyword = ref('')

// ---------------- 审核历史 ----------------
const historyList = ref([])
const historyLoading = ref(false)
const historyTotal = ref(0)
const historyPage = ref(1)
const historyPageSize = ref(10)
const historyQuery = reactive({
  auditResult: '',
  auditSource: '',
  manualReviewed: '',
  keyword: ''
})

// ---------------- 复核对话框 ----------------
const dialogVisible = ref(false)
const current = ref(null)
const detail = ref(null)
const detailLoading = ref(false)
const logs = ref([])
const logsLoading = ref(false)
const comment = ref('')
const submitting = ref(false)

const detailImages = computed(() => {
  const images = detail.value?.images || []
  const urls = images.map((img) => img.url).filter(Boolean)
  if (urls.length) return urls
  return detail.value?.coverImage ? [detail.value.coverImage] : []
})

function formatTime(value) {
  if (!value) return '—'
  return String(value).replace('T', ' ').slice(0, 19)
}

function formatPrice(value) {
  if (value === null || value === undefined || value === '') return '—'
  // 价格类断言一律做数值处理（后端 DECIMAL 往返后可能变成 45.0）
  return Number(value).toFixed(2)
}

function riskTagType(level) {
  if (level === 'HIGH') return 'danger'
  if (level === 'MEDIUM') return 'warning'
  return 'success'
}

function resultTagType(result) {
  if (result === 'PASS') return 'success'
  if (result === 'REJECT') return 'danger'
  return 'warning'
}

function logTitle(log, index) {
  const label = `第 ${index + 1} 次 · ${log.result} · 风险分 ${log.riskScore} · ${formatTime(log.auditTime)}`
  return log.success === 0 ? `${label}（调用失败）` : label
}

// ---------------- 数据加载 ----------------
async function loadPending() {
  pendingLoading.value = true
  try {
    const page = await listPendingAudits({
      pageNum: pendingPage.value,
      pageSize: pendingPageSize.value,
      keyword: pendingKeyword.value
    })
    pendingList.value = page?.records || []
    pendingTotal.value = page?.total || 0
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    pendingLoading.value = false
  }
}

async function loadHistory() {
  historyLoading.value = true
  try {
    const page = await listAuditHistory({
      pageNum: historyPage.value,
      pageSize: historyPageSize.value,
      auditResult: historyQuery.auditResult,
      auditSource: historyQuery.auditSource,
      manualReviewed: historyQuery.manualReviewed,
      keyword: historyQuery.keyword
    })
    historyList.value = page?.records || []
    historyTotal.value = page?.total || 0
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    historyLoading.value = false
  }
}

function searchPending() {
  pendingPage.value = 1
  loadPending()
}

function handlePendingPageChange(page) {
  pendingPage.value = page
  loadPending()
}

function searchHistory() {
  historyPage.value = 1
  loadHistory()
}

function resetHistory() {
  historyQuery.auditResult = ''
  historyQuery.auditSource = ''
  historyQuery.manualReviewed = ''
  historyQuery.keyword = ''
  searchHistory()
}

function handleHistoryPageChange(page) {
  historyPage.value = page
  loadHistory()
}

function handleTabChange(name) {
  if (name === 'history' && historyList.value.length === 0) {
    loadHistory()
  }
}

function reloadCurrent() {
  if (activeTab.value === 'history') {
    loadHistory()
  } else {
    loadPending()
  }
}

// ---------------- 复核 ----------------
async function openReview(row) {
  current.value = row
  comment.value = ''
  detail.value = null
  logs.value = []
  dialogVisible.value = true

  // 商品正文（描述 + 相册）：管理员判断"名称-描述-分类是否匹配"必须看到它。
  // 走的是既有详情接口 —— 非公开商品对管理员放行（ProductServiceImpl#getDetail）。
  detailLoading.value = true
  getProductDetail(row.productId)
    .then((vo) => {
      detail.value = vo
    })
    .catch((e) => {
      ElMessage.error(`商品详情加载失败：${e.message}`)
    })
    .finally(() => {
      detailLoading.value = false
    })

  // Agent 历次调用（含模型原始输出）：追溯"AI 为什么这么判"的唯一依据
  logsLoading.value = true
  listAgentLogs(row.productId)
    .then((list) => {
      logs.value = list || []
    })
    .catch((e) => {
      ElMessage.error(`Agent 审核记录加载失败：${e.message}`)
    })
    .finally(() => {
      logsLoading.value = false
    })
}

async function submitReview(approve) {
  if (!current.value) return
  if (!approve && !comment.value.trim()) {
    ElMessage.warning('请填写拒绝原因：它会展示给卖家')
    return
  }
  submitting.value = true
  try {
    const result = approve
      ? await approveAudit(current.value.productId, comment.value.trim())
      : await rejectAudit(current.value.productId, comment.value.trim())
    // 提示语用后端 message 原文（request 拦截器把 message 挂到了 data.responseMessage 上）
    ElMessage.success(result?.responseMessage || '复核已提交')
    dialogVisible.value = false
    await loadPending()
    if (historyList.value.length > 0) {
      await loadHistory()
    }
  } catch (e) {
    // 409（商品已不在复核队列）/ 403（非管理员）/ 410（商品已删除）都由后端给出原因
    ElMessage.error(e.message)
  } finally {
    submitting.value = false
  }
}

function handleApprove() {
  submitReview(true)
}

function handleReject() {
  submitReview(false)
}

onMounted(loadPending)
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

.audit-cell {
  display: flex;
  flex-direction: column;
  gap: 6px;
  align-items: flex-start;
}

.risk-tag {
  margin-left: 6px;
}

.type-tag {
  margin: 0 6px 4px 0;
}

.pager {
  margin-top: 16px;
  justify-content: flex-end;
}

.detail-block {
  min-height: 40px;
}

.detail-text {
  white-space: pre-wrap;
  color: #303133;
  line-height: 1.7;
}

.detail-images {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.detail-image {
  width: 96px;
  height: 96px;
  border-radius: 4px;
}

.audit-alert {
  margin-bottom: 12px;
}

.reason-block {
  margin-top: 12px;
}

.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #606266;
  margin: 10px 0 4px;
}

.reason-list {
  margin: 0;
  padding-left: 20px;
  color: #303133;
  line-height: 1.8;
}

.log-error {
  margin-top: 8px;
  color: #f56c6c;
  font-size: 13px;
}

.raw-output {
  margin: 0;
  padding: 10px;
  max-height: 260px;
  overflow: auto;
  background-color: #f5f7fa;
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
