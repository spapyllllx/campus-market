<template>
  <div class="chat-page">
    <el-card shadow="never" class="chat-card">
      <template #header>
        <div class="chat-header">
          <el-button text @click="router.back()">返回</el-button>
          <div class="peer-info">
            <span class="peer-name">{{ meta?.peerNickname || '匿名同学' }}</span>
            <span class="peer-credit">信誉 {{ meta?.peerCreditScore ?? 100 }}</span>
          </div>
          <el-button text @click="refresh">刷新</el-button>
        </div>
        <div v-if="meta?.productTitle" class="chat-product">
          商品：{{ meta.productTitle }}
        </div>
      </template>

      <!-- P11：与本次商谈对应的那笔交易。已存在就直接展示（买家看进度、卖家在此确认/开始/完成）；
           还不存在且我是买家时，给一个「发起交易」次级入口（与商品详情页主入口同一个接口）。
           P12：卡片下方再给一条「查看该商品的交易记录」次级链接（参数 D），把链路接到交易列表页。 -->
      <div v-if="trade" class="trade-slot">
        <TradeCard :trade="trade" @changed="onTradeChanged" />
        <el-button link type="primary" size="small" @click="goTradeRecords">
          查看该商品的交易记录
        </el-button>
      </div>
      <div v-else-if="canInitiate" class="trade-slot">
        <el-button type="primary" :loading="tradeLoading" @click="handleStartTrade">
          发起交易
        </el-button>
        <span class="trade-tip">确认好价格与方式后，可以在这里直接发起交易</span>
      </div>

      <!-- 错误态 -->
      <el-empty v-if="errorMsg" :description="errorMsg" />

      <!-- 加载态 -->
      <el-skeleton v-else-if="loading" :rows="8" animated />

      <!-- 消息区（时间正序，手动刷新） -->
      <div v-else ref="scrollRef" class="chat-body">
        <div v-if="!messages.length" class="chat-empty">还没有消息，发送第一条吧</div>
        <div
          v-for="msg in messages"
          :key="msg.id"
          class="bubble-row"
          :class="msg.senderId === myId ? 'mine' : 'peer'"
        >
          <div class="bubble">{{ msg.content }}</div>
          <div class="bubble-time">{{ formatTime(msg.createTime) }}</div>
        </div>
      </div>

      <!-- 输入区 -->
      <div v-if="!errorMsg" class="chat-input">
        <el-input
          v-model="draft"
          type="textarea"
          :rows="2"
          maxlength="1000"
          show-word-limit
          placeholder="输入消息，回车发送（Shift+Enter 换行）"
          @keydown.enter.exact.prevent="handleSend"
        />
        <el-button type="primary" :loading="sending" @click="handleSend">发送</el-button>
      </div>
    </el-card>
  </div>
</template>

<script setup>
/**
 * 聊天页（P10 · 平台内沟通）
 *
 * 设计取舍（接口契约 §8.9 / 启动指令参数 D）：
 *  - 不引入 WebSocket / 轮询。进入页面时调一次 GET 消息（只读），并显式调 POST /read 标记已读；
 *  - 发消息后把后端返回的 MessageVO 直接追加到本地列表（参数 D：本地追加，不依赖服务端推送）；
 *  - 想看对方的新回复，点「刷新」手动拉取一次即可。
 *
 * 会话元信息（对端昵称 / 信誉 / 商品标题）：优先用列表页传来的 router.state.conversation，
 * 直接凭 URL 进来时回落到「拉一次我的会话列表再按 id 找」——本项目不另开单会话详情接口（保持 5 接口不变）。
 *
 * 【P11：交易入口】
 * 对话就是"商谈"，商谈的出口是"下单"。因此本页内嵌同一个交易卡片：
 *  - 已有交易 → 显示状态与可操作按钮（卖家在此确认 / 开始 / 完成）；
 *  - 还没有且我是买家 → 给一个「发起交易」次级入口，复用商品详情页的同一个接口。
 */
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listMessages, markRead, sendMessage, listConversations } from '@/api/conversation'
import { createTrade, listTrades } from '@/api/trade'
import { TRADE_STATUS } from '@/constants/enums'
import { useUserStore } from '@/stores/user'
import TradeCard from '@/components/TradeCard.vue'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const conversationId = Number(route.params.id)
const myId = ref(store.userInfo?.id)

const messages = ref([])
const meta = ref(null)
const loading = ref(false)
const sending = ref(false)
const errorMsg = ref('')
const draft = ref('')
const scrollRef = ref(null)

/* ---------------- P11：交易 ---------------- */

/** 本会话对应的那笔交易（后端按"我是买家或卖家"过滤后，再按会话双方精确匹配） */
const trade = ref(null)
const tradeLoading = ref(false)

/**
 * 是否显示「发起交易」入口：**只有买家**能发起（后端也是这个口径），
 * 且这笔交易还没有（或上一笔已取消 —— 已取消后商品回到在售，允许重新发起）。
 */
const canInitiate = computed(() => {
  if (!meta.value || !myId.value) return false
  if (Number(myId.value) !== Number(meta.value.buyerId)) return false
  return !trade.value || trade.value.status === TRADE_STATUS.CANCELLED
})

/**
 * 拉取本会话对应的交易。
 *
 * 交易表不落 conversation_id（P11-D1 零 DDL），所以要靠
 * "商品 + 会话里的买卖双方"来定位：先按 productId 拉"我的交易"，再用 buyerId/sellerId 精确匹配本会话。
 * 这不影响正确性——一个买家对一件商品只有一个会话（P10 的唯一键保证），两者一一对应。
 */
async function loadTrade() {
  trade.value = null
  if (!meta.value?.productId || !meta.value?.buyerId || !meta.value?.sellerId) return
  try {
    const page = await listTrades({ pageNum: 1, pageSize: 50, productId: meta.value.productId })
    const mine = (page.records || []).filter(
      (t) =>
        Number(t.buyerId) === Number(meta.value.buyerId) &&
        Number(t.sellerId) === Number(meta.value.sellerId)
    )
    trade.value = mine.find((t) => t.status !== TRADE_STATUS.CANCELLED) || mine[0] || null
  } catch {
    trade.value = null
  }
}

/** 在聊天页发起交易：会话 id 现成，直接带它 + 商品 id 调同一个接口 */
async function handleStartTrade() {
  if (!meta.value) return
  tradeLoading.value = true
  try {
    const created = await createTrade(conversationId, meta.value.productId)
    trade.value = created
    // 角色名用后端下发的值：出售=等待卖家确认，求购=等待需求方确认
    ElMessage.success(created?.responseMessage
      || `交易已发起，等待${created?.peerRoleLabel || '对方'}确认`)
  } catch (e) {
    ElMessage.error(e.message || '发起交易失败')
    await loadTrade()
  } finally {
    tradeLoading.value = false
  }
}

/** 交易流转后：用最新 VO 替换卡片内容，让页面立刻反映新状态（不刷新整页） */
function onTradeChanged(latest) {
  if (latest) trade.value = latest
}

/** P12：跳到「我的交易」并按本会话的商品收窄（参数 D，与商品详情页同一入口） */
function goTradeRecords() {
  if (!meta.value?.productId) return
  router.push({ path: '/trades', query: { productId: String(meta.value.productId) } })
}

function formatTime(value) {
  if (!value) return ''
  const s = String(value).replace('T', ' ')
  return s.slice(5, 16) // MM-DD HH:mm
}

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

async function resolveMeta() {
  // 优先使用列表页带入的会话对象
  const fromState = history.state?.conversation
  if (fromState && Number(fromState.id) === conversationId) {
    meta.value = fromState
    return
  }
  // 直接凭 URL 进入：拉一次我的会话列表按 id 找回元信息
  try {
    const page = await listConversations({ pageNum: 1, pageSize: 200 })
    meta.value = (page.records || []).find((c) => Number(c.id) === conversationId) || null
  } catch {
    meta.value = null
  }
}

async function loadMessages() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await listMessages(conversationId, { pageNum: 1, pageSize: 100 })
    messages.value = page.records || []
  } catch (e) {
    if (e.status === 410) errorMsg.value = '会话不存在或已被删除'
    else if (e.status === 403) errorMsg.value = '无权访问该会话'
    else errorMsg.value = e.message || '消息加载失败'
  } finally {
    loading.value = false
    scrollToBottom()
  }
}

async function markReadOnce() {
  try {
    await markRead(conversationId)
  } catch {
    // 已读标记失败不影响聊天本身
  }
}

async function handleSend() {
  const content = draft.value.trim()
  if (!content) return
  sending.value = true
  try {
    const msg = await sendMessage(conversationId, content)
    // 后端已返回完整消息，本地追加即可（参数 D：本地追加，不等待推送）
    if (!messages.value.some((m) => Number(m.id) === Number(msg.id))) {
      messages.value.push(msg)
    }
    draft.value = ''
    scrollToBottom()
  } catch (e) {
    ElMessage.error(e.message || '发送失败')
  } finally {
    sending.value = false
  }
}

async function refresh() {
  await loadMessages()
  await markReadOnce()
  await loadTrade()
}

onMounted(async () => {
  if (!store.userInfo) {
    await store.restore()
  }
  myId.value = store.userInfo?.id
  await resolveMeta()
  await loadMessages()
  await loadTrade()
  await markReadOnce()
})
</script>

<style scoped>
.chat-page {
  max-width: 820px;
  margin: 0 auto;
}

.chat-card {
  border-radius: 10px;
  display: flex;
  flex-direction: column;
}

.chat-header {
  display: flex;
  align-items: center;
  gap: 12px;
}

.peer-info {
  flex: 1;
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.peer-name {
  font-weight: 600;
  font-size: 15px;
}

.peer-credit {
  font-size: 12px;
  color: #e6a23c;
}

.chat-product {
  margin-top: 8px;
  font-size: 12px;
  color: #909399;
}

/* P11：交易卡片 / 发起交易入口 */
.trade-slot {
  margin-bottom: 12px;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.trade-slot .trade-card {
  flex: 1 1 100%;
  margin-top: 0;
}

.trade-tip {
  font-size: 12px;
  color: #909399;
}

.chat-body {
  flex: 1;
  min-height: 360px;
  max-height: 60vh;
  overflow-y: auto;
  padding: 16px 8px;
  background: #fafafa;
  border-radius: 8px;
}

.chat-empty {
  text-align: center;
  color: #c0c4cc;
  margin-top: 40px;
}

.bubble-row {
  display: flex;
  flex-direction: column;
  margin-bottom: 14px;
  align-items: flex-start;
}

.bubble-row.mine {
  align-items: flex-end;
}

.bubble {
  max-width: 70%;
  padding: 9px 12px;
  border-radius: 10px;
  font-size: 14px;
  line-height: 1.6;
  word-break: break-word;
  background: #fff;
  border: 1px solid #ebeef5;
}

.bubble-row.mine .bubble {
  background: #ecf5ff;
  border-color: #d9ecff;
}

.bubble-time {
  font-size: 11px;
  color: #c0c4cc;
  margin-top: 3px;
}

.chat-input {
  display: flex;
  gap: 10px;
  align-items: flex-end;
  margin-top: 12px;
}

.chat-input .el-button {
  flex: 0 0 auto;
}
</style>
