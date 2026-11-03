<template>
  <div class="text-three">
    <span class="tt-text">{{ displayText }}</span>
    <span v-if="caret" class="tt-caret" :class="{ 'is-idle': done }" aria-hidden="true" />
  </div>
</template>

<script setup>
/**
 * TextThree —— 打字机文字动画
 *
 * 来源：React 版 `text-three`（逐字符 setInterval + framer-motion 淡入）。
 * 本项目为 Vue 3，**不引入 framer-motion**，按同样逻辑移植：
 *   - 逐字符 `slice` 输出，默认 130ms/字；
 *   - 外层用 CSS 做 0.5s 淡入（对应 motion.div 的 opacity 动画）；
 *   - 结尾带光标，打完前常亮、打完后闪烁；
 *   - 尊重 `prefers-reduced-motion` 与 `startDelay`（入场后再开始打）。
 *
 * 用于首页展示平台名「换物局」。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps({
  text: { type: String, default: '换物局' },
  /** 每字符间隔（ms） */
  speed: { type: Number, default: 130 },
  /** 入场后延迟多久开始打（ms） */
  startDelay: { type: Number, default: 350 },
  /** 是否显示结尾光标 */
  caret: { type: Boolean, default: true }
})

const displayText = ref('')
const done = ref(false)
let timer = null
let starter = null

function start() {
  stop()
  done.value = false
  displayText.value = ''

  const reduce =
    typeof window !== 'undefined' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  if (reduce) {
    displayText.value = props.text
    done.value = true
    return
  }

  let i = 0
  starter = setTimeout(() => {
    timer = setInterval(() => {
      if (i <= props.text.length) {
        displayText.value = props.text.slice(0, i)
        i++
      } else {
        done.value = true
        stop()
      }
    }, props.speed)
  }, props.startDelay)
}

function stop() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
  if (starter) {
    clearTimeout(starter)
    starter = null
  }
}

onMounted(start)
onBeforeUnmount(stop)
watch(() => props.text, start)
</script>

<style scoped>
.text-three {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  animation: tt-fade-in 0.5s ease both;
}

.tt-text {
  font-weight: 800;
  letter-spacing: 0.14em;
  background: linear-gradient(120deg, var(--cm-brand), #fb7185);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}

.tt-caret {
  display: inline-block;
  width: 3px;
  height: 1em;
  margin-left: 6px;
  border-radius: 2px;
  background: var(--cm-brand);
  transform: translateY(2px);
}

.tt-caret.is-idle {
  animation: tt-blink 1s steps(2, start) infinite;
}

@keyframes tt-fade-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes tt-blink {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .text-three {
    animation: none;
  }
  .tt-caret.is-idle {
    animation: none;
  }
}
</style>
