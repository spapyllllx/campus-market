<template>
  <div class="landing">
    <!-- ============ HERO ============ -->
    <section class="hero">
      <div class="hero-bg" aria-hidden="true">
        <span class="blob blob-1" />
        <span class="blob blob-2" />
        <span class="blob blob-3" />
      </div>

      <div class="hero-inner cm-container">
        <!-- 平台名打字动画（TextThree） -->
        <div class="hero-brandtype">
          <TextThree text="换物局" :speed="150" :start-delay="300" />
        </div>

        <span class="eyebrow">校园专属 · 闲置循环</span>
        <h1 class="hero-title">
          把闲置，变成<br />
          下一个<span class="hl">好物</span>
        </h1>
        <p class="hero-sub">
          换物局 —— 用 AI 智能审核守住品质，用信用体系建立信任，
          用平台内沟通完成交易。让同学之间的二手流转，更安全、更省心。
        </p>

        <form class="hero-search" @submit.prevent="goSearch">
          <svg class="search-ico" viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="11" cy="11" r="7" />
            <line x1="21" y1="21" x2="16.65" y2="16.65" />
          </svg>
          <input
            v-model="keyword"
            class="hero-input"
            type="text"
            placeholder="想找点什么？教材、单车、数码…"
            @keyup.enter="goSearch"
          />
          <button class="hero-search-btn" type="submit">搜索</button>
        </form>

        <div class="hero-actions">
          <el-button type="primary" size="large" round @click="goMarket">浏览全部闲置</el-button>
          <!-- 2026-11-19 求购/需求广场：需求驱动也是主链路，首页给一个直达入口 -->
          <el-button size="large" round @click="goWantMarket">我要求购</el-button>
          <el-button size="large" round @click="goPublish">
            {{ store.isLogin ? '发布我的闲置' : '登录后发布' }}
          </el-button>
          <!-- 2026-11-18 迭代十一：首页常驻「我的消息」入口，有未读时挂红点（计数来自 messageStore，
               与顶部导航头像徽标是同一份数字） -->
          <el-button v-if="store.isLogin" size="large" round class="hero-msg-btn" @click="goMessages">
            <span class="hero-msg-inner">
              我的消息
              <span v-if="messageStore.hasUnread" class="hero-msg-badge">{{ messageStore.unreadLabel }}</span>
            </span>
          </el-button>
        </div>

        <div class="hero-meta">
          <span><i class="dot" /> AI 智能审核</span>
          <span><i class="dot" /> 校园信用体系</span>
          <span><i class="dot" /> 平台内沟通</span>
        </div>
      </div>

      <!-- 指针拖尾：reactbits 风，使用内置装饰小图（非商品照片），仅装饰 -->
      <ImageTrail />
    </section>

    <!-- ============ 平台亮点 ============ -->
    <section class="section cm-container">
      <header class="section-head">
        <h2 class="section-title">为什么同学都在这交易</h2>
        <p class="section-sub">不是又一个二手群，而是一套为校园设计的交易闭环</p>
      </header>

      <div class="feature-grid">
        <article v-for="f in features" :key="f.title" class="feature-card">
          <span class="feature-ico" :style="{ background: f.bg }">{{ f.icon }}</span>
          <h3 class="feature-title">{{ f.title }}</h3>
<p class="feature-desc">{{ f.desc }}</p>
        </article>
      </div>
    </section>

    <!-- ============ 精选好物 ============ -->
    <section class="section section-alt">
      <div class="cm-container">
        <header class="section-head row">
          <div>
            <h2 class="section-title">精选好物</h2>
            <p class="section-sub">同学们正在出的闲置，看看有没有你需要的</p>
          </div>
          <el-button round @click="goMarket">查看全部 →</el-button>
        </header>

        <div v-if="featuredLoading" class="featured-row">
          <div v-for="n in 6" :key="n" class="sk-card">
            <div class="sk-cover" />
            <div class="sk-body">
              <div class="sk-line w-80" />
              <div class="sk-line w-40" />
            </div>
          </div>
        </div>

        <!-- 精选好物：无限循环滚动（LogoLoop），hover 暂停便于点击 -->
        <LogoLoop
          v-else-if="featured.length"
          :items="featured"
          :speed="60"
          :gap="20"
          :hover-speed="0"
          :logo-height="14"
          fade-out
          fade-out-color="#ffffff"
          aria-label="精选好物"
          class="featured-loop"
        >
          <template #default="{ item }">
            <div class="featured-item" @click="goDetail(item)">
              <ProductCard :product="item" />
            </div>
          </template>
        </LogoLoop>

        <el-empty v-else description="还没有在售商品，快来发布第一件吧" />
      </div>
    </section>

    <!-- ============ 交易流程 ============ -->
    <section class="section cm-container">
      <header class="section-head">
        <h2 class="section-title">四步，完成一次安心交易</h2>
        <p class="section-sub">从发布到评价，每一步都有平台护航</p>
      </header>

      <div class="steps">
        <div v-for="(s, i) in steps" :key="s.t" class="step">
          <span class="step-no">{{ i + 1 }}</span>
          <h3 class="step-t">{{ s.t }}</h3>
          <p class="step-d">{{ s.d }}</p>
        </div>
      </div>
    </section>

    <!-- ============ CTA ============ -->
    <section class="cta">
      <div class="cm-container cta-inner">
        <h2 class="cta-title">开学季，把闲置变成钱</h2>
        <p class="cta-sub">几张照片，一分钟发布，让好物找到下一个主人</p>
        <el-button type="primary" size="large" round @click="goPublish">立即发布闲置</el-button>
      </div>
    </section>

    <!-- ============ 简易页脚 ============ -->
    <footer class="footer">
      <div class="cm-container footer-inner">
        <span class="footer-brand">换物局</span>
        <span class="footer-note">为高校同学打造的闲置循环社区 · AI 智能审核 · 信用交易</span>
      </div>
    </footer>
  </div>
</template>

<script setup>
/**
 * 落地首页（UI  redesign）。
 * - Pinterest 风：大留白、暖色氛围、内容前置；
 * - 21st.dev 风：亮点卡 / 精选横向滚动 / 流程步骤的清晰层级与微交互；
 * - reactbits 风：hero 上的 ImageTrail 指针拖尾（精致版，自动降级）。
 * 纯展示 + 入口跳转，不引入新接口；精选好物复用 listPublicProducts。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import ProductCard from '@/components/ProductCard.vue'
import ImageTrail from '@/components/ImageTrail.vue'
import TextThree from '@/components/TextThree.vue'
import LogoLoop from '@/components/LogoLoop.vue'
import { listPublicProducts } from '@/api/product'
import { useUserStore } from '@/stores/user'
import { useMessageStore } from '@/stores/message'

const router = useRouter()
const store = useUserStore()
const messageStore = useMessageStore()

const keyword = ref('')
const featured = ref([])
const featuredLoading = ref(true)

const features = [
  { icon: '🤖', bg: 'var(--cm-brand-soft)', title: 'AI 智能审核', desc: '发布即自动识别违规与风险，商品更快通过、平台更干净。' },
  { icon: '🛡️', bg: '#e8f0ff', title: '校园信用体系', desc: '每笔交易双方互评，信誉分让靠谱的人被看见。' },
  { icon: '💬', bg: '#eafaf0', title: '平台内沟通', desc: '商品页一键联系卖家，消息与商品关联不丢失。' },
  { icon: '🔒', bg: '#fff3e6', title: '安全交易', desc: '状态机托住每笔交易，从确认到完成都有迹可循。' }
]

const steps = [
  { t: '发布商品', d: '拍照、填信息、提交，进入审核队列。' },
  { t: 'AI 审核', d: '智能识别风险，通过即上架公开池。' },
  { t: '沟通交易', d: '买家联系卖家、发起交易并确认。' },
  { t: '评价信誉', d: '完成后互评，信誉分随交易成长。' }
]

function goMarket() {
  router.push('/market')
}

/** 求购广场（同一页面的「求购」tab，用 query 表达，可分享可回退） */
function goWantMarket() {
  router.push({ path: '/market', query: { type: 'WANT' } })
}
function goSearch() {
  const kw = keyword.value.trim()
  router.push(kw ? { path: '/market', query: { keyword: kw } } : { path: '/market' })
}
function goPublish() {
  router.push(store.isLogin ? '/publish' : '/login')
}
/** 首页「我的消息」入口：未登录先去登录，登录后回到消息列表 */
function goMessages() {
  router.push(store.isLogin ? '/conversations' : '/login')
}
function goDetail(item) {
  router.push(`/products/${item.id}`)
}

onMounted(async () => {
  featuredLoading.value = true
  try {
    const page = await listPublicProducts({ pageNum: 1, pageSize: 10 })
    featured.value = (page?.records ?? []).filter((p) => p.coverImage)
  } catch (e) {
    featured.value = []
  } finally {
    featuredLoading.value = false
  }
})
</script>

<style scoped>
.landing {
  overflow-x: hidden;
}

/* ---------------- HERO ---------------- */
.hero {
  position: relative;
  overflow: hidden;
  padding: 96px 0 120px;
  background: linear-gradient(180deg, #fff 0%, var(--cm-bg) 100%);
}

.hero-bg {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
}

.blob {
  position: absolute;
  border-radius: 50%;
  filter: blur(60px);
  opacity: 0.5;
}

.blob-1 {
  width: 420px;
  height: 420px;
  top: -120px;
  right: -80px;
  background: radial-gradient(circle, rgba(212, 73, 94, 0.35), transparent 70%);
}

.blob-2 {
  width: 360px;
  height: 360px;
  bottom: -140px;
  left: -100px;
  background: radial-gradient(circle, rgba(99, 102, 241, 0.22), transparent 70%);
}

.blob-3 {
  width: 300px;
  height: 300px;
  top: 40px;
  left: 45%;
  background: radial-gradient(circle, rgba(251, 191, 36, 0.18), transparent 70%);
}

.hero-inner {
  position: relative;
  z-index: 2;
  text-align: center;
}

/* 平台名打字动画（TextThree） */
.hero-brandtype {
  font-size: 34px;
  line-height: 1.2;
  margin-bottom: 14px;
}

.eyebrow {
  display: inline-block;
  font-size: var(--cm-text-sm);
  font-weight: 600;
  letter-spacing: 1px;
  color: var(--cm-brand);
  background: var(--cm-brand-soft);
  padding: 6px 14px;
  border-radius: var(--cm-radius-pill);
  margin-bottom: 22px;
}

.hero-title {
  font-size: 56px;
  line-height: 1.12;
  font-weight: 800;
  letter-spacing: -1px;
  color: var(--cm-text);
}

.hero-title .hl {
  background: linear-gradient(120deg, var(--cm-brand), #fb7185);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}

.hero-sub {
  max-width: 620px;
  margin: 22px auto 0;
  font-size: var(--cm-text-md);
  line-height: 1.8;
  color: var(--cm-text-2);
}

.hero-search {
  display: flex;
  align-items: center;
  gap: 10px;
  max-width: 560px;
  margin: 34px auto 0;
  padding: 8px 8px 8px 18px;
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-pill);
  box-shadow: var(--cm-shadow-md);
}

.search-ico {
  width: 20px;
  height: 20px;
  flex: none;
  fill: none;
  stroke: var(--cm-text-3);
  stroke-width: 2;
  stroke-linecap: round;
}

.hero-input {
  flex: 1;
  border: none;
  outline: none;
  background: transparent;
  font-size: var(--cm-text-md);
  color: var(--cm-text);
  font-family: inherit;
}

.hero-input::placeholder {
  color: var(--cm-text-3);
}

.hero-search-btn {
  flex: none;
  border: none;
  cursor: pointer;
  height: 44px;
  padding: 0 26px;
  border-radius: var(--cm-radius-pill);
  background: var(--cm-brand);
  color: #fff;
  font-size: var(--cm-text-md);
  font-weight: 600;
  font-family: inherit;
  transition: background var(--cm-duration) var(--cm-ease),
    transform var(--cm-duration) var(--cm-ease);
}

.hero-search-btn:hover {
  background: var(--cm-brand-strong);
}

.hero-search-btn:active {
  transform: scale(0.97);
}

.hero-actions {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 14px;
  margin-top: 28px;
}

/* 2026-11-18 迭代十一：首页「我的消息」入口与未读红点徽标 */
.hero-msg-inner {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.hero-msg-badge {
  display: inline-block;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 9px;
  background: #ef4444;
  color: #fff;
  font-size: 11px;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
  box-sizing: border-box;
}

.hero-meta {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 22px;
  margin-top: 30px;
  font-size: var(--cm-text-sm);
  color: var(--cm-text-2);
}

.hero-meta span {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--cm-brand);
}

/* ---------------- 通用 section ---------------- */
.section {
  padding: 72px 20px;
}

.section-alt {
  background: var(--cm-surface);
  border-top: 1px solid var(--cm-border);
  border-bottom: 1px solid var(--cm-border);
}

.section-head {
  text-align: center;
  margin-bottom: 40px;
}

.section-head.row {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  text-align: left;
  margin-bottom: 28px;
}

.section-title {
  font-size: var(--cm-text-2xl);
  font-weight: 800;
  letter-spacing: -0.4px;
  color: var(--cm-text);
}

.section-sub {
  margin-top: 10px;
  font-size: var(--cm-text-md);
  color: var(--cm-text-3);
}

/* ---------------- 亮点卡 ---------------- */
.feature-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 20px;
}

.feature-card {
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-lg);
  padding: 26px 22px;
  box-shadow: var(--cm-shadow-sm);
  transition: transform var(--cm-duration) var(--cm-ease),
    box-shadow var(--cm-duration) var(--cm-ease),
    border-color var(--cm-duration) var(--cm-ease);
}

.feature-card:hover {
  transform: translateY(-4px);
  box-shadow: var(--cm-shadow-lg);
  border-color: var(--cm-brand-soft);
}

.feature-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  border-radius: 14px;
  font-size: 24px;
  margin-bottom: 16px;
}

.feature-title {
  font-size: var(--cm-text-lg);
  font-weight: 700;
  color: var(--cm-text);
  margin-bottom: 8px;
}

.feature-desc {
  font-size: var(--cm-text-sm);
  line-height: 1.7;
  color: var(--cm-text-2);
}

/* ---------------- 精选好物 ---------------- */
/* 无限循环滚动容器（LogoLoop）：留出上下余量，避免卡片 hover 上浮被裁切 */
.featured-loop {
  padding: 10px 0;
}

/* 循环项里渲染的是商品卡，字号不应被 logoHeight 放大 */
.featured-loop :deep(.logoloop__item) {
  font-size: 14px;
}

.featured-row {
  display: flex;
  gap: 20px;
  overflow-x: auto;
  padding: 4px 2px 18px;
  scroll-snap-type: x proximity;
  scrollbar-width: thin;
}

.featured-row::-webkit-scrollbar {
  height: 8px;
}

.featured-row::-webkit-scrollbar-thumb {
  background: var(--cm-border-strong);
  border-radius: 999px;
}

.featured-item {
  flex: none;
  width: 240px;
  cursor: pointer;
  transition: transform var(--cm-duration) var(--cm-ease);
}

.featured-item:hover {
  transform: translateY(-4px);
}

/* ---------------- 流程 ---------------- */
.steps {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 20px;
}

.step {
  position: relative;
  padding: 28px 22px;
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-lg);
  box-shadow: var(--cm-shadow-sm);
}

.step-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: var(--cm-brand);
  color: #fff;
  font-weight: 700;
  margin-bottom: 14px;
}

.step-t {
  font-size: var(--cm-text-md);
  font-weight: 700;
  color: var(--cm-text);
  margin-bottom: 6px;
}

.step-d {
  font-size: var(--cm-text-sm);
  line-height: 1.7;
  color: var(--cm-text-2);
}

/* ---------------- CTA ---------------- */
.cta {
  padding: 80px 20px;
  background: linear-gradient(120deg, var(--cm-brand), #fb7185);
}

.cta-inner {
  text-align: center;
  color: #fff;
}

.cta-title {
  font-size: var(--cm-text-2xl);
  font-weight: 800;
  letter-spacing: -0.4px;
}

.cta-sub {
  margin: 14px 0 28px;
  font-size: var(--cm-text-md);
  opacity: 0.92;
}

.cta :deep(.el-button--primary) {
  background: #fff;
  color: var(--cm-brand-strong);
  border-color: #fff;
  font-weight: 700;
}

.cta :deep(.el-button--primary:hover) {
  background: #fff;
  color: var(--cm-brand);
}

/* ---------------- 页脚 ---------------- */
.footer {
  padding: 32px 20px;
  background: var(--cm-text);
}

.footer-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  color: rgba(255, 255, 255, 0.78);
  font-size: var(--cm-text-sm);
}

.footer-brand {
  font-weight: 700;
  color: #fff;
}

/* ---------------- 骨架 ---------------- */
.sk-card {
  flex: none;
  width: 240px;
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-md);
  overflow: hidden;
}

.sk-cover {
  width: 100%;
  aspect-ratio: 4 / 3;
  background: var(--cm-surface-2);
}

.sk-body {
  padding: 12px 14px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.sk-line {
  height: 12px;
  border-radius: 6px;
  background: linear-gradient(90deg, var(--cm-surface-2) 25%, #ededf0 37%, var(--cm-surface-2) 63%);
  background-size: 400% 100%;
  animation: cm-shimmer 1.4s ease infinite;
}

.sk-line.w-80 {
  width: 80%;
}

.sk-line.w-40 {
  width: 40%;
  height: 16px;
}

@keyframes cm-shimmer {
  0% {
    background-position: 100% 0;
  }
  100% {
    background-position: 0 0;
  }
}

/* ---------------- 响应式 ---------------- */
@media (max-width: 980px) {
  .feature-grid,
  .steps {
    grid-template-columns: repeat(2, 1fr);
  }
  .hero-title {
    font-size: 42px;
  }
  .hero-brandtype {
    font-size: 28px;
  }
}

@media (max-width: 560px) {
  .feature-grid,
  .steps {
    grid-template-columns: 1fr;
  }
  .hero-title {
    font-size: 34px;
  }
  .hero-brandtype {
    font-size: 24px;
  }
  .hero {
    padding: 64px 0 80px;
  }
}
</style>
