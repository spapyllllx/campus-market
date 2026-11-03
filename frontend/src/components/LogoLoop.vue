<template>
  <div
    ref="containerRef"
    class="logoloop"
    :class="rootClass"
    :style="containerStyle"
    role="region"
    :aria-label="ariaLabel"
  >
    <div
      ref="trackRef"
      class="logoloop__track"
      @mouseenter="onEnter"
      @mouseleave="onLeave"
    >
      <ul
        v-for="copy in copyCount"
        :key="`copy-${copy}`"
        :ref="(el) => setSeq(el, copy)"
        class="logoloop__list"
        role="list"
        :aria-hidden="copy > 1 ? 'true' : undefined"
      >
        <li
          v-for="(item, i) in items"
          :key="`${copy}-${i}`"
          class="logoloop__item"
          role="listitem"
        >
          <!-- 默认渲染：图片 or 纯文本；需要复杂节点（如商品卡）时用默认插槽自定义 -->
          <slot :item="item" :index="i">
            <a
              v-if="item.href"
              class="logoloop__link"
              :href="item.href"
              :aria-label="item.alt || item.title || 'loop link'"
              target="_blank"
              rel="noreferrer noopener"
            >
              <img
                v-if="item.src"
                :src="item.src"
                :alt="item.alt || ''"
                :title="item.title"
                loading="lazy"
                decoding="async"
                draggable="false"
              />
              <span v-else class="logoloop__node">{{ item.title }}</span>
            </a>
            <template v-else>
              <img
                v-if="item.src"
                :src="item.src"
                :alt="item.alt || ''"
                :title="item.title"
                loading="lazy"
                decoding="async"
                draggable="false"
              />
              <span v-else class="logoloop__node">{{ item.title }}</span>
            </template>
          </slot>
        </li>
      </ul>
    </div>
  </div>
</template>

<script setup>
/**
 * LogoLoop —— 无限循环滚动（无缝跑马灯）
 *
 * 来源：React Bits 的 `LogoLoop`（JavaScript + CSS 变体）。
 * 本项目为 Vue 3 + Element Plus，这里做等价移植（零新增依赖）：
 *   - requestAnimationFrame + 指数平滑（SMOOTH_TAU = 0.25）逼近目标速度，hover 可平滑减速/暂停
 *   - 用「序列宽度取模」实现无缝循环；按容器宽度自动计算需要的副本数（MIN_COPIES=2 + 2 冗余）
 *   - ResizeObserver 监听容器与序列尺寸；图片加载完成后重新测量
 *   - 支持 left/right/up/down 四向、边缘渐隐 fadeOut、hover 放大 scaleOnHover
 *   - 尊重 prefers-reduced-motion（不做位移）
 *
 * 与 React 版的差异（为适配本项目）：
 *   - `logos` → 统一叫 `items`，既支持 { src, alt, title, href }，也支持通过**默认插槽**渲染任意内容（本项目用它渲染商品卡）
 *   - 移除 `renderItem`（Vue 用插槽更自然）
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const ANIMATION_CONFIG = { SMOOTH_TAU: 0.25, MIN_COPIES: 2, COPY_HEADROOM: 2 }

const props = defineProps({
  items: { type: Array, default: () => [] },
  /** 速度 px/s，负数反向 */
  speed: { type: Number, default: 120 },
  /** left | right | up | down */
  direction: { type: String, default: 'left' },
  width: { type: [Number, String], default: '100%' },
  logoHeight: { type: Number, default: 28 },
  gap: { type: Number, default: 32 },
  /** hover 时的速度，0 = 暂停（默认 0，便于点击商品） */
  hoverSpeed: { type: Number, default: 0 },
  fadeOut: { type: Boolean, default: false },
  fadeOutColor: { type: String, default: undefined },
  scaleOnHover: { type: Boolean, default: false },
  ariaLabel: { type: String, default: '循环展示' }
})

const containerRef = ref(null)
const trackRef = ref(null)
let seqEl = null
const seqWidth = ref(0)
const seqHeight = ref(0)
const copyCount = ref(ANIMATION_CONFIG.MIN_COPIES)
const isHovered = ref(false)

const isVertical = computed(() => props.direction === 'up' || props.direction === 'down')
const effectiveHoverSpeed = computed(() => props.hoverSpeed)

const targetVelocity = computed(() => {
  const magnitude = Math.abs(props.speed)
  const dirMul = isVertical.value
    ? props.direction === 'up'
      ? 1
      : -1
    : props.direction === 'left'
      ? 1
      : -1
  const speedMul = props.speed < 0 ? -1 : 1
  return magnitude * dirMul * speedMul
})

const rootClass = computed(() =>
  [
    isVertical.value ? 'logoloop--vertical' : 'logoloop--horizontal',
    props.fadeOut && 'logoloop--fade',
    props.scaleOnHover && 'logoloop--scale-hover'
  ]
    .filter(Boolean)
    .join(' ')
)

const containerStyle = computed(() => {
  const w = typeof props.width === 'number' ? `${props.width}px` : props.width
  return {
    width: isVertical.value ? (w === '100%' ? undefined : w) : w || '100%',
    '--logoloop-gap': `${props.gap}px`,
    '--logoloop-logoHeight': `${props.logoHeight}px`,
    ...(props.fadeOutColor ? { '--logoloop-fadeColor': props.fadeOutColor } : {})
  }
})

function setSeq(el, copy) {
  if (copy === 1) seqEl = el ?? null
}

/* ---------------- 尺寸测量 ---------------- */
function updateDimensions() {
  const containerW = containerRef.value?.clientWidth ?? 0
  const rect = seqEl?.getBoundingClientRect?.()
  const w = rect?.width ?? 0
  const h = rect?.height ?? 0

  if (isVertical.value) {
    const parentH = containerRef.value?.parentElement?.clientHeight ?? 0
    if (containerRef.value && parentH > 0) {
      containerRef.value.style.height = `${Math.ceil(parentH)}px`
    }
    if (h > 0) {
      seqHeight.value = Math.ceil(h)
      const viewport = containerRef.value?.clientHeight ?? parentH ?? h
      copyCount.value = Math.max(
        ANIMATION_CONFIG.MIN_COPIES,
        Math.ceil(viewport / h) + ANIMATION_CONFIG.COPY_HEADROOM
      )
    }
  } else if (w > 0) {
    seqWidth.value = Math.ceil(w)
    copyCount.value = Math.max(
      ANIMATION_CONFIG.MIN_COPIES,
      Math.ceil(containerW / w) + ANIMATION_CONFIG.COPY_HEADROOM
    )
  }
}

/* ---------------- 动画循环 ---------------- */
let rafId = null
let lastTs = null
let offset = 0
let velocity = 0
let reduceMotion = false

function animate(ts) {
  if (lastTs === null) lastTs = ts
  const dt = Math.max(0, ts - lastTs) / 1000
  lastTs = ts

  const target =
    isHovered.value && effectiveHoverSpeed.value !== undefined
      ? effectiveHoverSpeed.value
      : targetVelocity.value

  // 指数平滑：与 React 版 1 - exp(-dt / TAU) 完全一致
  const easing = 1 - Math.exp(-dt / ANIMATION_CONFIG.SMOOTH_TAU)
  velocity += (target - velocity) * easing

  const seqSize = isVertical.value ? seqHeight.value : seqWidth.value
  if (seqSize > 0 && trackRef.value) {
    offset = (((offset + velocity * dt) % seqSize) + seqSize) % seqSize
    trackRef.value.style.transform = isVertical.value
      ? `translate3d(0, ${-offset}px, 0)`
      : `translate3d(${-offset}px, 0, 0)`
  }

  rafId = requestAnimationFrame(animate)
}

function startLoop() {
  stopLoop()
  if (reduceMotion) return
  rafId = requestAnimationFrame(animate)
}
function stopLoop() {
  if (rafId !== null) {
    cancelAnimationFrame(rafId)
    rafId = null
  }
  lastTs = null
}

function onEnter() {
  if (effectiveHoverSpeed.value !== undefined) isHovered.value = true
}
function onLeave() {
  if (effectiveHoverSpeed.value !== undefined) isHovered.value = false
}

/* ---------------- 生命周期 ---------------- */
let ro = null
let onResizeFallback = null

onMounted(async () => {
  reduceMotion =
    typeof window !== 'undefined' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches

  await nextTick()
  updateDimensions()

  if (typeof ResizeObserver !== 'undefined') {
    ro = new ResizeObserver(() => updateDimensions())
    if (containerRef.value) ro.observe(containerRef.value)
    if (seqEl) ro.observe(seqEl)
  } else {
    onResizeFallback = () => updateDimensions()
    window.addEventListener('resize', onResizeFallback)
  }

  // 图片（商品封面）加载完成后宽度/高度才确定，需要重新测量
  const imgs = seqEl?.querySelectorAll?.('img') ?? []
  imgs.forEach((img) => {
    if (!img.complete) {
      img.addEventListener('load', updateDimensions, { once: true })
      img.addEventListener('error', updateDimensions, { once: true })
    }
  })

  startLoop()
})

watch(
  () => [props.items.length, props.gap, props.logoHeight, isVertical.value],
  async () => {
    await nextTick()
    updateDimensions()
  }
)

onBeforeUnmount(() => {
  stopLoop()
  ro?.disconnect()
  if (onResizeFallback) window.removeEventListener('resize', onResizeFallback)
})
</script>

<style scoped>
.logoloop {
  position: relative;
  overflow: hidden;
  --logoloop-gap: 32px;
  --logoloop-logoHeight: 28px;
  --logoloop-fadeColorAuto: #ffffff;
}

.logoloop--vertical {
  height: 100%;
  display: inline-block;
}

.logoloop--scale-hover {
  padding-top: calc(var(--logoloop-logoHeight) * 0.1);
  padding-bottom: calc(var(--logoloop-logoHeight) * 0.1);
}

.logoloop__track {
  display: flex;
  width: max-content;
  will-change: transform;
  user-select: none;
  position: relative;
  z-index: 0;
}

.logoloop--vertical .logoloop__track {
  flex-direction: column;
  height: max-content;
  width: 100%;
}

.logoloop__list {
  display: flex;
  align-items: center;
  margin: 0;
  padding: 0;
  list-style: none;
}

.logoloop--vertical .logoloop__list {
  flex-direction: column;
}

.logoloop__item {
  flex: 0 0 auto;
  margin-right: var(--logoloop-gap);
  font-size: var(--logoloop-logoHeight);
  line-height: 1;
}

.logoloop--vertical .logoloop__item {
  margin-right: 0;
  margin-bottom: var(--logoloop-gap);
}

.logoloop__item:last-child {
  margin-right: var(--logoloop-gap);
}

.logoloop--vertical .logoloop__item:last-child {
  margin-right: 0;
  margin-bottom: var(--logoloop-gap);
}

.logoloop__node {
  display: inline-flex;
  align-items: center;
}

.logoloop__item img {
  height: var(--logoloop-logoHeight);
  width: auto;
  display: block;
  object-fit: contain;
  image-rendering: -webkit-optimize-contrast;
  -webkit-user-drag: none;
  pointer-events: none;
  transition: transform 0.3s cubic-bezier(0.4, 0, 0.2, 1);
}

.logoloop--scale-hover .logoloop__item {
  overflow: visible;
}

.logoloop--scale-hover .logoloop__item:hover img,
.logoloop--scale-hover .logoloop__item:hover .logoloop__node {
  transform: scale(1.2);
  transform-origin: center center;
}

.logoloop--scale-hover .logoloop__node {
  transition: transform 0.3s cubic-bezier(0.4, 0, 0.2, 1);
}

.logoloop__link {
  display: inline-flex;
  align-items: center;
  text-decoration: none;
  border-radius: 4px;
  transition: opacity 0.2s ease;
}

.logoloop__link:hover {
  opacity: 0.8;
}

.logoloop__link:focus-visible {
  outline: 2px solid currentColor;
  outline-offset: 2px;
}

/* 边缘渐隐 */
.logoloop--fade::before,
.logoloop--fade::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  width: clamp(24px, 8%, 120px);
  pointer-events: none;
  z-index: 10;
}

.logoloop--fade::before {
  left: 0;
  background: linear-gradient(
    to right,
    var(--logoloop-fadeColor, var(--logoloop-fadeColorAuto)) 0%,
    rgba(0, 0, 0, 0) 100%
  );
}

.logoloop--fade::after {
  right: 0;
  background: linear-gradient(
    to left,
    var(--logoloop-fadeColor, var(--logoloop-fadeColorAuto)) 0%,
    rgba(0, 0, 0, 0) 100%
  );
}

.logoloop--vertical.logoloop--fade::before,
.logoloop--vertical.logoloop--fade::after {
  left: 0;
  right: 0;
  width: 100%;
  height: clamp(24px, 8%, 120px);
}

.logoloop--vertical.logoloop--fade::before {
  top: 0;
  bottom: auto;
  background: linear-gradient(
    to bottom,
    var(--logoloop-fadeColor, var(--logoloop-fadeColorAuto)) 0%,
    rgba(0, 0, 0, 0) 100%
  );
}

.logoloop--vertical.logoloop--fade::after {
  bottom: 0;
  top: auto;
  background: linear-gradient(
    to top,
    var(--logoloop-fadeColor, var(--logoloop-fadeColorAuto)) 0%,
    rgba(0, 0, 0, 0) 100%
  );
}

@media (prefers-reduced-motion: reduce) {
  .logoloop__track {
    transform: translate3d(0, 0, 0) !important;
  }
  .logoloop__item img,
  .logoloop__node {
    transition: none !important;
  }
}
</style>
