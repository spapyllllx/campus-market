<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <span>数据统计（P15 · 全部来自真实业务数据聚合）</span>
        <el-button :loading="loading" @click="loadOverview">刷新</el-button>
      </div>
    </template>

    <!-- 加载态 -->
    <div v-if="loading" v-loading="loading" class="state-block" element-loading-text="正在统计…" />

    <!-- 错误态（网络异常 / 权限不足等） -->
    <el-result
      v-else-if="error"
      icon="error"
      title="统计数据加载失败"
      :sub-title="error"
    >
      <template #extra>
        <el-button type="primary" @click="loadOverview">重试</el-button>
      </template>
    </el-result>

    <!-- 数据态：纯数字卡片呈现（已拍板不引图表库） -->
    <template v-else-if="stats">
      <el-empty v-if="stats.userTotal === 0" description="平台还没有用户数据" />

      <template v-else>
        <!-- 用户与商品 -->
        <h3 class="group-title">用户与商品</h3>
        <el-row :gutter="16">
          <el-col v-for="card in userProductCards" :key="card.label" :span="6">
            <el-card shadow="hover" class="stat-card">
              <div class="stat-value">{{ formatValue(stats[card.field]) }}</div>
              <div class="stat-label">{{ card.label }}</div>
            </el-card>
          </el-col>
        </el-row>

        <!-- 商品类型分口径（2026-11-19 新增） -->
        <h3 class="group-title">商品类型分口径（出售 / 求购）</h3>
        <el-row :gutter="16">
          <el-col v-for="card in typeSplitCards" :key="card.label" :span="6">
            <el-card shadow="hover" class="stat-card">
              <div class="stat-value">{{ formatValue(stats[card.field]) }}</div>
              <div class="stat-label">{{ card.label }}</div>
            </el-card>
          </el-col>
        </el-row>

        <!-- 交易 -->
        <h3 class="group-title">交易</h3>
        <el-row :gutter="16">
          <el-col v-for="card in tradeCards" :key="card.label" :span="6">
            <el-card shadow="hover" class="stat-card">
              <div class="stat-value">{{ formatValue(stats[card.field]) }}</div>
              <div class="stat-label">{{ card.label }}</div>
            </el-card>
          </el-col>
        </el-row>

        <!-- 审核（含 AI） -->
        <h3 class="group-title">商品审核与 AI 审核</h3>
        <el-row :gutter="16">
          <el-col v-for="card in auditCards" :key="card.label" :span="6">
            <el-card shadow="hover" class="stat-card">
              <div class="stat-value">{{ formatValue(stats[card.field]) }}</div>
              <div class="stat-label">{{ card.label }}</div>
            </el-card>
          </el-col>
        </el-row>

        <!-- 评价与信誉 -->
        <h3 class="group-title">评价与信誉（直接读取信誉权威值，不做重算）</h3>
        <el-row :gutter="16">
          <el-col v-for="card in creditCards" :key="card.label" :span="6">
            <el-card shadow="hover" class="stat-card">
              <div class="stat-value">{{ formatValue(stats[card.field]) }}</div>
              <div class="stat-label">{{ card.label }}</div>
            </el-card>
          </el-col>
        </el-row>
        <el-row :gutter="16" class="distribution-row">
          <el-col :span="24">
            <el-card shadow="never">
              <div class="distribution-line">
                <span class="stat-label">信誉分布：</span>
                <el-tag type="success" class="dist-tag">优秀(≥90)：{{ stats.creditExcellent }}</el-tag>
                <el-tag type="primary" class="dist-tag">良好(70~89)：{{ stats.creditGood }}</el-tag>
                <el-tag type="warning" class="dist-tag">一般(40~69)：{{ stats.creditMedium }}</el-tag>
                <el-tag type="danger" class="dist-tag">低分(&lt;40)：{{ stats.creditLow }}</el-tag>
              </div>
            </el-card>
          </el-col>
        </el-row>
      </template>
    </template>
  </el-card>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { getStatsOverview } from '@/api/adminStats'

/**
 * P15 管理员数据统计页（接口契约 §8.13）。
 *
 * 展示纪律：
 *  - **所有数字都是后端算好的**，本页零聚合、零拼接、零静态兜底数字
 *    （无数据就是 0，绝不写死一个数冒充真实统计 —— 总指令第二十二条）；
 *  - 平均值可能是 null（无评价 / 无信誉数据），显示"—"；
 *  - 加载态 / 错误态 / 重试齐全（总指令第二十七条）。
 */
const loading = ref(false)
const error = ref('')
const stats = ref(null)

/* 卡片分组：field 对应 AdminStatsVO 字段名（契约 §8.13.2），不改名、不再计算 */
const userProductCards = [
  { field: 'userTotal', label: '用户总数' },
  { field: 'productTotal', label: '商品总数' },
  { field: 'productOnSale', label: '在售商品（含求购）' },
  { field: 'productManualReview', label: '待人工审核' }
]
/* 2026-11-19（spapy 要求）：出售 / 求购分口径（迭代十四遗留项补齐） */
const typeSplitCards = [
  { field: 'saleProductTotal', label: '出售商品' },
  { field: 'wantProductTotal', label: '求购需求' },
  { field: 'saleOnSale', label: '在售出售' },
  { field: 'wantOnSale', label: '正在求购' }
]
const tradeCards = [
  { field: 'tradeTotal', label: '交易总数' },
  { field: 'tradeCompleted', label: '完成交易' }
]
const auditCards = [
  { field: 'auditPassed', label: '审核通过（最终结果）' },
  { field: 'auditRejected', label: '审核拒绝（最终结果）' },
  { field: 'aiAuditTotal', label: 'AI 审核总量' },
  { field: 'aiAutoPass', label: 'AI 自动通过' },
  { field: 'aiAutoReject', label: 'AI 自动拒绝' },
  { field: 'aiToManual', label: 'AI 转人工' },
  { field: 'manualReviewCount', label: '人工复核次数' }
]
const creditCards = [
  { field: 'reviewTotal', label: '评价总数' },
  { field: 'reviewAvgRating', label: '平均评分' },
  { field: 'creditAvgScore', label: '全平台信誉均值' },
  { field: 'productPendingReview', label: '待审核商品（审核链路中）' }
]

const formatValue = (value) => {
  if (value === null || value === undefined) return '—'
  return value
}

const loadOverview = async () => {
  loading.value = true
  error.value = ''
  try {
    stats.value = await getStatsOverview()
  } catch (e) {
    error.value = e.message || '网络异常，请稍后重试'
    stats.value = null
  } finally {
    loading.value = false
  }
}

onMounted(loadOverview)
</script>

<style scoped>
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.state-block {
  min-height: 240px;
}

.group-title {
  margin: 8px 0 12px;
  font-size: 15px;
  color: #303133;
}

.stat-card {
  text-align: center;
  margin-bottom: 16px;
}

.stat-value {
  font-size: 28px;
  font-weight: 600;
  color: #303133;
}

.stat-label {
  margin-top: 6px;
  font-size: 13px;
  color: #909399;
}

.distribution-row {
  margin-top: 4px;
}

.distribution-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.dist-tag {
  margin-right: 12px;
}
</style>
