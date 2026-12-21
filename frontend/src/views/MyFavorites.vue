<template>
  <div class="favorites">
    <div class="head">
      <div>
        <h2 class="head-title">我的收藏</h2>
        <p class="head-sub">共 {{ total }} 件；已下架或已售出的商品会保留在这里，并标注原因</p>
      </div>
      <el-button @click="router.push('/')">去商品广场逛逛</el-button>
    </div>

    <!-- 错误态：给重试入口而不是白屏 -->
    <el-alert
      v-if="errorMsg"
      class="state-block"
      type="error"
      :closable="false"
      show-icon
      :title="errorMsg"
    >
      <template #default>
        <el-button link type="primary" @click="load">重新加载</el-button>
      </template>
    </el-alert>

    <div v-loading="loading" class="list-wrap">
      <div v-if="!loading && !errorMsg && records.length === 0" class="state-block">
        <el-empty description="你还没有收藏任何商品">
          <el-button type="primary" @click="router.push('/')">去商品广场看看</el-button>
        </el-empty>
      </div>

      <div v-else class="grid">
        <div v-for="item in records" :key="item.id" class="fav-item">
          <!-- 复用商品卡片：不可交易的商品置灰 + 不跳详情（点进去只会拿到 403） -->
          <ProductCard
            :product="item"
            :clickable="isAvailable(item)"
            :unavailable-reason="item.unavailableReason || ''"
          />

          <div class="item-foot">
            <el-tag :type="statusTagType(item.status)" size="small">{{ item.statusLabel }}</el-tag>
            <span class="item-spacer" />
            <el-button
              class="remove-btn"
              link
              type="danger"
              size="small"
              :loading="removingId === item.id"
              @click="handleRemove(item)"
            >
              取消收藏
            </el-button>
          </div>
        </div>
      </div>
    </div>

    <div v-if="total > 0" class="pager-row">
      <el-pagination
        background
        layout="total, prev, pager, next"
        :total="total"
        :current-page="pageNum"
        :page-size="pageSize"
        @current-change="handlePageChange"
      />
    </div>
  </div>
</template>

<script setup>
/**
 * 我的收藏 —— P6 新增（接口契约 8.6 `GET /favorites`）。
 *
 * 【与「我的商品」的分工】
 * 「我的商品」是我发布的（`/products/my`，P4 已实装，P6 未改动）；
 * 本页是我收藏的（`/favorites`，P6 新增）。两者都是"个人数据"，但主体完全不同。
 *
 * 【为什么不隐藏失效商品】
 * 收藏之后商品可能被卖家下架、卖掉或退回审核。这些条目一旦静默消失，
 * 用户会以为"我的收藏丢了"。所以后端保留条目并给出 unavailableReason，
 * 本页把它渲染成置灰卡片并写明原因（参数 D）。
 *
 * 【状态文案一律来自后端】
 * statusLabel / unavailableReason 都由后端给（总指令第二十七条），
 * 前端只根据状态决定标签颜色与"能不能点"，不做文案翻译。
 */
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import ProductCard from '@/components/ProductCard.vue'
import { listMyFavorites, removeFavorite } from '@/api/favorite'
import { PRODUCT_STATUS } from '@/constants/enums'

const router = useRouter()

const records = ref([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(12)
const loading = ref(false)
const errorMsg = ref('')
const removingId = ref(null)

/**
 * 可点进详情的状态（在售 / 交易中）。与后端可见性规则保持一致：
 * 2026-11-18 起 TRADING 不再公开，非参与方点进详情后端会 403 并由详情页友好提示，
 * 参与方（买卖双方）正常可看 —— 前端不自行判断参与方身份。
 */
function isAvailable(item) {
  return item.status === PRODUCT_STATUS.ON_SALE || item.status === PRODUCT_STATUS.TRADING
}

function statusTagType(status) {
  switch (status) {
    case PRODUCT_STATUS.ON_SALE:
      return 'success'
    case PRODUCT_STATUS.TRADING:
      return 'warning'
    case PRODUCT_STATUS.SOLD:
      return 'info'
    case PRODUCT_STATUS.REJECTED:
      return 'danger'
    default:
      return 'info'
  }
}

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    const page = await listMyFavorites({ pageNum: pageNum.value, pageSize: pageSize.value })
    records.value = page?.records ?? []
    total.value = Number(page?.total) || 0
  } catch (e) {
    records.value = []
    total.value = 0
    errorMsg.value = e.message || '收藏列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function handleRemove(item) {
  try {
    await ElMessageBox.confirm(`确定要取消收藏「${item.title}」吗？`, '取消收藏', {
      type: 'warning',
      confirmButtonText: '取消收藏',
      cancelButtonText: '再想想'
    })
  } catch {
    return
  }
  removingId.value = item.id
  try {
    await removeFavorite(item.id)
    ElMessage.success('已取消收藏')
    // 取消后可能当前页只剩空页（例如第 2 页只剩 1 条），退一页再刷新更自然
    if (records.value.length === 1 && pageNum.value > 1) {
      pageNum.value -= 1
    }
    await load()
  } catch (e) {
    ElMessage.error(e.message || '取消收藏失败')
  } finally {
    removingId.value = null
  }
}

function handlePageChange(page) {
  pageNum.value = page
  load()
}

onMounted(load)
</script>

<style scoped>
.favorites {
  max-width: 1160px;
  margin: 0 auto;
}

.head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.head-title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.head-sub {
  margin-top: 6px;
  font-size: 13px;
  color: #909399;
}

.state-block {
  margin-bottom: 16px;
}

.list-wrap {
  min-height: 220px;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 16px;
}

.fav-item {
  display: flex;
  flex-direction: column;
}

.item-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 4px 0;
}

.item-spacer {
  flex: 1;
}

.pager-row {
  margin-top: 20px;
  display: flex;
  justify-content: center;
}
</style>
