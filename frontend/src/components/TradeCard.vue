<template>
  <el-card shadow="never" class="trade-card">
    <template #header>
      <div class="trade-head">
        <span class="trade-title">交易单 {{ trade.tradeNo }}</span>
        <el-tag :type="statusTagType" size="small" effect="dark">{{ trade.statusLabel }}</el-tag>
      </div>
    </template>

    <el-descriptions class="trade-desc" :column="1" border size="small">
      <el-descriptions-item label="商品">{{ trade.productTitle || '-' }}</el-descriptions-item>
      <el-descriptions-item label="成交价">￥{{ formatAmount(trade.price) }}</el-descriptions-item>
      <el-descriptions-item :label="isInitiator ? '卖家' : '买家'">
        {{ trade.peerNickname || '匿名同学' }}
      </el-descriptions-item>
      <el-descriptions-item v-if="trade.remark" label="买家留言">{{ trade.remark }}</el-descriptions-item>
      <el-descriptions-item v-if="trade.cancelReason" label="取消原因">{{ trade.cancelReason }}</el-descriptions-item>
      <el-descriptions-item label="最近更新">{{ lastTime }}</el-descriptions-item>
    </el-descriptions>

    <!-- 操作区：按钮只按后端给的 can* 显示，前端不自行判断状态机（接口契约 §8.10.4） -->
    <div class="trade-actions">
      <el-button
        v-if="trade.canAccept"
        type="primary"
        :loading="acting"
        @click="act('accept')"
      >
        确认交易
      </el-button>
      <el-button
        v-if="trade.canStart"
        type="primary"
        :loading="acting"
        @click="act('start')"
      >
        开始交易
      </el-button>
      <el-button
        v-if="trade.canComplete"
        type="success"
        :loading="acting"
        @click="act('complete')"
      >
        确认完成
      </el-button>
      <el-button
        v-if="trade.canCancel"
        :loading="acting"
        @click="act('cancel')"
      >
        取消交易
      </el-button>
      <!-- P13：去评价按钮只按后端 canReview 显示（交易 COMPLETED 且我尚未评过），前端不自行判断状态机 -->
      <el-button
        v-if="trade.canReview"
        type="warning"
        :loading="reviewing"
        @click="openReview"
      >
        去评价
      </el-button>
      <span v-if="!hasAction" class="trade-hint">{{ hint }}</span>
    </div>

    <!-- P13：评价弹窗（前端只传 tradeId + rating + content，reviewee 由后端从交易推导） -->
    <el-dialog v-model="reviewVisible" title="评价这次交易" width="480px" :close-on-click-modal="false">
      <div class="review-dialog">
        <div class="review-rate-label">这次交易体验如何？</div>
        <el-rate v-model="reviewRating" :max="5" show-score score-template="{value} 星" />
        <el-input
          v-model="reviewContent"
          type="textarea"
          :rows="4"
          maxlength="500"
          show-word-limit
          placeholder="说说这次交易的体验（选填，最多 500 字）"
        />
      </div>
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button type="primary" :disabled="reviewRating < 1" :loading="reviewing" @click="submitReview">
          提交评价
        </el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 交易卡片（P11 · 接口契约 §8.10）
 *
 * 商品详情页与聊天页共用它，避免两处各写一份状态展示与按钮逻辑
 * （P6 的教训：同一段判断写在两个页面，改一处忘一处）。
 *
 * 设计要点：
 *  - **只展示、只透传**：状态中文用后端给 statusLabel，可操作态用后端给 canAccept/canStart/canComplete/canCancel。
 *    前端**不自行翻译枚举、不自行判断"我现在能不能点"**（总指令第二十七条、第二十八条）。
 *  - 动作完成后把后端返回的最新 TradeVO 通过 `changed` 抛给父组件，由父组件决定刷新方式。
 *  - 失败时直接展示后端文案（403 / 409 / 410 的说明后端已经写好了）。
 *  - P13：另增「去评价」按钮（按后端 TradeVO.canReview）+ 评价弹窗，提交后同样 emit('changed')。
 */
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { acceptTrade, cancelTrade, completeTrade, startTrade } from '@/api/trade'
import { createReview } from '@/api/review'
import { TRADE_STATUS, TRADE_STATUS_LABEL, labelOf } from '@/constants/enums'

const props = defineProps({
  /** 后端返回的 TradeVO */
  trade: { type: Object, required: true }
})

const emit = defineEmits(['changed'])

const acting = ref(false)

// P13：评价弹窗状态
const reviewVisible = ref(false)
const reviewRating = ref(0)
const reviewContent = ref('')
const reviewing = ref(false)

const isInitiator = computed(() => props.trade.role === 'initiated')

const hasAction = computed(
  () => props.trade.canAccept || props.trade.canStart || props.trade.canComplete || props.trade.canCancel
    || props.trade.canReview
)

/** 无按钮时的说明文案：终态说清楚"结束了 / 评没评"，非终态说清楚"等谁" */
const hint = computed(() => {
  const status = props.trade.status
  if (status === TRADE_STATUS.COMPLETED) {
    const me = props.trade.reviewedByMe
    const peer = props.trade.reviewedByPeer
    if (me && peer) return '双方已评价'
    if (me) return '我已评价，等待对方评价'
    if (peer) return '对方已评价'
    return '交易已完成，去评价一下吧'
  }
  if (status === TRADE_STATUS.CANCELLED) return '交易已取消'
  if (status === TRADE_STATUS.PENDING) return '等待卖家确认'
  if (status === TRADE_STATUS.ACCEPTED) return '等待卖家开始交易'
  if (status === TRADE_STATUS.TRADING) return '交易进行中'
  return labelOf(TRADE_STATUS_LABEL, status)
})

const statusTagType = computed(() => {
  switch (props.trade.status) {
    case TRADE_STATUS.PENDING:
      return 'info'
    case TRADE_STATUS.ACCEPTED:
      return 'primary'
    case TRADE_STATUS.TRADING:
      return 'warning'
    case TRADE_STATUS.COMPLETED:
      return 'success'
    default:
      return 'info'
  }
})

const lastTime = computed(() => {
  const t = props.trade.completeTime || props.trade.cancelTime || props.trade.acceptTime || props.trade.createTime
  return formatTime(t)
})

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}

function formatAmount(value) {
  const n = Number(value)
  if (!Number.isFinite(n)) return '-'
  return Number.isInteger(n) ? String(n) : n.toFixed(2)
}

async function act(kind) {
  if (kind === 'cancel') {
    const ok = await ElMessageBox.confirm('取消后这笔交易将结束，确定取消吗？', '取消交易', {
      type: 'warning',
      confirmButtonText: '确定取消',
      cancelButtonText: '再想想'
    }).then(() => true).catch(() => false)
    if (!ok) return
  }
  acting.value = true
  try {
    let latest
    if (kind === 'accept') latest = await acceptTrade(props.trade.id)
    else if (kind === 'start') latest = await startTrade(props.trade.id)
    else if (kind === 'complete') latest = await completeTrade(props.trade.id)
    else latest = await cancelTrade(props.trade.id)
    ElMessage.success(latest?.responseMessage || '操作成功')
    emit('changed', latest)
  } catch (e) {
    // 403（不是你的交易 / 不是卖家）、409（状态已变、商品不可交易）等：直接展示后端文案
    ElMessage.error(e.message || '操作失败')
  } finally {
    acting.value = false
  }
}

// ---- P13 评价 ----
function openReview() {
  reviewRating.value = 0
  reviewContent.value = ''
  reviewVisible.value = true
}

async function submitReview() {
  if (reviewRating.value < 1) {
    ElMessage.warning('请先选择星级')
    return
  }
  reviewing.value = true
  try {
    const latest = await createReview(props.trade.id, reviewRating.value, reviewContent.value)
    ElMessage.success(latest?.responseMessage || '评价已提交')
    reviewVisible.value = false
    // 沿用既有事件名，让父页面（我的交易）刷新卡片上的 canReview / reviewedByMe 标记
    emit('changed', latest)
  } catch (e) {
    // 403（非参与方）/ 409（未完成或已评过）/ 410（交易不存在）等：直接展示后端文案
    ElMessage.error(e.message || '评价失败')
  } finally {
    reviewing.value = false
  }
}
</script>

<style scoped>
.trade-card {
  border-radius: 10px;
  margin-top: 16px;
}

.trade-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.trade-title {
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.trade-desc {
  margin-bottom: 12px;
}

.trade-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.trade-hint {
  font-size: 13px;
  color: #909399;
}

.review-dialog {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.review-rate-label {
  font-size: 14px;
  color: #606266;
}
</style>
