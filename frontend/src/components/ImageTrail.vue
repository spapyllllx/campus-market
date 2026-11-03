<template>
  <!-- 指针拖尾（reactbits 风）。
       关键修正：拖尾用的是「小装饰图」随光标流动，绝不是商品大图。
       仅装饰：pointer-events:none 不拦截任何点击/滚动；触屏与减弱动效下自动禁用。 -->
  <div ref="root" class="cm-trail" aria-hidden="true">
    <img
      v-for="g in ghosts"
      :key="g.id"
      class="cm-trail-img"
      :src="g.url"
      :style="{
        left: g.x + 'px',
        top: g.y + 'px',
        width: g.size + 'px',
        height: g.size + 'px',
        '--rot': g.rot + 'deg',
        '--dx': g.dx + 'px'
      }"
      alt=""
    />
  </div>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'

const props = defineProps({
  /** 拖尾图片池；默认使用内置装饰色块（非商品照片），可传入自定义小图数组 */
  images: { type: Array, default: () => [] },
  /** 同屏最大残影数 */
  max: { type: Number, default: 14 },
  /** 残影基准尺寸（px） */
  size: { type: Number, default: 60 },
  /** 生成节流（ms） */
  interval: { type: Number, default: 45 }
})

/**
 * 内置装饰小图：柔彩玻璃色块 + 简单几何。
 * reactbits 的 ImageTrail 本就是用一组小图随光标拖尾，
 * 这里用品牌色渐变生成，避免把商品大图塞进去（那会又大又丑）。
 */
function tile(c1, c2, kind) {
  const motif = {
    ring: '<circle cx="40" cy="40" r="20" fill="none" stroke="rgba(255,255,255,.9)" stroke-width="6"/>',
    dot: '<circle cx="40" cy="40" r="17" fill="rgba(255,255,255,.9)"/>',
    arc: '<path d="M22 58 A26 26 0 0 1 58 22" fill="none" stroke="rgba(255,255,255,.9)" stroke-width="7" stroke-linecap="round"/>',
    plus: '<g stroke="rgba(255,255,255,.92)" stroke-width="7" stroke-linecap="round"><line x1="40" y1="23" x2="40" y2="57"/><line x1="23" y1="40" x2="57" y2="40"/></g>',
    rect: '<rect x="25" y="25" width="30" height="30" rx="9" fill="rgba(255,255,255,.85)"/>'
  }[kind]
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 80 80">` +
    `<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1">` +
    `<stop offset="0" stop-color="${c1}"/><stop offset="1" stop-color="${c2}"/></linearGradient></defs>` +
    `<rect width="80" height="80" rx="22" fill="url(#g)"/>${motif}</svg>`
  return 'data:image/svg+xml,' + encodeURIComponent(svg)
}

const DECOR = [
  tile('#fda4af', '#e11d48', 'ring'),
  tile('#a5b4fc', '#6366f1', 'dot'),
  tile('#fcd34d', '#f59e0b', 'arc'),
  tile('#6ee7b7', '#10b981', 'plus'),
  tile('#f9a8d4', '#db2777', 'rect'),
  tile('#93c5fd', '#3b82f6', 'ring'),
  tile('#fdba74', '#ea580c', 'dot'),
  tile('#c4b5fd', '#7c3aed', 'arc')
]

const pool = () => (props.images && props.images.length ? props.images : DECOR)

const root = ref(null)
const ghosts = ref([])
let enabled = true
let last = 0
let seq = 0

function onMove(e) {
  if (!enabled) return
  const now = performance.now()
  if (now - last < props.interval) return
  last = now

  const rect = root.value?.getBoundingClientRect()
  if (!rect) return
  const x = e.clientX - rect.left
  const y = e.clientY - rect.top
  if (x < 0 || y < 0 || x > rect.width || y > rect.height) return

  const arr = pool()
  const url = arr[Math.floor(Math.random() * arr.length)]
  const id = ++seq
  const size = Math.round(props.size * (0.82 + Math.random() * 0.36))
  ghosts.value.push({
    id,
    x,
    y,
    url,
    size,
    rot: (Math.random() * 30 - 15).toFixed(1),
    dx: (Math.random() * 36 - 18).toFixed(1)
  })
  if (ghosts.value.length > props.max) {
    ghosts.value.splice(0, ghosts.value.length - props.max)
  }
  setTimeout(() => {
    const i = ghosts.value.findIndex((g) => g.id === id)
    if (i !== -1) ghosts.value.splice(i, 1)
  }, 750)
}

onMounted(() => {
  if (typeof window !== 'undefined' && window.matchMedia) {
    const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    const noHover = window.matchMedia('(hover: none)').matches
    if (reduce || noHover) enabled = false
  }
  window.addEventListener('mousemove', onMove, { passive: true })
})

onBeforeUnmount(() => window.removeEventListener('mousemove', onMove))
</script>

<style scoped>
.cm-trail {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  z-index: 3;
}

.cm-trail-img {
  position: absolute;
  object-fit: cover;
  border-radius: 16px;
  box-shadow: 0 8px 20px rgba(17, 24, 39, 0.18);
  opacity: 0;
  transform: translate(-50%, -50%) rotate(var(--rot));
  animation: cm-trail-pop 0.75s cubic-bezier(0.22, 1, 0.36, 1) forwards;
  will-change: transform, opacity;
}

@keyframes cm-trail-pop {
  0% {
    opacity: 0;
    transform: translate(-50%, -50%) rotate(var(--rot)) scale(0.6);
  }
  20% {
    opacity: 0.95;
  }
  100% {
    opacity: 0;
    transform: translate(calc(-50% + var(--dx)), calc(-50% - 30px)) rotate(var(--rot)) scale(1.05);
  }
}
</style>
