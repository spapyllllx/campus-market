<template>
  <div class="conv-page">
    <el-card shadow="never" class="conv-card">
      <template #header>
        <div class="conv-header">
          <span class="title">我的消息</span>
          <el-button text @click="load">刷新</el-button>
        </div>
      </template>

      <el-skeleton v-if="loading" :rows="6" animated />

      <el-empty v-else-if="!list.length" description="还没有任何会话，去商品详情页「联系卖家」开启第一段对话吧" />

      <div v-else class="conv-list">
        <div
          v-for="item in list"
          :key="item.id"
          class="conv-item"
          @click="open(item)"
        >
          <el-badge :value="item.unreadCount" :hidden="!item.unreadCount" :max="99" class="conv-badge">
            <el-avatar :size="44" shape="square">
              {{ (item.peerNickname || '同').slice(0, 1) }}
            </el-avatar>
          </el-badge>

          <div class="conv-body">
            <div class="conv-line1">
              <span class="peer">{{ item.peerNickname || '匿名同学' }}</span>
              <span class="credit">信誉 {{ item.peerCreditScore ?? 100 }}</span>
              <span class="time">{{ formatTime(item.lastMessageTime || item.createTime) }}</span>
            </div>
            <div class="conv-line2">
              <span class="last-msg">{{ item.lastMessage || '（暂无消息）' }}</span>
            </div>
            <div class="conv-product">
              <el-tag size="small" effect="plain" type="info">{{ item.productTitle || '商品已删除' }}</el-tag>
            </div>
          </div>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
/**
 * 我的会话列表（P10 · 平台内沟通）
 *
 * 进入前提：登录（路由 requiresAuth）。买家与卖家都能在这里看到自己参与的会话，
 * 列表由后端按「最后消息时间倒序」返回，对端信息（昵称 / 信誉）与未读数一并带出。
 * 点击任一会话进入聊天页。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listConversations } from '@/api/conversation'

const router = useRouter()
const list = ref([])
const loading = ref(false)

function formatTime(value) {
  if (!value) return ''
  // 后端 LocalDateTime 序列化为 ISO 字符串，如 2026-09-22T20:49:59
  const s = String(value).replace('T', ' ')
  return s.slice(0, 16)
}

async function load() {
  loading.value = true
  try {
    const page = await listConversations({ pageNum: 1, pageSize: 50 })
    list.value = page.records || []
  } finally {
    loading.value = false
  }
}

function open(item) {
  router.push({ path: `/conversations/${item.id}`, state: { conversation: item } })
}

onMounted(load)
</script>

<style scoped>
.conv-page {
  max-width: 820px;
  margin: 0 auto;
}

.conv-card {
  border-radius: 10px;
}

.conv-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.title {
  font-size: 16px;
  font-weight: 600;
}

.conv-list {
  display: flex;
  flex-direction: column;
}

.conv-item {
  display: flex;
  gap: 14px;
  padding: 14px 8px;
  border-bottom: 1px solid #f0f0f0;
  cursor: pointer;
  transition: background 0.15s;
}

.conv-item:last-child {
  border-bottom: none;
}

.conv-item:hover {
  background: #f7f9fc;
}

.conv-badge {
  flex: 0 0 auto;
}

.conv-body {
  flex: 1;
  min-width: 0;
}

.conv-line1 {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.peer {
  font-weight: 600;
  color: #303133;
}

.credit {
  font-size: 12px;
  color: #e6a23c;
}

.time {
  margin-left: auto;
  font-size: 12px;
  color: #c0c4cc;
}

.conv-line2 {
  margin-top: 4px;
}

.last-msg {
  font-size: 13px;
  color: #909399;
  display: block;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.conv-product {
  margin-top: 6px;
}
</style>
