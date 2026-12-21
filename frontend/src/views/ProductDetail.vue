<template>
  <div class="detail-page">
    <!-- 加载态 -->
    <el-skeleton v-if="loading" :rows="8" animated />

    <!-- 错误态：按「未登录（401）/ 无权（403）/ 已删除（410）」区分文案与出路，
         而不是三态共用一句兜底（P5 收尾登记、P6 顺手修） -->
    <el-card v-else-if="errorMsg" shadow="never" class="state-card">
      <el-empty :description="errorMsg">
        <el-button v-if="errorCode === 401" type="primary" @click="goLogin">去登录</el-button>
        <el-button :type="errorCode === 401 ? 'default' : 'primary'" @click="router.push('/')">
          返回商品广场
        </el-button>
        <el-button v-if="store.isLogin && errorCode === 401" @click="router.push('/products/my')">我的商品</el-button>
      </el-empty>
    </el-card>

    <template v-else-if="product">
      <el-breadcrumb class="crumb" separator="/">
        <el-breadcrumb-item :to="{ path: '/' }">{{ isWant ? '求购广场' : '商品广场' }}</el-breadcrumb-item>
        <el-breadcrumb-item>{{ product.categoryName || '未分类' }}</el-breadcrumb-item>
        <el-breadcrumb-item>{{ isWant ? '求购详情' : '商品详情' }}</el-breadcrumb-item>
      </el-breadcrumb>

      <!-- 非公开：只有本人与管理员能看到本页，必须明确告知"别人看不到" -->
      <el-alert
        v-if="!isPublic"
        class="banner"
        type="warning"
        show-icon
        :closable="false"
        :title="`该${thing}当前状态为「${product.statusLabel}」，尚未进入公开市场，仅你与管理员可见`"
      />
      <el-alert
        v-if="product.status === PRODUCT_STATUS.TRADING"
        class="banner"
        type="info"
        show-icon
        :closable="false"
        :title="`该${thing}正在交易中，暂时无法再次发起交易`"
      />
      <el-alert
        v-if="canSeeRejectReason"
        class="banner"
        type="error"
        show-icon
        :closable="false"
        :title="`审核未通过：${product.rejectReason}`"
      />

      <el-card shadow="never" class="main-card">
        <div class="main">
          <!-- 左：图片（求购帖允许无图，需要一句解释而不是一片灰） -->
          <div class="gallery">
            <div class="stage">
              <img v-if="activeImage" :src="activeImage" class="stage-img" :alt="product.title" />
              <div v-else class="stage-img stage-empty">
                {{ isWant ? '求购需求 · 发布者没有上传参考图' : '该商品暂无图片' }}
              </div>
            </div>
            <div v-if="imageUrls.length > 1" class="thumbs">
              <img
                v-for="(url, index) in imageUrls"
                :key="url"
                :src="url"
                class="thumb"
                :class="{ 'thumb-active': index === activeIndex }"
                :alt="`商品图 ${index + 1}`"
                @click="activeIndex = index"
              />
            </div>
          </div>

          <!-- 右：信息 -->
          <div class="info">
            <h1 class="title">{{ product.title }}</h1>

            <div class="price-row">
              <!-- 价格语义由后端下发：出售=售价，求购=期望价（不按类型在前端拼中文） -->
              <span v-if="isWant" class="price-label">{{ product.priceLabel || '期望价' }}</span>
              <span class="price">￥{{ formatAmount(product.price) }}</span>
              <span v-if="hasOriginalPrice" class="original">原价 ￥{{ formatAmount(product.originalPrice) }}</span>
            </div>

            <div class="tag-row">
              <el-tag v-if="isWant" type="success" effect="dark" size="small">求购需求</el-tag>
              <el-tag :type="statusTagType" effect="dark" size="small">{{ product.statusLabel }}</el-tag>
              <el-tag v-if="product.categoryName" size="small" type="info" effect="plain">
                {{ product.categoryName }}
              </el-tag>
              <el-tag v-if="product.conditionLabel" size="small" effect="plain">{{ product.conditionLabel }}</el-tag>
              <el-tag v-if="product.tradeMethodLabel" size="small" effect="plain">
                {{ product.tradeMethodLabel }}
              </el-tag>
            </div>

            <el-descriptions class="desc-table" :column="1" border size="small">
              <el-descriptions-item label="交易方式">
                {{ product.tradeMethodLabel || '-' }}
              </el-descriptions-item>
              <el-descriptions-item label="交易地点">
                {{ product.tradeLocation || '买卖双方自行约定' }}
              </el-descriptions-item>
              <el-descriptions-item label="发布时间">
                {{ product.createTime || '-' }}
              </el-descriptions-item>
              <el-descriptions-item label="浏览次数">
                {{ product.viewCount ?? 0 }} 次
              </el-descriptions-item>
              <el-descriptions-item label="收藏人数">
                {{ product.favoriteCount ?? 0 }} 人
              </el-descriptions-item>
            </el-descriptions>

            <!-- 发布者信息：交易对方是谁、信誉如何，是"要不要交易"的依据 -->
            <div class="seller">
              <div class="seller-main">
                <el-avatar :size="40">
                  {{ (product.sellerNickname || '同').slice(0, 1) }}
                </el-avatar>
                <div>
                  <div class="seller-name">{{ product.sellerNickname || '匿名同学' }}</div>
                  <div class="seller-sub">{{ product.publisherRoleLabel || '卖家' }}</div>
                </div>
              </div>
              <div class="credit">
                <div class="credit-label">信誉分</div>
                <div class="credit-value" :class="creditClass">{{ creditText }}</div>
              </div>
            </div>

            <!-- 操作区：P6 起「收藏商品」、P10 起「联系卖家」、P11 起「发起交易」全部接真实接口；
                 2026-11-19 起文案随类型变化（求购帖：联系需求方 / 我要供货，接口与状态机完全一致） -->
            <div class="actions">
              <template v-if="isOwner">
                <el-button type="primary" @click="router.push(`/products/${product.id}/edit`)">
                  编辑{{ isWant ? '需求' : '商品' }}
                </el-button>
                <el-button @click="router.push('/products/my')">我的{{ isWant ? '需求' : '商品' }}</el-button>
              </template>
              <template v-else>
                <el-button
                  :type="product.favorited ? 'warning' : 'default'"
                  :loading="favLoading"
                  @click="handleFavorite"
                >
                  {{ product.favorited ? '已收藏' : (isWant ? '收藏需求' : '收藏商品') }}
                </el-button>
                <span class="fav-count">{{ product.favoriteCount ?? 0 }} 人收藏</span>
                <el-button
                  :loading="contactLoading"
                  @click="handleContact"
                >
                  联系{{ product.publisherRoleLabel || '卖家' }}
                </el-button>
                <!-- P11：真实行为。不能点时给"为什么不能点"的可读原因，而不是假按钮 -->
                <el-tooltip v-if="!canStartTrade" :content="tradeDisabledReason" placement="top">
                  <span><el-button type="primary" disabled>{{ startTradeLabel }}</el-button></span>
                </el-tooltip>
                <el-button
                  v-else
                  type="primary"
                  :loading="tradeLoading"
                  @click="handleStartTrade"
                >
                  {{ startTradeLabel }}
                </el-button>
              </template>
            </div>
          </div>
        </div>

        <!-- P11：商品相关的那笔交易（买家看进度、卖家在此确认/开始/完成）。
             只在"我是这笔交易的参与方"时出现 —— 第三方拉不到自己的交易，卡片自然不渲染。 -->
        <TradeCard v-if="myTrade" :trade="myTrade" @changed="onTradeChanged" />

        <!-- P12：把「商品 → 沟通 → 交易 → 交易记录」串成一条可演示的线（参数 D）。
             刻意放在 .actions 之外的独立一行：操作区是"对这件商品做什么"，本链接是"去看我的交易列表"，
             两者语义不同，混在一起会让操作区越来越杂。
             未登录不展示 —— /trades 需要登录，给游客一个点了就被弹去登录页的链接反而更差。 -->
        <div v-if="store.isLogin" class="trade-record-link">
          <el-button link type="primary" size="small" @click="goTradeRecords">
            查看该商品的交易记录
          </el-button>
          <!-- 2026-11-18 举报功能：举报入口刻意做成低调的链接（不是主操作按钮）——
               举报是低频且需谨慎的动作，摆在"发起交易"旁边的按钮位上容易误点。
               自己的商品不显示（后端也会 403 拒绝举报自己）。 -->
          <template v-if="!isOwner">
            <span class="link-sep">|</span>
            <el-button link type="info" size="small" @click="openReport">举报该商品</el-button>
          </template>
        </div>

        <!-- 2026-11-18 举报功能：举报弹窗（选原因 + 补充说明）。
             提交后只落一条「待处理」记录，商品照旧在售 —— 弹窗里明确说明，
             避免用户以为点了就被下架。 -->
        <el-dialog v-model="reportVisible" title="举报该商品" width="520px" :close-on-click-modal="false">
          <div class="report-dialog">
            <el-alert
              type="info"
              :closable="false"
              show-icon
              title="举报将提交给管理员人工处理，核实成立后商品会被下架。请如实描述，勿滥用举报。"
            />
            <div class="report-label">举报原因</div>
            <el-select v-model="reportReason" placeholder="请选择举报原因" style="width: 100%">
              <el-option
                v-for="opt in REPORT_REASON_OPTIONS"
                :key="opt.value"
                :label="opt.label"
                :value="opt.value"
              />
            </el-select>
            <div class="report-label">补充说明（选填，≤500 字）</div>
            <el-input
              v-model="reportDesc"
              type="textarea"
              :rows="4"
              maxlength="500"
              show-word-limit
              placeholder="具体哪里有问题？例如：描述写「全新未拆」，实际有明显使用痕迹"
            />
          </div>
          <template #footer>
            <el-button @click="reportVisible = false">取消</el-button>
            <el-button
              type="danger"
              :loading="reportSubmitting"
              :disabled="!reportReason"
              @click="submitReport"
            >
              提交举报
            </el-button>
          </template>
        </el-dialog>

        <el-divider />

        <div class="section">
          <h3 class="section-title">{{ isWant ? '需求说明' : '商品描述' }}</h3>
          <p class="description">{{ product.description || (isWant ? '发布者没有填写需求说明' : '卖家没有填写商品描述') }}</p>
        </div>
      </el-card>
    </template>
  </div>
</template>

<script setup>
/**
 * 商品详情页 —— P5 建页 · P6 接管收藏按钮与失败态文案。
 *
 * 可见性由后端决定，前端只负责把结果如实呈现：
 *  - 在售 / 交易中：游客也能打开（公开市场"列表 → 详情"是主链路）；
 *  - 其余状态：仅本人与管理员，他人 403、游客 401。
 *
 * 【P6-A：失败态文案按后端状态码区分】
 * 401 / 403 / 410 的下一步动作完全不同（去登录 / 换一件看 / 这件没了），
 * 之前三态共用后端给的一句话，用户看不出该干什么。
 * 状态码由 request 拦截器挂在 Error 上（error.status），页面据此选文案与按钮。
 *
 * 【P6-B：收藏按钮】
 *  - 未登录点击 → 引导去登录，并带上 redirect 回到本页（不做静默失败）；
 *  - 已登录 → 真调接口收藏 / 取消收藏；接口返回**更新后的商品详情**，
 *    直接替换本地对象，收藏数与按钮态一次到位，不再多发一次详情请求；
 *  - 收藏数是"有多少人收藏"、按钮态是"我有没有收藏"，两者分开显示。
 *    卖家看到的是「编辑商品」而不是收藏按钮 —— 自己的商品本来就不能收藏（后端 409）。
 *
 * 展示规则遵守契约 8.3：状态、成色、交易方式一律用后端返回的中文文案
 * （statusLabel / conditionLabel / tradeMethodLabel），前端不自行翻译枚举。
 *
 * 「发布时间」取 createTime：本项目"发布即创建"，两者同义；
 * product.publish_time 是"进入公开市场的时间"，要到 P7 才会写入，故此处不展示。
 *
 * 「联系卖家」P10 起、 「发起交易」P11 起都是**真实行为**：
 * 前者按商品发起/获取会话并跳聊天页；后者先建会话再发起交易（见 handleStartTrade）。
 * 不能点的时候给的是"为什么不能点"的可读原因（状态未公开 / 已售出 / 已有未取消的交易），
 * 而不是一个点不动的假按钮。
 *
 * 【2026-11-19 求购/需求广场】本页同时承载「求购帖详情」：
 * 类型（productType）只影响**文案**（求购需求 / 期望价 / 需求方 / 我要供货），
 * 收藏、会话、交易、可见性判断全部与出售帖共用同一套代码与后端接口。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { getProductDetail } from '@/api/product'
import { addFavorite, removeFavorite } from '@/api/favorite'
import { startConversation } from '@/api/conversation'
import { createTrade, listTrades } from '@/api/trade'
import { REPORT_REASON_OPTIONS, createReport } from '@/api/report'
import { PRODUCT_STATUS, PRODUCT_TYPE, TRADE_STATUS } from '@/constants/enums'
import { useUserStore } from '@/stores/user'
import TradeCard from '@/components/TradeCard.vue'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const product = ref(null)
const loading = ref(false)
const errorMsg = ref('')
const errorCode = ref(0)
const activeIndex = ref(0)
const favLoading = ref(false)
const contactLoading = ref(false)
/** P11：我对这件商品的交易（后端按"我是买家或卖家"过滤，第三方恒为空） */
const myTrade = ref(null)
const tradeLoading = ref(false)

const imageUrls = computed(() => {
  const list = product.value?.images
  if (Array.isArray(list) && list.length) {
    return list.map((item) => item.url)
  }
  return product.value?.coverImage ? [product.value.coverImage] : []
})

const activeImage = computed(() => imageUrls.value[activeIndex.value] || '')

const isPublic = computed(() => {
  const status = product.value?.status
  return status === PRODUCT_STATUS.ON_SALE || status === PRODUCT_STATUS.TRADING
})

const isOwner = computed(() => Boolean(product.value) && store.userInfo?.id === product.value.userId)

/**
 * 是否求购需求帖（2026-11-19）。
 * 只影响文案：求购帖里"发起交易"其实是"我要供货"，发布者是"需求方"，
 * 但底层接口、状态机、并发控制与出售完全共用一套 —— 前端不做任何业务分支。
 */
const isWant = computed(() => product.value?.productType === PRODUCT_TYPE.WANT)
/** 中性名词，用在"该{thing}正在交易中"这类句子，避免求购帖被叫成"商品" */
const thing = computed(() => (isWant.value ? '需求' : '商品'))
const startTradeLabel = computed(() => (isWant.value ? '我要供货' : '发起交易'))

/** 拒绝原因只给本人与管理员看（它就是"为什么没通过"的说明，不该出现在公开页面） */
const canSeeRejectReason = computed(
  () => Boolean(product.value?.rejectReason) && (isOwner.value || store.isAdmin)
)

const hasOriginalPrice = computed(() => {
  const original = Number(product.value?.originalPrice)
  const price = Number(product.value?.price)
  return Number.isFinite(original) && original > 0 && original > price
})

const creditText = computed(() => {
  const score = product.value?.sellerCreditScore
  return score === null || score === undefined ? '-' : `${score} 分`
})

const creditClass = computed(() => {
  const score = product.value?.sellerCreditScore
  if (score === null || score === undefined) return ''
  if (score >= 90) return 'credit-good'
  if (score >= 70) return 'credit-mid'
  return 'credit-bad'
})

const statusTagType = computed(() => {
  switch (product.value?.status) {
    case PRODUCT_STATUS.ON_SALE:
      return 'success'
    case PRODUCT_STATUS.TRADING:
      return 'warning'
    case PRODUCT_STATUS.REJECTED:
      return 'danger'
    default:
      return 'info'
  }
})

/* ---------------- P11：交易相关 ---------------- */

/**
 * 我在这件商品上是否已有"未取消"的交易。
 *
 * 涵盖三种情况：进行中（待确认/已接受/交易中）、已完成、以及**已完成但本地商品状态还没刷新**的场景。
 * 只要不是「已取消」，就不该再让我发起第二笔：
 *  - 进行中 → 后端会以"已有 active 交易"409 拦下；
 *  - 已完成 → 商品已 SOLD，后端会以"非在售"409 拦下；
 *  - 已取消 → 商品回到在售，允许重新发起（所以要从"未取消"里排除）。
 *
 * 这里用 `status !== CANCELLED` 而不是自己列"进行中"清单，是为了避免与后端
 * `TradeStatus.isActive()` 两处维护、迟早漂移。
 */
const hasOpenTrade = computed(
  () => Boolean(myTrade.value) && myTrade.value.status !== TRADE_STATUS.CANCELLED
)

/**
 * 「发起交易」是否可点。
 * 规则：不是自己的商品 + 商品在售 + 我在这件商品上还没有未取消的交易。
 * （游客也保持可点 —— 点了先引导登录，与「收藏商品」「联系卖家」的姿态一致。）
 */
const canStartTrade = computed(
  () => !isOwner.value && product.value?.status === PRODUCT_STATUS.ON_SALE && !hasOpenTrade.value
)

/** 不能点的原因。要回答"为什么"，而不是只把按钮变灰（P6 失败态文案的同一原则）。 */
const tradeDisabledReason = computed(() => {
  if (hasOpenTrade.value) {
    return `你已对该${thing.value}发起过交易（${myTrade.value.statusLabel}），不能重复发起`
  }
  const status = product.value?.status
  if (status === PRODUCT_STATUS.TRADING) {
    return `该${thing.value}正在交易中，暂时无法再次发起交易`
  }
  if (status === PRODUCT_STATUS.SOLD) {
    return `该${thing.value}已成交，无法发起交易`
  }
  return `该${thing.value}当前状态为「${product.value?.statusLabel || status}」，无法发起交易`
})

function formatAmount(value) {
  const n = Number(value)
  if (!Number.isFinite(n)) return '-'
  return Number.isInteger(n) ? String(n) : n.toFixed(2)
}

async function load() {
  loading.value = true
  errorMsg.value = ''
  errorCode.value = 0
  product.value = null
  myTrade.value = null
  activeIndex.value = 0
  try {
    product.value = await getProductDetail(route.params.id)
    // 交易卡片是"参与方才看得到"的补充信息，失败不该影响商品详情本身
    await loadMyTrade()
  } catch (e) {
    errorCode.value = e.status || 0
    errorMsg.value = failureText(e)
  } finally {
    loading.value = false
  }
}

/**
 * 拉取"我在这件商品上的交易"（P11）。
 *
 * 为什么不给商品详情接口直接加字段：那会改动 P5 定稿的 `ProductVO` 结构，
 * 影响面超出交易模块；而这里用现成的 `GET /trades?productId=` 就够了。
 * 一件商品同时只有一笔**进行中**交易，但历史单可能有多笔（已取消/已完成），
 * 所以优先取"未取消"的那笔，全取消了才退回最新一条（让用户看到"上次被取消了"）。
 */
async function loadMyTrade() {
  myTrade.value = null
  if (!store.isLogin || !product.value?.id) return
  try {
    const page = await listTrades({ pageNum: 1, pageSize: 50, productId: product.value.id })
    const list = page.records || []
    myTrade.value = list.find((t) => t.status !== TRADE_STATUS.CANCELLED) || list[0] || null
  } catch {
    // 拉不到就当没有（例如游客、或接口异常）—— 不影响商品详情展示
    myTrade.value = null
  }
}

/**
 * 发起交易（P11 主入口）。
 *
 * 顺序很重要：**先 `startConversation(productId)` 拿到会话，再带 conversationId 发起交易**。
 * 后端要求交易必须挂在已存在的会话上（「商品 → 沟通 → 交易」是连贯链路），
 * 且会校验"当前用户是该会话的买家" —— 所以不先建会话就没有合法的 conversationId。
 * 会话接口是幂等的：同一买家对同一商品重复调用返回同一个会话。
 */
async function handleStartTrade() {
  if (!store.isLogin) {
    ElMessage.warning('请先登录后再发起交易')
    goLogin()
    return
  }
  tradeLoading.value = true
  try {
    const conv = await startConversation(product.value.id)
    const trade = await createTrade(conv.id, product.value.id)
    myTrade.value = trade
    // 提示语按交易里"对方"的角色名生成：出售=等待卖家确认，求购=等待需求方确认
    ElMessage.success(trade?.responseMessage
      || `交易已发起，等待${trade?.peerRoleLabel || '对方'}确认`)
  } catch (e) {
    // 409（商品已售出/已有进行中交易）、403（不是买家）、410（会话或商品没了）等
    ElMessage.error(e.message || '发起交易失败')
    // 失败后回读一次，避免页面停留在"看起来还能点"的旧状态
    await loadMyTrade()
  } finally {
    tradeLoading.value = false
  }
}

/**
 * 交易卡片里发生流转后（卖家确认 / 开始 / 完成 / 取消）：
 * 用后端返回的最新 VO 替换卡片内容，并试着重取商品详情。
 *
 * 为什么要重取商品：交易完成会让商品变 `SOLD`，卖家（商品所有者）能取到新状态。
 * 买家在商品变 `SOLD` 后取详情会拿到 403（`SOLD` 不属于公开可见状态，而 P11 不改 P5 的可见性规则），
 * 那种情况**保留本地已有数据**即可 —— 买家看交易卡片上的状态就足够了。
 */
async function onTradeChanged(latest) {
  if (latest) myTrade.value = latest
  try {
    product.value = await getProductDetail(route.params.id)
  } catch {
    // 保留本地数据（见方法注释：买家在商品售出后必然取不到详情）
  }
}

/**
 * 三种失败态各自的文案（P6 修 P5 遗留）。
 *
 * 文案要回答"我该怎么办"，而不只是"失败了"：
 *  - 401：没登录 / 令牌失效 → 「去登录」，登录后回到本页；
 *    非公开商品对游客也是 401，所以这句对"卖家登录后看自己的待审核商品"同样成立；
 *  - 403：登录了但不是你的商品 → 说明只有卖家与管理员能看，引导换一件；
 *  - 410 / 404：商品不存在或已被删除 → 不必再试。
 * 其余情况（网络异常等）沿用后端/axios 给的提示。
 */
function failureText(e) {
  const status = e?.status
  if (status === 401) {
    return '该商品尚未进入公开市场。如果你就是发布者，请先登录后查看'
  }
  if (status === 403) {
    return '该商品尚未进入公开市场，只有卖家本人与管理员可以查看'
  }
  if (status === 410 || status === 404) {
    return '商品不存在或已被删除'
  }
  return e?.message || '商品加载失败'
}

function goLogin() {
  router.push({ path: '/login', query: { redirect: route.fullPath } })
}

/** P12：跳到「我的交易」并按本商品收窄（列表页会读 ?productId= 作为筛选条件） */
function goTradeRecords() {
  router.push({ path: '/trades', query: { productId: String(product.value.id) } })
}

// ---------------- 2026-11-18 举报功能 ----------------
const reportVisible = ref(false)
const reportReason = ref('')
const reportDesc = ref('')
const reportSubmitting = ref(false)

function openReport() {
  if (!store.isLogin) {
    ElMessage.warning('请先登录后再举报')
    router.push({ path: '/login', query: { redirect: route.fullPath } })
    return
  }
  reportReason.value = ''
  reportDesc.value = ''
  reportVisible.value = true
}

async function submitReport() {
  if (!reportReason.value) {
    ElMessage.warning('请选择举报原因')
    return
  }
  reportSubmitting.value = true
  try {
    const result = await createReport(product.value.id, reportReason.value, reportDesc.value)
    // 提示语用后端 message 原文（「举报已提交，等待管理员处理」），前端不自行拼结论
    ElMessage.success(result?.responseMessage || '举报已提交，等待管理员处理')
    reportVisible.value = false
  } catch (e) {
    // 403（举报自己的商品）/ 409（重复举报）/ 410（商品没了）：直接展示后端文案
    ElMessage.error(e.message || '举报失败，请稍后重试')
  } finally {
    reportSubmitting.value = false
  }
}

/**
 * 联系卖家（P10）：未登录先引导登录；已登录则按商品发起/获取会话并跳到聊天页。
 * 后端会校验「非本人商品 + 商品处于公开状态」，自己商品或下架/待审商品会被 409 拦下
 * （详情页里 owner 看到的是「编辑商品」，所以正常路径不会触发）。
 */
async function handleContact() {
  if (!store.isLogin) {
    ElMessage.warning('请先登录后再联系卖家')
    goLogin()
    return
  }
  contactLoading.value = true
  try {
    const conv = await startConversation(product.value.id)
    router.push({ path: `/conversations/${conv.id}`, state: { conversation: conv } })
  } catch (e) {
    ElMessage.error(e.message || '发起会话失败')
  } finally {
    contactLoading.value = false
  }
}

/** 收藏 / 取消收藏：未登录先引导登录（带 redirect 回到本页），登录后走真实接口 */
async function handleFavorite() {
  if (!store.isLogin) {
    ElMessage.warning('请先登录后再收藏商品')
    goLogin()
    return
  }
  favLoading.value = true
  try {
    const updated = product.value.favorited
      ? await removeFavorite(product.value.id)
      : await addFavorite(product.value.id)
    // 接口返回的是更新后的完整详情：整对象替换，收藏数与按钮态一次到位
    product.value = updated
    ElMessage.success(updated.favorited ? '已加入收藏' : '已取消收藏')
  } catch (e) {
    // 409（商品已下架/售出、或自己的商品）等业务失败：直接展示后端文案
    ElMessage.error(e.message || '操作失败')
  } finally {
    favLoading.value = false
  }
}

watch(() => route.params.id, load, { immediate: true })

// 供页面标题使用（router.afterEach 只认 route.meta.title，这里补一层动态标题）
watch(product, (val) => {
  if (val?.title) {
    document.title = `${val.title} - 换物局`
  }
})
</script>

<style scoped>
.detail-page {
  max-width: var(--cm-container);
  margin: 0 auto;
}

.crumb {
  margin-bottom: 12px;
}

.banner {
  margin-bottom: 12px;
}

.state-card {
  padding: 24px 0;
}

/* el-card 默认 shadow=never（扁平），这里补圆角与轻投影，与全局卡片语言一致 */
.main-card {
  border-radius: var(--cm-radius-lg);
  box-shadow: var(--cm-shadow-sm);
}

.main {
  display: grid;
  grid-template-columns: 380px 1fr;
  gap: 28px;
}

@media (max-width: 900px) {
  .main {
    grid-template-columns: 1fr;
  }
}

.stage {
  width: 100%;
  aspect-ratio: 4 / 3;
  background: var(--cm-surface-2);
  border-radius: var(--cm-radius-md);
  overflow: hidden;
}

.stage-img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  display: block;
}

.stage-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  color: #c0c4cc;
  font-size: 13px;
}

.thumbs {
  display: flex;
  gap: 8px;
  margin-top: 10px;
  flex-wrap: wrap;
}

.thumb {
  width: 64px;
  height: 64px;
  object-fit: cover;
  border-radius: 4px;
  border: 2px solid transparent;
  cursor: pointer;
}

.thumb-active {
  border-color: var(--cm-brand);
}

.thumb:hover {
  border-color: var(--cm-brand);
}

.info {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.title {
  font-size: 20px;
  font-weight: 600;
  color: var(--cm-text);
  line-height: 1.4;
}

.price-row {
  display: flex;
  align-items: baseline;
  gap: 12px;
}

.price {
  font-size: 26px;
  font-weight: 700;
  color: var(--cm-brand);
}

/* 求购帖的价格语义标签（期望价），与金额同一行 */
.price-label {
  font-size: 12px;
  font-weight: 600;
  color: #12b76a;
  background: rgba(18, 183, 106, 0.1);
  border-radius: var(--cm-radius-pill);
  padding: 3px 9px;
  align-self: center;
}

.original {
  font-size: 13px;
  color: #a8abb2;
  text-decoration: line-through;
}

.tag-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.desc-table {
  margin-top: 4px;
}

.seller {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 14px;
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-md);
  background: var(--cm-surface-2);
}

.seller-main {
  display: flex;
  align-items: center;
  gap: 10px;
}

.seller-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--cm-text);
}

.seller-sub {
  font-size: 12px;
  color: #909399;
}

.credit {
  text-align: right;
}

.credit-label {
  font-size: 12px;
  color: #909399;
}

.credit-value {
  font-size: 18px;
  font-weight: 600;
  color: var(--cm-text);
}

.credit-good {
  color: #67c23a;
}

.credit-mid {
  color: #e6a23c;
}

.credit-bad {
  color: #f56c6c;
}

.actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.fav-count {
  font-size: 12px;
  color: #909399;
}

/* P12：交易记录入口 */
.trade-record-link {
  margin-top: 8px;
}

/* ---- 2026-11-18 举报功能 ---- */
.link-sep {
  margin: 0 6px;
  color: #dcdfe6;
}

.report-dialog {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.report-label {
  font-size: 14px;
  color: #606266;
}

.section-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--cm-text);
  margin-bottom: 10px;
}

.description {
  font-size: 14px;
  line-height: 1.8;
  color: var(--cm-text-2);
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
