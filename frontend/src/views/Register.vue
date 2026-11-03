<template>
  <div class="auth-split">
    <!-- 左：品牌面板（注册专属主题） -->
    <aside class="auth-aside">
      <div class="aside-glow" aria-hidden="true" />
      <div class="aside-inner">
        <div class="aside-brand">
          <span class="brand-mark"><BrandLogo :size="22" variant="brand" /></span>
          <span class="brand-name">换物局</span>
        </div>

        <h1 class="aside-title">加入我们<br />让闲置流动起来</h1>
        <p class="aside-sub">创建账号，即可发布闲置、安全沟通、交易互评，逐步积累你的校园信用。</p>

        <ul class="aside-points" aria-hidden="true">
          <li>
            <span class="pt-ico">🛡️</span>
            <span class="pt-txt"><b>AI 智能审核</b>自动识别违规，交易更安心</span>
          </li>
          <li>
            <span class="pt-ico">⭐</span>
            <span class="pt-txt"><b>校园信用体系</b>好信誉来自每一次履约</span>
          </li>
          <li>
            <span class="pt-ico">💬</span>
            <span class="pt-txt"><b>平台内沟通</b>不泄露隐私，聊天即留痕</span>
          </li>
        </ul>

        <div class="aside-tags" aria-hidden="true">
          <span class="float-tag t1">￥15 · 机械键盘</span>
          <span class="float-tag t2">￥30 · 公路车</span>
          <span class="float-tag t3">￥8 · 教材笔记</span>
          <span class="float-tag t4">￥50 · 显示器</span>
        </div>
      </div>
    </aside>

    <!-- 右：注册表单 -->
    <main class="auth-main">
      <div class="auth-card">
        <h2 class="auth-h">创建账号</h2>
        <p class="auth-p">只需 30 秒，开启你的校园闲置交易</p>

        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent>
          <el-form-item label="用户名" prop="username">
            <el-input
              v-model="form.username"
              size="large"
              placeholder="字母开头，3~20 位字母/数字/下划线"
              autocomplete="username"
            />
          </el-form-item>

          <div class="row-2">
            <el-form-item label="密码" prop="password">
              <el-input
                v-model="form.password"
                size="large"
                type="password"
                placeholder="6~20 位"
                show-password
                autocomplete="new-password"
              />
            </el-form-item>

            <el-form-item label="确认密码" prop="confirmPassword">
              <el-input
                v-model="form.confirmPassword"
                size="large"
                type="password"
                placeholder="再次输入"
                show-password
                autocomplete="new-password"
              />
            </el-form-item>
          </div>

          <el-form-item label="昵称" prop="nickname">
            <el-input
              v-model="form.nickname"
              size="large"
              placeholder="其他用户看到的名字"
              autocomplete="nickname"
            />
          </el-form-item>

          <el-form-item label="学院（选填）" prop="college">
            <el-input v-model="form.college" size="large" placeholder="如：计算机学院" />
          </el-form-item>

          <div class="row-2">
            <el-form-item label="学号（选填）" prop="studentNo">
              <el-input v-model="form.studentNo" size="large" placeholder="平台内唯一" />
            </el-form-item>

            <el-form-item label="手机号（选填）" prop="phone">
              <el-input v-model="form.phone" size="large" placeholder="不会公开展示" />
            </el-form-item>
          </div>

          <el-form-item label="邮箱（选填）" prop="email">
            <el-input v-model="form.email" size="large" placeholder="用于接收通知" />
          </el-form-item>

          <el-form-item>
            <el-button
              type="primary"
              size="large"
              class="submit-btn"
              :loading="loading"
              @click="handleRegister"
            >
              创建账号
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
      </div>

      <div class="auth-foot">
        已经有账号了？<router-link to="/login" class="link">直接登录</router-link>
      </div>
    </main>
  </div>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import BrandLogo from '@/components/BrandLogo.vue'

const router = useRouter()
const store = useUserStore()

const formRef = ref()
const loading = ref(false)
const error = ref('')

const form = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  nickname: '',
  college: '',
  studentNo: '',
  phone: '',
  email: ''
})

// 两次密码一致性纯前端校验：这条规则没有业务含义，没必要占用后端接口
const validateConfirm = (rule, value, callback) => {
  if (value !== form.password) {
    callback(new Error('两次输入的密码不一致'))
  } else {
    callback()
  }
}

const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[a-zA-Z][a-zA-Z0-9_]{2,19}$/, message: '字母开头，3~20 位，仅含字母、数字、下划线', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 20, message: '密码长度为 6~20 位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    { validator: validateConfirm, trigger: 'blur' }
  ],
  nickname: [
    { required: true, message: '请输入昵称', trigger: 'blur' },
    { max: 50, message: '昵称不能超过 50 个字符', trigger: 'blur' }
  ],
  phone: [{ pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }],
  email: [{ type: 'email', message: '邮箱格式不正确', trigger: 'blur' }]
}

const handleRegister = async () => {
  error.value = ''
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  loading.value = true
  try {
    const { confirmPassword, ...payload } = form
    await store.register(payload)
    ElMessage.success('注册成功，请登录')
    router.push('/login')
  } catch (e) {
    // 常见失败：用户名已被注册（409）、参数不合法（400）
    error.value = e.message || '注册失败，请稍后重试'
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
  bottom: -180px;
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

.aside-points {
  list-style: none;
  margin: 36px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.aside-points li {
  display: flex;
  align-items: center;
  gap: 14px;
  font-size: var(--cm-text-md);
  color: rgba(255, 255, 255, 0.95);
}

.pt-ico {
  flex: 0 0 auto;
  width: 40px;
  height: 40px;
  display: grid;
  place-items: center;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.28);
  font-size: 20px;
}

.pt-txt b {
  font-weight: 700;
}

.aside-tags {
  position: relative;
  margin-top: 44px;
  height: 120px;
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
.float-tag.t2 { left: 170px; top: 52px; animation-delay: 0.8s; }
.float-tag.t3 { left: 30px; top: 92px; animation-delay: 1.6s; }
.float-tag.t4 { left: 210px; top: 10px; animation-delay: 2.4s; }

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
  max-width: 440px;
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

.row-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 16px;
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
  .row-2 {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
