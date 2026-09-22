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
 */
import { nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listMessages, markRead, sendMessage, listConversations } from '@/api/conversation'
import { useUserStore } from '@/stores/user'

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
}

onMounted(async () => {
  if (!store.userInfo) {
    await store.restore()
  }
  myId.value = store.userInfo?.id
  await resolveMeta()
  await loadMessages()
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
