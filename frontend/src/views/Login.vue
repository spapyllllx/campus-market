<template>
  <div class="auth-split">
    <!-- 左：品牌面板（渐变 + 漂浮价签装饰） -->
    <aside class="auth-aside">
      <div class="aside-glow" aria-hidden="true" />
      <div class="aside-inner">
        <div class="aside-brand">
          <span class="brand-mark"><BrandLogo :size="22" variant="brand" /></span>
          <span class="brand-name">换物局</span>
        </div>

        <h1 class="aside-title">让每一件闲置<br />遇到对的人</h1>
        <p class="aside-sub">AI 智能审核 · 校园信用体系 · 平台内沟通，安心的校园二手交易从这里开始。</p>

        <div class="aside-tags" aria-hidden="true">
          <span class="float-tag t1">￥15 · 机械键盘</span>
          <span class="float-tag t2">￥30 · 公路车</span>
          <span class="float-tag t3">￥8 · 教材笔记</span>
          <span class="float-tag t4">￥50 · 显示器</span>
          <span class="float-tag t5">￥20 · 相机镜头</span>
        </div>
      </div>
    </aside>

    <!-- 右：登录表单 -->
    <main class="auth-main">
      <div class="auth-card">
        <h2 class="auth-h">欢迎回来</h2>
        <p class="auth-p">登录后继续你的校园闲置交易</p>

        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent>
          <el-form-item label="用户名" prop="username">
            <el-input
              v-model="form.username"
              size="large"
              placeholder="请输入用户名"
              autocomplete="username"
            />
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              size="large"
              type="password"
              placeholder="请输入密码"
              show-password
              autocomplete="current-password"
              @keyup.enter="handleLogin"
            />
          </el-form-item>

          <el-form-item>
            <el-button
              type="primary"
              size="large"
              class="submit-btn"
              :loading="loading"
              @click="handleLogin"
            >
              登录
            </el-button>
          </el-form-item>
        </el-form>

        <el-alert
          v-if="error"
          type="error"
          :closable="false"
          :title="error"
          class="auth-alert"
        />

        <div class="demo-box">
          <span class="demo-label">演示账号</span>
          <span class="demo-line">
            管理员：<el-tag size="small" type="warning">admin / Admin@123</el-tag>
            <span class="demo-note">（后端自动初始化）</span>
          </span>
        </div>
      </div>

      <div class="auth-foot">
        还没有账号？<router-link to="/register" class="link">立即注册</router-link>
      </div>
    </main>
  </div>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import BrandLogo from '@/components/BrandLogo.vue'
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
    // 被路由守卫拦下来时会在地址里带上 redirect，登录后回到原目标页；
    // 没有 redirect 时按角色分流：管理员进后台工作台，普通用户进落地首页
    const target = route.query.redirect || (store.isAdmin ? '/admin/stats' : '/')
    router.push(target)
  } catch (e) {
    error.value = e.message || '登录失败，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.auth-split {
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  min-height: calc(100vh - 0px);
}

/* ---------------- 左：品牌面板 ---------------- */
.auth-aside {
  position: relative;
  overflow: hidden;
  background: linear-gradient(150deg, #c0354a 0%, var(--cm-brand) 45%, #fb7185 100%);
  color: #fff;
  display: flex;
  align-items: center;
  padding: 60px;
}

.aside-glow {
  position: absolute;
  width: 480px;
  height: 480px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.22), transparent 70%);
  top: -160px;
  right: -120px;
  filter: blur(20px);
}

.aside-inner {
  position: relative;
  z-index: 2;
  max-width: 460px;
}

.aside-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 48px;
}

.brand-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.92);
  box-shadow: 0 8px 22px rgba(0, 0, 0, 0.18);
}

.brand-name {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.3px;
}

.aside-title {
  font-size: 46px;
  line-height: 1.18;
  font-weight: 800;
  letter-spacing: -0.6px;
}

.aside-sub {
  margin-top: 22px;
  font-size: var(--cm-text-md);
  line-height: 1.8;
  color: rgba(255, 255, 255, 0.9);
}

.aside-tags {
  position: relative;
  margin-top: 56px;
  height: 150px;
}

.float-tag {
  position: absolute;
  padding: 9px 16px;
  border-radius: var(--cm-radius-pill);
  background: rgba(255, 255, 255, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.28);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
  font-size: var(--cm-text-sm);
  font-weight: 600;
  white-space: nowrap;
  animation: float-y 5s ease-in-out infinite;
}

.float-tag.t1 { left: 0; top: 6px; animation-delay: 0s; }
.float-tag.t2 { left: 150px; top: 54px; animation-delay: 0.8s; }
.float-tag.t3 { left: 40px; top: 104px; animation-delay: 1.6s; }
.float-tag.t4 { left: 210px; top: 8px; animation-delay: 2.2s; }
.float-tag.t5 { left: 120px; top: 118px; animation-delay: 3s; }

@keyframes float-y {
  0%, 100% { transform: translateY(0); }
  50% { transform: translateY(-10px); }
}

/* ---------------- 右：表单 ---------------- */
.auth-main {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 48px 24px;
  background: var(--cm-bg);
}

.auth-card {
  width: 100%;
  max-width: 400px;
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-xl);
  box-shadow: var(--cm-shadow-md);
  padding: 40px 36px 32px;
}

.auth-h {
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -0.4px;
  color: var(--cm-text);
}

.auth-p {
  margin-top: 8px;
  margin-bottom: 26px;
  font-size: var(--cm-text-sm);
  color: var(--cm-text-3);
}

.submit-btn {
  width: 100%;
  height: 46px;
  font-size: var(--cm-text-md);
  font-weight: 600;
  border-radius: var(--cm-radius-pill);
}

.auth-alert {
  margin-top: 6px;
}

.demo-box {
  margin-top: 22px;
  padding: 14px 16px;
  background: var(--cm-surface-2);
  border-radius: var(--cm-radius-md);
  font-size: var(--cm-text-sm);
  color: var(--cm-text-2);
}

.demo-label {
  display: block;
  font-weight: 600;
  color: var(--cm-text);
  margin-bottom: 6px;
}

.demo-note {
  color: var(--cm-text-3);
  margin-left: 4px;
}

.auth-foot {
  margin-top: 22px;
  font-size: var(--cm-text-sm);
  color: var(--cm-text-2);
}

.link {
  color: var(--cm-brand);
  font-weight: 600;
  text-decoration: none;
}

.link:hover {
  text-decoration: underline;
}

/* ---------------- 响应式：窄屏隐藏品牌面板 ---------------- */
@media (max-width: 820px) {
  .auth-split {
    grid-template-columns: 1fr;
  }
  .auth-aside {
    display: none;
  }
}
</style>
