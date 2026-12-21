<template>
  <div class="profile-page">
    <!-- 加载中 -->
    <el-card v-if="loading" shadow="never">
      <el-skeleton :rows="5" animated />
    </el-card>

    <!-- 出错 -->
    <el-card v-else-if="error" shadow="never">
      <el-empty :description="error">
        <el-button type="primary" @click="loadProfile">重试</el-button>
      </el-empty>
    </el-card>

    <template v-else-if="user">
      <!-- P6：个人中心快捷入口。P12 补「我的交易」、P13 补「我的评价」；信誉明细见下方「我的信誉」卡片（P14）。 -->
      <el-card shadow="never" class="quick-card">
        <template #header><span>我的闲置</span></template>
        <div class="quick-row">
          <el-button @click="router.push('/products/my')">我的商品</el-button>
          <el-button @click="router.push('/favorites')">我的收藏</el-button>
          <el-button type="primary" @click="router.push('/publish')">发布新商品</el-button>
        </div>
        <div class="quick-row quick-row-2nd">
          <el-button @click="router.push('/trades')">我的交易</el-button>
          <el-button @click="router.push('/reviews')">我的评价</el-button>
        </div>
      </el-card>

      <!-- P14：我的信誉。只读明细 —— 信誉分由后端按收到的评价全量重算，前端没有任何写入入口 -->
      <el-card shadow="never" class="mt-16">
        <template #header><span>我的信誉</span></template>
        <div v-if="creditLoading" class="credit-loading">信誉明细加载中…</div>
        <div v-else-if="credit" class="credit-detail">
          <div class="credit-score-big" :class="scoreClass">{{ credit.creditScore }}</div>
          <div class="credit-meta">
            <span>收到评价 {{ credit.receivedReviews }}</span>
            <span>平均分 {{ avgText }}</span>
            <span class="meta-good">好评 {{ credit.goodReviews }}</span>
            <span class="meta-bad">差评 {{ credit.badReviews }}</span>
          </div>
          <div class="credit-meta">
            <span>完成交易 {{ credit.completedTrades }}</span>
            <span>取消交易 {{ credit.cancelledTrades }}</span>
          </div>
        </div>
        <div v-else class="credit-loading">—</div>
        <div class="credit-tip">
          信誉分由后端统一计算：5星 +2 / 4星 +1 / 3星 0 / 2星 -1 / 1星 -2，基准 100、上限 100，
          只能随收到的评价变化，不可自行修改。
        </div>

        <!-- 2026-11-19（spapy 要求）：加分 / 扣分明细 —— 交易评价加减分 + 违约扣分，仅本人可查 -->
        <el-divider content-position="left">
          <span class="log-divider">加分 / 扣分明细</span>
        </el-divider>
        <div v-if="creditLogsLoading" class="credit-loading">明细加载中…</div>
        <el-table v-else-if="creditLogs.length" :data="creditLogs" size="small" max-height="320">
          <el-table-column label="时间" width="170">
            <template #default="{ row }">{{ formatLogTime(row.createTime) }}</template>
          </el-table-column>
          <el-table-column label="来源" width="120">
            <template #default="{ row }">{{ row.sourceLabel || '—' }}</template>
          </el-table-column>
          <el-table-column label="变动" width="80" align="center">
            <template #default="{ row }">
              <span :class="row.delta > 0 ? 'delta-plus' : (row.delta < 0 ? 'delta-minus' : 'delta-zero')">
                {{ row.delta > 0 ? `+${row.delta}` : row.delta }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="说明" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">{{ row.description || '—' }}</template>
          </el-table-column>
          <template #empty>
            <el-empty description="还没有信誉变动记录" :image-size="60" />
          </template>
        </el-table>
        <el-empty v-else description="还没有信誉变动记录：收到交易评价或触发违约扣分后会出现在这里" :image-size="60" />
      </el-card>

      <!-- 基本资料 -->
      <el-card shadow="never" class="mt-16">
        <template #header>
          <div class="card-header">
            <span>个人资料</span>
            <el-button type="primary" text @click="openEdit">编辑资料</el-button>
          </div>
        </template>

        <el-descriptions :column="2" border>
          <el-descriptions-item label="头像">
            <el-avatar :size="56" :src="user.avatar || undefined">{{ (user.nickname || '我').slice(0, 1) }}</el-avatar>
          </el-descriptions-item>
          <el-descriptions-item label="昵称">{{ user.nickname }}</el-descriptions-item>
          <el-descriptions-item label="登录账号">{{ user.username }}</el-descriptions-item>
          <el-descriptions-item label="角色">
            <el-tag :type="user.role === 'ADMIN' ? 'warning' : 'info'" size="small">
              {{ user.roleLabel }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="账号状态">
            <el-tag :type="user.status === 'ACTIVE' ? 'success' : 'danger'" size="small">
              {{ user.statusLabel }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="信誉分">
            <span class="credit-score">{{ user.creditScore ?? '-' }}</span>
            <span class="credit-hint">（满分 100，随交易评价变化）</span>
          </el-descriptions-item>
          <el-descriptions-item label="注册时间">{{ user.createTime || '-' }}</el-descriptions-item>
          <el-descriptions-item label="学院">{{ user.college || '未填写' }}</el-descriptions-item>
          <el-descriptions-item label="学号">{{ user.studentNo || '未填写' }}</el-descriptions-item>
          <el-descriptions-item label="手机号">{{ user.phone || '未填写' }}</el-descriptions-item>
          <el-descriptions-item label="邮箱">{{ user.email || '未填写' }}</el-descriptions-item>
          <el-descriptions-item label="个人简介" :span="2">{{ user.bio || '未填写' }}</el-descriptions-item>
        </el-descriptions>

        <el-alert
          class="privacy-alert"
          type="info"
          :closable="false"
          show-icon
          title="手机号与学号仅本人可见，公开商品页不会展示；与卖家沟通请使用站内消息。"
        />
      </el-card>

      <!-- 修改密码 -->
      <el-card shadow="never" class="mt-16">
        <template #header><span>修改密码</span></template>

        <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" label-width="90px" class="pwd-form">
          <el-form-item label="原密码" prop="oldPassword">
            <el-input v-model="pwdForm.oldPassword" type="password" show-password autocomplete="current-password" />
          </el-form-item>
          <el-form-item label="新密码" prop="newPassword">
            <el-input v-model="pwdForm.newPassword" type="password" show-password autocomplete="new-password" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="pwdLoading" @click="handleChangePassword">确认修改</el-button>
            <el-button @click="resetPwdForm">重置</el-button>
          </el-form-item>
        </el-form>
      </el-card>
    </template>

    <!-- 编辑资料弹窗 -->
    <el-dialog v-model="editVisible" title="编辑资料" width="520px" :close-on-click-modal="false">
      <el-form ref="editFormRef" :model="editForm" :rules="editRules" label-width="90px">
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="editForm.nickname" />
        </el-form-item>
        <!-- 2026-11-18 迭代九：头像上传（复用通用上传接口拿 URL，存入 avatar 字段；单张） -->
        <el-form-item label="头像" prop="avatar">
          <div class="avatar-uploader-cell">
            <ImageUploader v-model="avatarList" :limit="1" :cover-mode="false" />
          </div>
        </el-form-item>
        <el-form-item label="学院" prop="college">
          <el-input v-model="editForm.college" placeholder="选填" />
        </el-form-item>
        <el-form-item label="学号" prop="studentNo">
          <el-input v-model="editForm.studentNo" placeholder="选填，平台内唯一" />
        </el-form-item>
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="editForm.phone" placeholder="选填" />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="editForm.email" placeholder="选填" />
        </el-form-item>
        <el-form-item label="个人简介" prop="bio">
          <el-input v-model="editForm.bio" type="textarea" :rows="3" maxlength="255" show-word-limit placeholder="选填" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editLoading" @click="handleSaveProfile">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import { getMyProfile, updateMyProfile, updatePassword } from '@/api/user'
import { getCredit, getCreditChangeLogs } from '@/api/credit'
import { useUserStore } from '@/stores/user'
import ImageUploader from '@/components/ImageUploader.vue'

const store = useUserStore()
const router = useRouter()

const loading = ref(false)
const error = ref('')
const user = ref(null)

// 编辑资料
const editVisible = ref(false)
const editFormRef = ref()
const editLoading = ref(false)
const editForm = reactive({
  nickname: '', avatar: '', college: '', studentNo: '', phone: '', email: '', bio: ''
})

// 2026-11-18 迭代九：头像上传 —— ImageUploader 的 v-model 是 URL 数组（限 1 张），
// 这里与 editForm.avatar（单 URL 字符串）双向映射；上限 1 张，多传的会被组件拦住
const avatarList = computed({
  get: () => (editForm.avatar ? [editForm.avatar] : []),
  set: (list) => {
    editForm.avatar = (list && list[0]) || ''
  }
})

// 修改密码
const pwdFormRef = ref()
const pwdLoading = ref(false)
const pwdForm = reactive({ oldPassword: '', newPassword: '' })

// P14：我的信誉（只读明细，后端统一计算，前端无写入入口）
const credit = ref(null)
const creditLoading = ref(false)

const loadCredit = async () => {
  if (!user.value?.id) return
  creditLoading.value = true
  try {
    credit.value = await getCredit(user.value.id)
  } catch (e) {
    // 明细拿不到不阻断整页（个人资料才是本页主体）
    credit.value = null
  } finally {
    creditLoading.value = false
  }
}

/** 平均分：未收到评价时后端返回 null */
const avgText = computed(() => {
  const v = credit.value?.averageRating
  return v === null || v === undefined ? '暂无' : Number(v).toFixed(1)
})

// ---- 2026-11-19（spapy 要求）：加分 / 扣分明细 ----
const creditLogs = ref([])
const creditLogsLoading = ref(false)

const loadCreditLogs = async () => {
  if (!user.value?.id) return
  creditLogsLoading.value = true
  try {
    creditLogs.value = (await getCreditChangeLogs(user.value.id)) || []
  } catch (e) {
    // 403（异常会话）/ 网络异常：明细不阻断整页
    creditLogs.value = []
  } finally {
    creditLogsLoading.value = false
  }
}

const formatLogTime = (value) => (value ? String(value).replace('T', ' ').slice(0, 19) : '—')

/** 分数配色，与商品详情页卖家信誉分同一口径（≥90 优 / ≥70 中 / 其余差） */
const scoreClass = computed(() => {
  const s = credit.value?.creditScore ?? 100
  if (s >= 90) return 'score-good'
  if (s >= 70) return 'score-mid'
  return 'score-bad'
})

const editRules = {
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }],
  phone: [{ pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }],
  email: [{ type: 'email', message: '邮箱格式不正确', trigger: 'blur' }]
}

const pwdRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 20, message: '新密码长度为 6~20 位', trigger: 'blur' }
  ]
}

const loadProfile = async () => {
  loading.value = true
  error.value = ''
  try {
    user.value = await getMyProfile()
    // 同步到 store，导航栏昵称才能跟着变
    store.userInfo = user.value
    // P14：资料加载成功后顺带取信誉明细（失败不影响本页）
    await loadCredit()
    await loadCreditLogs()
  } catch (e) {
    error.value = e.message || '加载个人资料失败'
  } finally {
    loading.value = false
  }
}

const openEdit = () => {
  const u = user.value
  Object.assign(editForm, {
    nickname: u.nickname || '',
    avatar: u.avatar || '',
    college: u.college || '',
    studentNo: u.studentNo || '',
    phone: u.phone || '',
    email: u.email || '',
    bio: u.bio || ''
  })
  editVisible.value = true
}

const handleSaveProfile = async () => {
  const valid = await editFormRef.value.validate().catch(() => false)
  if (!valid) return

  editLoading.value = true
  try {
    const updated = await updateMyProfile(editForm)
    user.value = updated
    store.userInfo = updated
    editVisible.value = false
    ElMessage.success('资料已更新')
  } catch (e) {
    ElMessage.error(e.message || '保存失败')
  } finally {
    editLoading.value = false
  }
}

const handleChangePassword = async () => {
  const valid = await pwdFormRef.value.validate().catch(() => false)
  if (!valid) return

  pwdLoading.value = true
  try {
    await updatePassword(pwdForm)
    ElMessage.success('密码已修改')
    resetPwdForm()
  } catch (e) {
    ElMessage.error(e.message || '修改失败')
  } finally {
    pwdLoading.value = false
  }
}

const resetPwdForm = () => {
  pwdForm.oldPassword = ''
  pwdForm.newPassword = ''
  pwdFormRef.value?.clearValidate()
}

onMounted(loadProfile)
</script>

<style scoped>
.mt-16 {
  margin-top: 16px;
}

.quick-card {
  margin-bottom: 16px;
}

.quick-row {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

.quick-row-2nd {
  margin-top: 10px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.credit-score {
  font-size: 18px;
  font-weight: 600;
  color: #e6a23c;
}

.credit-hint {
  margin-left: 6px;
  font-size: 12px;
  color: #909399;
}

/* P14：我的信誉明细 */
.credit-loading {
  font-size: 13px;
  color: #909399;
}

.credit-detail {
  display: flex;
  align-items: baseline;
  gap: 20px;
  flex-wrap: wrap;
}

.credit-score-big {
  font-size: 40px;
  font-weight: 700;
  line-height: 1;
}

.score-good {
  color: #67c23a;
}

.score-mid {
  color: #e6a23c;
}

.score-bad {
  color: #f56c6c;
}

/* 2026-11-19：信誉加分/扣分明细 */
.log-divider {
  font-size: 13px;
  color: #606266;
}

.delta-plus {
  color: #67c23a;
  font-weight: 600;
}

.delta-minus {
  color: #f56c6c;
  font-weight: 600;
}

.delta-zero {
  color: #909399;
}

.credit-meta {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 13px;
  color: #606266;
}

.meta-good {
  color: #67c23a;
}

.meta-bad {
  color: #f56c6c;
}

.credit-tip {
  margin-top: 12px;
  font-size: 12px;
  color: #909399;
}

.privacy-alert {
  margin-top: 16px;
}

.pwd-form {
  max-width: 460px;
}
</style>
