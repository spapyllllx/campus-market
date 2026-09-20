<template>
  <div class="auth-page">
    <el-card class="auth-card" shadow="never">
      <template #header>
        <div class="auth-title">登录</div>
      </template>

      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px" @submit.prevent>
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="请输入用户名" autocomplete="username" />
        </el-form-item>

        <el-form-item label="密码" prop="password">
          <el-input
            v-model="form.password"
            type="password"
            placeholder="请输入密码"
            show-password
            autocomplete="current-password"
            @keyup.enter="handleLogin"
          />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :loading="loading" class="submit-btn" @click="handleLogin">
            登录
          </el-button>
          <span class="tip">
            还没有账号？<router-link to="/register">立即注册</router-link>
          </span>
        </el-form-item>
      </el-form>

      <el-alert
        v-if="error"
        type="error"
        :closable="false"
        :title="error"
        class="auth-alert"
      />

      <el-divider content-position="left">演示账号</el-divider>
      <div class="demo-account">
        管理员：<el-tag size="small" type="warning">admin / Admin@123</el-tag>
        <span class="demo-note">（由后端启动时自动初始化）</span>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const formRef = ref()
const loading = ref(false)
const error = ref('')

const form = reactive({ username: '', password: '' })

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 20, message: '密码长度为 6~20 位', trigger: 'blur' }
  ]
}

const handleLogin = async () => {
  error.value = ''
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  loading.value = true
  try {
    const user = await store.login(form)
    ElMessage.success(`欢迎回来，${user.nickname}`)
    // 被路由守卫拦下来时会在地址里带上 redirect，登录后回到原目标页
    const target = route.query.redirect || '/'
    router.push(target)
  } catch (e) {
    // 登录失败提示统一走红条，不区分"账号不存在"和"密码错误"（后端刻意不区分）
    error.value = e.message || '登录失败，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.auth-page {
  display: flex;
  justify-content: center;
  padding-top: 40px;
}

.auth-card {
  width: 460px;
}

.auth-title {
  font-size: 18px;
  font-weight: 600;
}

.submit-btn {
  width: 120px;
}

.tip {
  margin-left: 16px;
  font-size: 13px;
  color: #909399;
}

.auth-alert {
  margin-top: 8px;
}

.demo-account {
  font-size: 13px;
  color: #606266;
}

.demo-note {
  color: #909399;
}
</style>
