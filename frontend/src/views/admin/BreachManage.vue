<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <span>违约处理工作台</span>
        <div>
          <el-button @click="load">刷新</el-button>
        </div>
      </div>
    </template>

    <el-tabs v-model="activeTab" @tab-change="handleTabChange">
      <!-- ---------------- 待处理违约申报 ---------------- -->
      <el-tab-pane :label="`待处理（${pendingTotal}）`" name="pending">
        <el-alert
          type="info"
          :closable="false"
          show-icon
          title="这些交易已被一方申报违约（进行中取消，或完成后售后申报），但尚未扣分。确认后将对违约方扣减信誉分；误报可驳回出队。"
          class="tab-tip"
        />
        <el-table v-loading="loading" :data="records" border>
          <el-table-column label="交易单" min-width="200">
            <template #default="{ row }">
              <div class="cell-main">{{ row.tradeNo }}</div>
              <div class="cell-sub">{{ row.productTitle || '-' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="买家 → 卖家" min-width="180">
            <template #default="{ row }">
              {{ row.buyerNickname || '匿名' }} → {{ row.sellerNickname || '匿名' }}
            </template>
          </el-table-column>
          <el-table-column label="类型 / 违约方" width="130" align="center">
            <template #default="{ row }">
              <el-tag :type="row.status === 'COMPLETED' ? 'warning' : 'danger'" size="small" effect="dark">
                {{ row.status === 'COMPLETED' ? '售后申报' : '取消违约' }}
              </el-tag>
              <div class="cell-sub">{{ row.breachByLabel || '-' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="被扣分用户" width="130">
            <template #default="{ row }">{{ row.breachedNickname || '-' }}</template>
          </el-table-column>
          <el-table-column label="情况说明" min-width="220">
            <template #default="{ row }">
              <span class="breach-text">{{ row.breachReason || '（申报方未填写）' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="申报时间" width="160">
            <template #default="{ row }">{{ formatTime(row.cancelTime || row.updateTime) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="270" align="center">
            <template #default="{ row }">
              <el-button
                size="small"
                type="danger"
                :loading="actingId === row.id"
                @click="handleConfirm(row)"
              >
                确认违约
              </el-button>
              <el-button size="small" :loading="actingId === row.id" @click="handleReject(row)">驳回</el-button>
              <!-- 2026-11-20：查看双方沟通记录 + 补充证据，判定不再只靠申报时的一段文字 -->
              <el-button size="small" type="primary" link @click="openDetail(row)">查看材料</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ---------------- 已确认 ---------------- -->
      <el-tab-pane :label="`已确认（${confirmedTotal}）`" name="confirmed">
        <el-alert
          type="success"
          :closable="false"
          show-icon
          title="这些违约已判定完成并扣过分；点「信誉日志」可核对扣了多少分、记在多长时间。"
          class="tab-tip"
        />
        <el-table v-loading="loading" :data="records" border>
          <el-table-column label="交易单" min-width="200">
            <template #default="{ row }">
              <div class="cell-main">{{ row.tradeNo }}</div>
              <div class="cell-sub">{{ row.productTitle || '-' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="买家 → 卖家" min-width="180">
            <template #default="{ row }">
              {{ row.buyerNickname || '匿名' }} → {{ row.sellerNickname || '匿名' }}
            </template>
          </el-table-column>
          <el-table-column label="违约方" width="110" align="center">
            <template #default="{ row }">
              <el-tag type="danger" size="small" effect="plain">{{ row.breachByLabel || '-' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="被扣分用户" width="130">
            <template #default="{ row }">{{ row.breachedNickname || '-' }}</template>
          </el-table-column>
          <el-table-column label="情况说明" min-width="220">
            <template #default="{ row }">
              <span class="breach-text">{{ row.breachReason || '（申报方未填写）' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="210" align="center">
            <template #default="{ row }">
              <el-button size="small" @click="openLogs(row)">信誉日志</el-button>
              <el-button size="small" type="primary" link @click="openDetail(row)">查看材料</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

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

    <!-- 材料弹窗（2026-11-20）：双方沟通记录（只读） + 用户补充的证据 -->
    <el-dialog
      v-model="detailVisible"
      :title="`判定材料 · 交易 ${currentRow?.tradeNo || ''}`"
      width="720px"
      top="6vh"
    >
      <el-tabs v-model="detailTab">
        <!-- 沟通记录：交易由会话发起，这里还原"双方之前到底怎么说的"（只读，不标已读、不能插话） -->
        <el-tab-pane :label="`沟通记录（${messages.length}）`" name="messages">
          <div v-loading="detailLoading" class="msg-list">
            <el-empty
              v-if="!detailLoading && messages.length === 0"
              description="这笔交易没有会话沟通记录（可能直接发起或历史数据缺失）"
              :image-size="80"
            />
            <div
              v-for="m in messages"
              :key="m.id"
              class="msg-item"
              :class="m.senderId === currentRow?.buyerId ? 'msg-buyer' : 'msg-seller'"
            >
              <div class="msg-meta">
                <el-tag size="small" :type="m.senderId === currentRow?.buyerId ? 'primary' : 'success'" effect="plain">
                  {{ m.senderId === currentRow?.buyerId ? (currentRow?.buyerNickname || '买家') : (currentRow?.sellerNickname || '卖家') }}
                </el-tag>
                <span class="msg-time">{{ formatTime(m.createTime) }}</span>
              </div>
              <div class="msg-content">{{ m.content }}</div>
            </div>
          </div>
        </el-tab-pane>
        <!-- 补充证据：用户申报后追加的文字 + 截图（买家/卖家都可提） -->
        <el-tab-pane :label="`补充证据（${evidences.length}）`" name="evidence">
          <div v-loading="detailLoading" class="evidence-list">
            <el-empty
              v-if="!detailLoading && evidences.length === 0"
              description="双方都没有补充证据，判定以申报时的说明为准"
              :image-size="80"
            />
            <el-card v-for="ev in evidences" :key="ev.id" shadow="never" class="evidence-card">
              <div class="evidence-head">
                <el-tag size="small" :type="ev.userRole === 'BUYER' ? 'primary' : 'success'" effect="plain">
                  {{ ev.userRoleLabel }} · {{ ev.userNickname }}
                </el-tag>
                <span class="msg-time">{{ formatTime(ev.createTime) }}</span>
              </div>
              <div class="evidence-content">{{ ev.content }}</div>
              <div v-if="ev.images && ev.images.length" class="evidence-images">
                <el-image
                  v-for="(url, i) in ev.images"
                  :key="i"
                  :src="url"
                  :preview-src-list="ev.images"
                  :initial-index="i"
                  fit="cover"
                  class="evidence-thumb"
                  preview-teleported
                />
              </div>
            </el-card>
          </div>
        </el-tab-pane>
      </el-tabs>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 信誉日志弹窗：数据来自 GET /admin/credit-logs?refType=TRANSACTION&refId=交易ID -->
    <el-dialog v-model="logsVisible" :title="`信誉日志 · 交易 ${currentRow?.tradeNo || ''}`" width="680px">
      <el-table v-loading="logsLoading" :data="logs" border size="small">
        <el-table-column label="用户" width="120">
          <template #default="{ row }">{{ row.userId }}</template>
        </el-table-column>
        <el-table-column label="原因" width="170">
          <template #default="{ row }">{{ reasonLabel(row.reason) }}</template>
        </el-table-column>
        <el-table-column label="分值变化" width="100" align="center">
          <template #default="{ row }">
            <span :class="row.delta < 0 ? 'delta-down' : 'delta-up'">{{ row.delta > 0 ? '+' : '' }}{{ row.delta }}</span>
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="140" prop="remark" />
        <el-table-column label="时间" width="160">
          <template #default="{ row }">{{ formatTime(row.createTime) }}</template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="logsVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 管理员违约处理工作台（2026-11-18 违约与售后处理 L1）。
 *
 * 这里是「违约有代价」闭环的最后一环：
 *   用户在交易卡片点「举报违约」→ 交易取消并标记 cancel_type=BREACH（不扣分）
 *   → 本页「待处理」出现该笔 → 管理员确认 → 违约方信誉分 -N + credit_log 落库
 *
 * 两条数据都来自后端，前端零推导：
 *   - 列表：GET /admin/transactions?cancelType=BREACH&breachConfirmed=false|true（§8.14）
 *   - 日志：GET /admin/credit-logs?refType=TRANSACTION&refId=交易ID（§8.12.8）
 *
 * 「已确认」的判定由后端按 credit_log 是否有该交易的 TRANSACTION_BREACH 记录给出（breachConfirmed），
 * 前端不用"取消时间/违约方是否为空"之类的间接特征去猜。
 */
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { confirmBreach, listAdminTrades, listCreditLogs, listTradeEvidence, listTradeMessages, rejectBreach } from '@/api/adminTrade'

const activeTab = ref('pending')
const loading = ref(false)
const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(10)
const pendingTotal = ref(0)
const confirmedTotal = ref(0)
const actingId = ref(null)

const logsVisible = ref(false)
const logsLoading = ref(false)
const logs = ref([])
const currentRow = ref(null)

// ---- 2026-11-20 判定材料弹窗：沟通记录 + 补充证据 ----
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailTab = ref('messages')
const messages = ref([])
const evidences = ref([])

/** 打开判定材料弹窗：沟通记录与证据并行拉取（互不阻塞，一边失败另一边照常展示） */
async function openDetail(row) {
  currentRow.value = row
  detailTab.value = 'messages'
  messages.value = []
  evidences.value = []
  detailVisible.value = true
  detailLoading.value = true
  const [msgRes, evRes] = await Promise.allSettled([
    listTradeMessages(row.id),
    listTradeEvidence(row.id)
  ])
  if (msgRes.status === 'fulfilled') {
    messages.value = msgRes.value || []
  } else {
    ElMessage.error(msgRes.reason?.message || '加载沟通记录失败')
  }
  if (evRes.status === 'fulfilled') {
    evidences.value = evRes.value || []
  } else {
    ElMessage.error(evRes.reason?.message || '加载证据失败')
  }
  detailLoading.value = false
}

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}

function reasonLabel(reason) {
  if (reason === 'TRANSACTION_BREACH') return '交易违约扣分'
  if (reason === 'ADMIN_ADJUST') return '管理员人工调整'
  return reason || '-'
}

async function load() {
  loading.value = true
  try {
    const data = await listAdminTrades({
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      cancelType: 'BREACH',
      breachConfirmed: activeTab.value === 'confirmed'
    })
    records.value = data?.records || []
    total.value = data?.total || 0
  } catch (e) {
    ElMessage.error(e.message || '加载违约列表失败')
    records.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
  // 两个 tab 的数量各自取一次，保证标签上的数字不是"只有点进去才准"
  loadCounts()
}

/** 只取 total（pageSize=1），避免为了一个数字拉整页数据 */
async function loadCounts() {
  try {
    const [pending, confirmed] = await Promise.all([
      listAdminTrades({ pageNum: 1, pageSize: 1, cancelType: 'BREACH', breachConfirmed: false }),
      listAdminTrades({ pageNum: 1, pageSize: 1, cancelType: 'BREACH', breachConfirmed: true })
    ])
    pendingTotal.value = pending?.total || 0
    confirmedTotal.value = confirmed?.total || 0
  } catch {
    // 计数失败不影响主列表可用性，静默即可
  }
}

function handleTabChange() {
  pageNum.value = 1
  load()
}

function handlePageChange(page) {
  pageNum.value = page
  load()
}

async function handleConfirm(row) {
  const who = `${row.breachByLabel || ''}「${row.breachedNickname || ''}」`
  const ok = await ElMessageBox.confirm(
    `确认这笔交易构成违约？确认后将对${who}扣减 ${row.deduction ?? 5} 分信誉分，且不可撤销。`,
    '确认违约',
    { type: 'warning', confirmButtonText: '确认并扣分', cancelButtonText: '再核对一下' }
  ).then(() => true).catch(() => false)
  if (!ok) return

  actingId.value = row.id
  try {
    const result = await confirmBreach(row.id)
    ElMessage.success(
      `${result?.responseMessage || '违约已确认'}：${result?.breachedNickname || ''} -${result?.deduction ?? 5} 分，当前信誉分 ${result?.creditScoreAfter ?? '-'}`
    )
    load()
  } catch (e) {
    // 409（重复判定 / 交易未申报违约）、403（非管理员）：直接展示后端文案
    ElMessage.error(e.message || '确认违约失败')
  } finally {
    actingId.value = null
  }
}

/**
 * 驳回违约申报（2026-11-19）：判定申报不成立（误报 / 双方已和解等）。
 * 后端会清空申报记录并让该交易从待处理队列消失；驳回后当事人可重新申报。
 */
async function handleReject(row) {
  const ok = await ElMessageBox.confirm(
    `驳回这笔违约申报？申报记录将被清除（取消违约同时置回协商取消），当事人之后可重新申报。`,
    '驳回违约申报',
    { type: 'warning', confirmButtonText: '确认驳回', cancelButtonText: '再核对一下' }
  ).then(() => true).catch(() => false)
  if (!ok) return

  actingId.value = row.id
  try {
    await rejectBreach(row.id)
    ElMessage.success('已驳回该违约申报')
    load()
  } catch (e) {
    // 409（未申报 / 已确认扣分不可驳回）、403（非管理员）：直接展示后端文案
    ElMessage.error(e.message || '驳回失败')
  } finally {
    actingId.value = null
  }
}

async function openLogs(row) {
  currentRow.value = row
  logs.value = []
  logsVisible.value = true
  logsLoading.value = true
  try {
    const data = await listCreditLogs({
      pageNum: 1,
      pageSize: 20,
      refType: 'TRANSACTION',
      refId: row.id
    })
    logs.value = data?.records || []
  } catch (e) {
    ElMessage.error(e.message || '加载信誉日志失败')
  } finally {
    logsLoading.value = false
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

.breach-text {
  color: #606266;
  line-height: 1.4;
}

.pager-row {
  display: flex;
  justify-content: flex-end;
  margin-top: 14px;
}

.delta-down {
  color: #f56c6c;
  font-weight: 600;
}

.delta-up {
  color: #67c23a;
  font-weight: 600;
}

/* ---- 2026-11-20 判定材料弹窗 ---- */
.msg-list {
  max-height: 55vh;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 4px;
}

.msg-item {
  max-width: 82%;
}

/* 买家靠左、卖家靠右，与用户端聊天页的阅读习惯一致 */
.msg-item.msg-seller {
  align-self: flex-end;
  text-align: right;
}

.msg-item.msg-buyer {
  align-self: flex-start;
}

.msg-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.msg-item.msg-seller .msg-meta {
  justify-content: flex-end;
}

.msg-time {
  font-size: 12px;
  color: #909399;
}

.msg-content {
  background: #f4f4f5;
  border-radius: 8px;
  padding: 8px 12px;
  font-size: 13px;
  color: #303133;
  line-height: 1.5;
  text-align: left;
  word-break: break-word;
  white-space: pre-wrap;
}

.evidence-list {
  max-height: 55vh;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.evidence-card {
  border: 1px solid #ebeef5;
}

.evidence-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.evidence-content {
  font-size: 13px;
  color: #303133;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
}

.evidence-images {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}

.evidence-thumb {
  width: 96px;
  height: 96px;
  border-radius: 6px;
  cursor: pointer;
}
</style>
