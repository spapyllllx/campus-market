<template>
  <span class="bl" :class="`bl--${variant}`" :style="rootStyle">
    <svg
      class="bl-svg"
      :width="pxSize"
      :height="pxSize"
      viewBox="0 0 32 32"
      role="img"
      :aria-label="ariaLabel"
      focusable="false"
    >
      <defs>
        <linearGradient :id="`${uid}-bg`" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stop-color="#d4495e" />
          <stop offset="100%" stop-color="#fb7185" />
        </linearGradient>
        <linearGradient :id="`${uid}-fg`" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stop-color="#d4495e" />
          <stop offset="100%" stop-color="#fb7185" />
        </linearGradient>
      </defs>

      <!-- 底：品牌渐变圆角方块（brand / mono 变体不画底） -->
      <rect
        v-if="variant === 'gradient'"
        x="0"
        y="0"
        width="32"
        height="32"
        rx="9"
        :fill="`url(#${uid}-bg)`"
      />

      <!-- 字形：循环交换的双箭头环 + 中心一件「物品」 -->
      <g
        :fill="glyphFill"
        :stroke="glyphStroke"
        stroke-width="3"
        stroke-linecap="round"
        stroke-linejoin="round"
        fill-rule="evenodd"
      >
        <!-- 上半环（左 → 右） -->
        <path d="M9.89 13.78 A6.5 6.5 0 0 1 22.11 13.78" fill="none" />
        <path d="M18.64 11.85 L22.11 13.78" fill="none" />
        <path d="M23.52 10.07 L22.11 13.78" fill="none" />

        <!-- 下半环（右 → 左） -->
        <path d="M22.11 18.22 A6.5 6.5 0 0 1 9.89 18.22" fill="none" />
        <path d="M13.36 20.15 L9.89 18.22" fill="none" />
        <path d="M8.48 21.93 L9.89 18.22" fill="none" />

        <!-- 中心：一件正在流转的物品 -->
        <rect x="13" y="13" width="6" height="6" rx="1.8" stroke="none" />
      </g>
    </svg>

    <span v-if="wordmark" class="bl-word">换物局</span>
  </span>
</template>

<script setup>
/**
 * BrandLogo —— 「换物局」品牌标识
 *
 * 设计释义：
 *   - **外环双箭头**：上下两条半环箭头首尾相对，构成一个永动的交换循环 —— 对应「换」：
 *     闲置不是被丢弃，而是在同学之间不断流转。
 *   - **中心方块**：环心的一件「物品」—— 对应「物」：被交换的始终是具体的物件。
 *   - **圆角方块底**：品牌渐变（#d4495e → #fb7185），圆角 9/32 ≈ 与全站 --cm-radius 体系同源，
 *     在大到落地页、小到 16px favicon 都能保持识别度。
 *   - 负形（环与中心物之间的空隙）经过计算：内环半径 6.5 - 1.5(半线宽) = 5.0，
 *     中心方块对角 4.24，留出约 0.76 的呼吸，缩小到 16px 也不糊。
 *
 * 变体：
 *   - gradient（默认）：渐变底 + 白色字形，用于浅色背景（顶栏 / 页脚）
 *   - brand：无底，字形用品牌渐变，用于白色卡片内（登录 / 注册左面板）
 *   - mono：无底，字形用 currentColor，用于深色侧边栏（管理后台）
 */
import { computed } from 'vue'

let seq = 0
const uid = `bl${(seq += 1)}-${Math.random().toString(36).slice(2, 7)}`

const props = defineProps({
  /** 尺寸（px） */
  size: { type: [Number, String], default: 28 },
  /** gradient | brand | mono */
  variant: { type: String, default: 'gradient' },
  /** 是否附带「换物局」文字标 */
  wordmark: { type: Boolean, default: false },
  ariaLabel: { type: String, default: '换物局' }
})

const pxSize = computed(() => (typeof props.size === 'number' ? `${props.size}px` : props.size))
const rootStyle = computed(() => ({ '--bl-size': pxSize.value }))

const glyphFill = computed(() => {
  if (props.variant === 'gradient') return '#ffffff'
  if (props.variant === 'brand') return `url(#${uid}-fg)`
  return 'currentColor'
})
const glyphStroke = computed(() => {
  if (props.variant === 'gradient') return '#ffffff'
  if (props.variant === 'brand') return `url(#${uid}-fg)`
  return 'currentColor'
})
</script>

<style scoped>
.bl {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex: none;
  line-height: 1;
}

.bl-svg {
  display: block;
  flex: none;
}

/* 渐变底自带品牌投影，与全站 --cm-shadow-brand 同源 */
.bl--gradient .bl-svg {
  filter: drop-shadow(0 4px 10px rgba(212, 73, 94, 0.28));
}

.bl-word {
  font-size: 18px;
  font-weight: 800;
  letter-spacing: 0.5px;
  color: var(--cm-text);
}

.bl--mono .bl-word {
  color: currentColor;
}
</style>
