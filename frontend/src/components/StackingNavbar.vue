<template>
  <div
    class="stacking-navbar"
    :class="{ 'is-expanded': expanded }"
    @mouseenter="onEnter"
    @mouseleave="onLeave"
    @focusin="expanded = true"
    @focusout="onLeave"
  >
    <router-link
      v-for="(item, i) in items"
      :key="item.to"
      :ref="(el) => setEl(el, i)"
      class="sn-item"
      :to="item.to"
      :style="itemStyle(i)"
    >
      {{ item.label }}
    </router-link>
  </div>
</template>

<script setup>
/**
 * StackingNavbar —— 堆叠式展开导航
 *
 * 来源：reactbits / 21st.dev 社区的 Stacking Navbar（React + framer-motion）。
 * 本项目为 Vue 3 + Element Plus，**不引入 framer-motion**（React 专用），
 * 这里做等价移植：
 *   - framer-motion 的 `type: 'spring'` → CSS `cubic-bezier(0.22, 1, 0.36, 1)`（回弹感近似）
 *   - `initial/animate x: -100 * index` → 逐项左移堆叠（按实测宽度计算，避免不同字数错位）
 *   - `delay: 0.1 * index` → `transition-delay: 0.1s * i`（依次错峰展开）
 *   - `zIndex: 100 - index` → 越靠前的项层级越高，堆叠时压在上面
 *
 * 行为：
 *   - 鼠标移入 / 键盘聚焦 → 展开；移出 → 收回
 *   - 触屏（hover: none）恒展开，避免点不到
 *   - 尊重 `prefers-reduced-motion`（关闭位移过渡）
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps({
  /** 导航项：[{ label: '首页', to: '/' }] */
  items: { type: Array, default: () => [] },
  /** 堆叠时每项露出的宽度（px） */
  visible: { type: Number, default: 18 }
})

const expanded = ref(false)
const itemEls = ref([])
/** 每项在「收起」状态下的 X 位移（px） */
const offsets = ref([])
let ro = null

/** 触屏设备没有 hover：始终展开，保证可点 */
const noHover = ref(false)

function setEl(el, i) {
  // router-link 的 ref 是组件实例，取其 $el 才是 <a>
  itemEls.value[i] = el?.$el ?? el ?? null
}

function measure() {
  const els = itemEls.value.filter(Boolean)
  const out = [0]
  for (let i = 1; i < els.length; i++) {
    const prevW = els[i - 1].offsetWidth || 0
    out[i] = out[i - 1] - Math.max(prevW - props.visible, 0)
  }
  offsets.value = out
}

function itemStyle(i) {
  const x = expanded.value ? 0 : offsets.value[i] ?? 0
  return {
    zIndex: 100 - i,
    transform: `translateX(${x}px)`,
    transitionDelay: `${(0.1 * i).toFixed(2)}s`
  }
}

function onEnter() {
  if (!noHover.value) expanded.value = true
}
function onLeave() {
  if (!noHover.value) expanded.value = false
}

let mq = null
function syncHoverCapability() {
  noHover.value = window.matchMedia('(hover: none)').matches
  if (noHover.value) expanded.value = true
}

onMounted(async () => {
  mq = window.matchMedia('(hover: none)')
  syncHoverCapability()
  mq.addEventListener?.('change', syncHoverCapability)

  await nextTick()
  measure()

  // 字体/文案变化导致宽度变化时重算
  if (typeof ResizeObserver !== 'undefined') {
    ro = new ResizeObserver(() => measure())
    itemEls.value.filter(Boolean).forEach((el) => ro.observe(el))
  }
})

watch(
  () => props.items.map((it) => it.label).join('|'),
  async () => {
    await nextTick()
    measure()
  }
)

onBeforeUnmount(() => {
  ro?.disconnect()
  mq?.removeEventListener?.('change', syncHoverCapability)
})

const count = computed(() => props.items.length)
</script>

<style scoped>
.stacking-navbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.sn-item {
  position: relative;
  display: inline-flex;
  align-items: center;
  padding: 8px 18px;
  border-radius: 999px;
  background: var(--cm-brand-soft);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
  font-size: var(--cm-text-sm);
  font-weight: 600;
  color: var(--cm-text);
  text-decoration: none;
  white-space: nowrap;
  will-change: transform;
  transition: transform 0.6s cubic-bezier(0.22, 1, 0.36, 1),
    background-color 0.3s ease, color 0.3s ease, box-shadow 0.3s ease;
}

.sn-item:hover {
  background: var(--cm-brand);
  color: #fff;
  box-shadow: var(--cm-shadow-brand);
}

.sn-item.router-link-active {
  background: var(--cm-brand);
  color: #fff;
}

/* 键盘可达性 */
.sn-item:focus-visible {
  outline: 2px solid var(--cm-brand-strong);
  outline-offset: 2px;
}

@media (prefers-reduced-motion: reduce) {
  .sn-item {
    transition: background-color 0.3s ease, color 0.3s ease;
    transform: none !important;
  }
}
</style>
