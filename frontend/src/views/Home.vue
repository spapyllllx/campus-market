<template>
  <div>
    <el-card shadow="never">
      <template #header>
        <span>P0 阶段 - 工程骨架自检</span>
      </template>

      <el-descriptions :column="1" border>
        <el-descriptions-item label="前端工程">Vue 3 + Vite + Element Plus</el-descriptions-item>
        <el-descriptions-item label="后端工程">Spring Boot 3.5.16 + JDK 17</el-descriptions-item>
        <el-descriptions-item label="数据库">Docker MySQL 8.0 容器（宿主机 3308）</el-descriptions-item>
      </el-descriptions>

      <div class="check-row">
        <el-button type="primary" :loading="loading" @click="checkBackend">
          测试后端连通性
        </el-button>
        <el-tag v-if="result" :type="result.status === 'UP' ? 'success' : 'danger'" size="large">
          后端状态：{{ result.status }}
        </el-tag>
      </div>

      <el-alert
        v-if="error"
        class="check-row"
        type="error"
        :closable="false"
        :title="error"
      />
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import request from '@/api/request'

const loading = ref(false)
const result = ref(null)
const error = ref('')

const checkBackend = async () => {
  loading.value = true
  error.value = ''
  result.value = null
  try {
    result.value = await request.get('/health')
  } catch (e) {
    error.value = e.message || '请求失败'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.check-row {
  margin-top: 16px;
  display: flex;
  align-items: center;
  gap: 12px;
}
</style>
