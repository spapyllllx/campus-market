<template>
  <div class="product-card" :class="{ 'card-disabled': !clickable }" @click="goDetail">
    <div class="cover-box" :style="{ aspectRatio: coverAspect }">
      <img
        v-if="product.coverImage"
        :src="product.coverImage"
        class="cover"
        :class="{ 'cover-dim': !clickable }"
        :alt="product.title"
        loading="lazy"
      />
      <div v-else class="cover cover-empty">
        <svg class="empty-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <rect x="3" y="4" width="18" height="16" rx="2" />
          <circle cx="8.5" cy="9.5" r="1.6" />
          <path d="M21 16l-5-5L7 20" />
        </svg>
        <!-- 求购帖的图片是可选项（0~6 张），无图是常态而不是缺陷 —— 文案要说清这一点 -->
        <span>{{ isWant ? '求购需求 · 暂无图片' : '暂无图片' }}</span>
      </div>

      <!-- 求购角标：与出售卡片一眼可区分（2026-11-19 求购/需求广场） -->
      <el-tag v-if="isWant" class="corner corner-want" type="success" effect="dark" size="small">
        求购
      </el-tag>

      <!-- 「交易中」与「在售」必须一眼能区分（任务书①要求 TRADING 要有标注） -->
      <el-tag v-else-if="isTrading" class="corner" type="warning" effect="dark" size="small">交易中</el-tag>

      <!-- P6：「我的收藏」里商品已下架 / 售出时，在图上直接说明"为什么买不到" -->
      <div v-if="!clickable && unavailableReason" class="mask">
        <span>{{ unavailableReason }}</span>
      </div>
    </div>

    <div class="info">
      <div class="title" :title="product.title">{{ product.title }}</div>

      <div class="price-row">
        <!-- 只有求购帖需要标"期望价"（出售帖的金额语义自明，加标签反而噪声） -->
        <span v-if="isWant" class="price-tag">{{ product.priceLabel || '期望价' }}</span>
        <span class="price"><span class="yen">￥</span>{{ formatAmount(product.price) }}</span>
        <span v-if="hasOriginalPrice" class="original">￥{{ formatAmount(product.originalPrice) }}</span>
      </div>

      <div class="meta">
        <span v-if="product.categoryName" class="chip">{{ product.categoryName }}</span>
        <span v-if="product.conditionLabel" class="chip">{{ product.conditionLabel }}</span>
      </div>

      <div class="foot">
        <span>{{ product.tradeMethodLabel || '' }}</span>
        <span>{{ product.viewCount ?? 0 }} 次浏览 / {{ product.favoriteCount ?? 0 }} 人收藏</span>
      </div>
    </div>
  </div>
</template>

<script setup>
/**
 * 商品卡片 —— P5 复用组件（商品广场 / 搜索结果 / P6 我的收藏 共用）。
 *
 * 只依赖列表接口能保证的字段（coverImage / 不含相册、不含卖家信息），
 * 所以卡片天然不需要额外请求 —— 列表接口刻意不联查相册与用户表就是为了避开 N+1。
 *
 * 状态文案一律用后端返回的 statusLabel，前端不自行翻译枚举（总指令第二十七条）。
 *
 * 【P6 新增的两个 prop 都是"可选且默认保持原行为"，商品广场的用法一字未改】
 *  - clickable：置灰 + 不跳详情。用于「我的收藏」里已下架/售出的商品 ——
 *    它们本来就不是公开商品，点进详情只会拿到 403，不如在卡片上直接说清楚；
 *  - unavailableReason：后端给的中文原因（如"该商品已售出"），盖在封面上。
 *
 * 【设计优化】新增 `varied`：瀑布流场景下按商品 id 派生封面比例，制造 Pinterest 式
 *   高低错落的节奏；默认 false 保持原 4:3 统一比例，避免影响我的收藏 / 我的商品等网格页。
 */
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { PRODUCT_STATUS, PRODUCT_TYPE } from '@/constants/enums'

const props = defineProps({
  product: { type: Object, required: true },
  /** 是否可点击进入详情（默认 true，与 P5 行为一致） */
  clickable: { type: Boolean, default: true },
  /** 不可交易原因（后端 unavailableReason），非空时会盖在封面上 */
  unavailableReason: { type: String, default: '' },
  /** 瀑布流模式：按 id 派生封面比例，制造错落节奏（默认 false = 统一 4:3） */
  varied: { type: Boolean, default: false }
})

const router = useRouter()

const isTrading = computed(() => props.product.status === PRODUCT_STATUS.TRADING)

/** 求购需求帖：角标、价格语义、无图文案都随它变（类型由后端返回，前端不猜） */
const isWant = computed(() => props.product.productType === PRODUCT_TYPE.WANT)

/** 封面比例：varied 时按 id 在若干个竖向/方形比例间轮换，形成瀑布流节奏 */
const ASPECTS = ['4 / 5', '3 / 4', '1 / 1', '5 / 6', '4 / 5']
const coverAspect = computed(() => {
  if (!props.varied) return '4 / 3'
  const id = Number(props.product?.id) || 0
  return ASPECTS[id % ASPECTS.length]
})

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
  if (!props.clickable) return
  router.push(`/products/${props.product.id}`)
}
</script>

<style scoped>
/* 无描边阴影卡：静止时几乎隐形，hover 才浮起 —— 比「边框 + 阴影」更轻盈 */
.product-card {
  background: var(--cm-surface);
  border-radius: var(--cm-radius-lg);
  box-shadow: var(--cm-shadow-sm);
  overflow: hidden;
  cursor: pointer;
  transition: box-shadow var(--cm-duration) var(--cm-ease),
    transform var(--cm-duration) var(--cm-ease);
  display: flex;
  flex-direction: column;
  height: auto;
}

.product-card:hover {
  box-shadow: var(--cm-shadow-lg);
  transform: translateY(-4px);
}

.cover-box {
  position: relative;
  width: 100%;
  background: var(--cm-surface-2);
  overflow: hidden;
}

.cover {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
  transition: transform 0.5s var(--cm-ease);
}

/* hover 时封面轻微放大，配合卡片上浮形成有质感的微交互 */
.product-card:hover .cover {
  transform: scale(1.04);
}

.cover-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  background: linear-gradient(135deg, var(--cm-surface-2), #ececf0);
  color: var(--cm-text-3);
  font-size: 13px;
}

.empty-icon {
  width: 34px;
  height: 34px;
  opacity: 0.45;
}

.corner {
  position: absolute;
  top: 10px;
  right: 10px;
  box-shadow: var(--cm-shadow-sm);
}

/* 求购角标用绿色，与"交易中"的橙色区分开，避免两种角标被看成一回事 */
.corner-want {
  background: #12b76a;
  border-color: #12b76a;
}

.price-tag {
  font-size: 11px;
  font-weight: 600;
  color: #12b76a;
  background: rgba(18, 183, 106, 0.1);
  border-radius: var(--cm-radius-pill);
  padding: 2px 7px;
  line-height: 1.4;
}

/* ---- P6：不可交易状态（「我的收藏」里已下架/售出的商品）---- */

.card-disabled {
  cursor: default;
}

.card-disabled:hover {
  box-shadow: var(--cm-shadow-sm);
  transform: none;
}

.cover-dim {
  filter: grayscale(1);
  opacity: 0.45;
}

.mask {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0 12px;
  background: rgba(255, 255, 255, 0.72);
  color: var(--cm-text-2);
  font-size: 13px;
  text-align: center;
  line-height: 1.5;
}

.info {
  padding: 13px 15px 14px;
  display: flex;
  flex-direction: column;
  gap: 9px;
  flex: 1;
}

.title {
  font-size: 14px;
  font-weight: 600;
  color: var(--cm-text);
  line-height: 1.45;
  min-height: 40px;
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
  font-size: 19px;
  font-weight: 700;
  color: var(--cm-brand);
  letter-spacing: -0.3px;
  line-height: 1;
}

.price .yen {
  font-size: 13px;
  font-weight: 600;
  margin-right: 1px;
}

.original {
  font-size: 12px;
  color: var(--cm-text-3);
  text-decoration: line-through;
}

/* 自绘轻量标签：比 el-tag 更轻，不抢价格的视觉焦点 */
.meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.chip {
  padding: 3px 10px;
  border-radius: var(--cm-radius-pill);
  background: var(--cm-surface-2);
  color: var(--cm-text-2);
  font-size: 12px;
  line-height: 1.5;
}

.foot {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--cm-border);
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--cm-text-3);
}
</style>
