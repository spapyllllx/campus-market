<template>
  <div class="product-card" @click="goDetail">
    <div class="cover-box">
      <img
        v-if="product.coverImage"
        :src="product.coverImage"
        class="cover"
        :alt="product.title"
        loading="lazy"
      />
      <div v-else class="cover cover-empty">
        <span>暂无图片</span>
      </div>

      <!-- 「交易中」与「在售」必须一眼能区分（任务书①要求 TRADING 要有标注） -->
      <el-tag v-if="isTrading" class="corner" type="warning" effect="dark" size="small">交易中</el-tag>
    </div>

    <div class="info">
      <div class="title" :title="product.title">{{ product.title }}</div>

      <div class="price-row">
        <span class="price">￥{{ formatAmount(product.price) }}</span>
        <span v-if="hasOriginalPrice" class="original">￥{{ formatAmount(product.originalPrice) }}</span>
      </div>

      <div class="meta">
        <el-tag v-if="product.categoryName" size="small" type="info" effect="plain">
          {{ product.categoryName }}
        </el-tag>
        <el-tag v-if="product.conditionLabel" size="small" effect="plain">
          {{ product.conditionLabel }}
        </el-tag>
      </div>

      <div class="foot">
        <span>{{ product.tradeMethodLabel || '' }}</span>
        <span>{{ product.viewCount ?? 0 }} 次浏览</span>
      </div>
    </div>
  </div>
</template>

<script setup>
/**
 * 商品卡片 —— P5 复用组件（商品广场 / 搜索结果共用）。
 *
 * 只依赖列表接口能保证的字段（coverImage / 不含相册、不含卖家信息），
 * 所以卡片天然不需要额外请求 —— 列表接口刻意不联查相册与用户表就是为了避开 N+1。
 *
 * 状态文案一律用后端返回的 statusLabel，前端不自行翻译枚举（总指令第二十七条）。
 */
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { PRODUCT_STATUS } from '@/constants/enums'

const props = defineProps({
  product: { type: Object, required: true }
})

const router = useRouter()

const isTrading = computed(() => props.product.status === PRODUCT_STATUS.TRADING)

/** 原价要"比现价高"才有展示意义，否则划线价看着像 bug */
const hasOriginalPrice = computed(() => {
  const original = Number(props.product.originalPrice)
  const price = Number(props.product.price)
  return Number.isFinite(original) && original > 0 && original > price
})

function formatAmount(value) {
  const n = Number(value)
  if (!Number.isFinite(n)) return '-'
  // 整数不显示 .00，更像学生二手价；有小数则保留两位
  return Number.isInteger(n) ? String(n) : n.toFixed(2)
}

function goDetail() {
  router.push(`/products/${props.product.id}`)
}
</script>

<style scoped>
.product-card {
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  overflow: hidden;
  cursor: pointer;
  transition: box-shadow 0.2s, transform 0.2s;
  display: flex;
  flex-direction: column;
  height: 100%;
}

.product-card:hover {
  box-shadow: 0 6px 18px rgba(0, 0, 0, 0.1);
  transform: translateY(-2px);
}

.cover-box {
  position: relative;
  width: 100%;
  aspect-ratio: 4 / 3;
  background: #f5f7fa;
  overflow: hidden;
}

.cover {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.cover-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  color: #c0c4cc;
  font-size: 13px;
}

.corner {
  position: absolute;
  top: 8px;
  right: 8px;
}

.info {
  padding: 10px 12px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex: 1;
}

.title {
  font-size: 14px;
  color: #303133;
  line-height: 1.4;
  height: 40px;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.price-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.price {
  font-size: 18px;
  font-weight: 600;
  color: #f56c6c;
}

.original {
  font-size: 12px;
  color: #a8abb2;
  text-decoration: line-through;
}

.meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.foot {
  margin-top: auto;
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #909399;
}
</style>
