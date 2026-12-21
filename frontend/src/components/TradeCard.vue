<template>
  <el-card shadow="never" class="trade-card">
    <template #header>
      <div class="trade-head">
        <span class="trade-title">交易单 {{ trade.tradeNo }}</span>
        <el-tag :type="statusTagType" size="small" effect="dark">{{ trade.statusLabel }}</el-tag>
      </div>
    </template>

    <el-descriptions class="trade-desc" :column="1" border size="small">
      <el-descriptions-item :label="trade.productType === 'WANT' ? '求购需求' : '商品'">
        {{ trade.productTitle || '-' }}
      </el-descriptions-item>
      <el-descriptions-item label="成交价">￥{{ formatAmount(trade.price) }}</el-descriptions-item>
      <!-- 2026-11-18 迭代十：支付信息（有支付动作才展示） -->
      <el-descriptions-item v-if="trade.payStatus && trade.payStatus !== 'UNPAID'" label="支付信息">
        {{ trade.payStatusLabel }}<template v-if="trade.payNo"> · 单号 {{ trade.payNo }}</template><template v-if="trade.payTime"> · {{ formatTime(trade.payTime) }}</template>
      </el-descriptions-item>
      <!-- 角色名由后端下发：出售=买家/卖家，求购=供货方/需求方（求购场景下"对方"可能是要货的人） -->
      <el-descriptions-item :label="peerRoleLabel">
        {{ trade.peerNickname || '匿名同学' }}
      </el-descriptions-item>
      <el-descriptions-item v-if="trade.remark" label="留言">{{ trade.remark }}</el-descriptions-item>
      <el-descriptions-item v-if="trade.cancelReason" label="取消原因">{{ trade.cancelReason }}</el-descriptions-item>
      <!-- 违约/售后申报信息行：取消违约（cancelType=BREACH）与售后申报（COMPLETED+breachBy）共用 -->
      <el-descriptions-item
        v-if="trade.cancelType === 'BREACH' || trade.breachBy"
        :label="trade.status === 'COMPLETED' ? '售后申报' : '违约申报'"
      >
        <el-tag type="danger" size="small" effect="plain">违约方：{{ trade.breachByLabel || '-' }}</el-tag>
        <span v-if="trade.breachReason" class="breach-reason">{{ trade.breachReason }}</span>
        <span class="breach-pending-tip">（{{ trade.status === 'COMPLETED' ? '售后申报，' : '' }}待管理员确认后扣信誉分）</span>
        <!-- 2026-11-20：申报后可追加证据（文字+截图），管理员在违约工作台查看 -->
        <el-button link type="primary" size="small" class="evidence-link" @click="openEvidence">
          补充证据
        </el-button>
      </el-descriptions-item>
      <el-descriptions-item label="最近更新">{{ lastTime }}</el-descriptions-item>
    </el-descriptions>

    <!-- 操作区：按钮只按后端给的 can* 显示，前端不自行判断状态机（接口契约 §8.10.4） -->
    <div class="trade-actions">
      <el-button
        v-if="trade.canAccept"
        type="primary"
        :loading="acting"
        @click="act('accept')"
      >
        确认交易
      </el-button>
      <!-- 2026-11-18 状态机简化：卖家确认后直接进入交易中；canComplete 仅买家（确认收货） -->
      <!-- 2026-11-18 迭代十：canComplete 前置 = 已支付；未支付时买家先看「模拟支付」 -->
      <el-button
        v-if="trade.canPay"
        type="success"
        :loading="acting"
        @click="openPay"
      >
        模拟支付 ¥{{ formatAmount(trade.price) }}
      </el-button>
      <el-button
        v-if="trade.canComplete"
        type="success"
        :loading="acting"
        @click="act('complete')"
      >
        确认收货
      </el-button>      <el-button
        v-if="trade.canCancel"
        :loading="acting"
        @click="act('cancel')"
      >
        取消交易
      </el-button>
      <!-- P13：去评价按钮只按后端 canReview 显示（交易 COMPLETED 且我尚未评过）； -->
      <!-- 2026-11-18 三次决策：canReview 后端已收成买家专属，卖家侧不出现此按钮 -->
      <el-button
        v-if="trade.canReview"
        type="warning"
        :loading="reviewing"
        @click="openReview"
      >
        去评价
      </el-button>
      <!-- 2026-11-18 新增：跳回与对方的会话（交易由会话发起，conversationId 由后端按三元组反查） -->
      <el-button
        v-if="trade.conversationId"
        @click="goConversation"
      >
        进入沟通
      </el-button>
      <!-- 2026-11-18 违约 L1：申报违约入口（按后端 canDeclareBreach = 卖家已确认的交易才可申报）。
           点它 = 取消交易 + 标记 BREACH，扣分由管理员在后台确认，前端不参与判定。 -->
      <el-button
        v-if="trade.canDeclareBreach"
        type="danger"
        plain
        :loading="breachSubmitting"
        @click="openBreach"
      >
        举报违约
      </el-button>
      <!-- 2026-11-19 售后申报入口：交易已完成（买家已支付并确认收货）后仍可申报违约。
           申报只落记录，不改交易状态/不动商品/不扣分，扣分由管理员在后台确认。 -->
      <el-button
        v-if="trade.canDeclareAfterSale"
        type="warning"
        plain
        :loading="afterSaleSubmitting"
        @click="openAfterSale"
      >
        申请售后
      </el-button>
      <span v-if="!hasAction" class="trade-hint">{{ hint }}</span>
    </div>

    <!-- 2026-11-18 违约 L1：举报违约弹窗。
         刻意做成"一步到位"：提交即取消交易（否则交易会卡在 TRADING 永远结束不了），
         扣分的判定权留给管理员，弹窗里明确告知这一点，避免用户以为点了就扣对方分。 -->
    <el-dialog v-model="breachVisible" title="举报违约" width="540px" :close-on-click-modal="false">
      <div class="breach-dialog">
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          title="提交后本笔交易将立即取消（商品回到在售），并由管理员确认是否构成违约。确认后违约方会被扣减信誉分。"
        />
        <div class="breach-label">谁是违约方？</div>
        <!-- 2026-11-19（spapy 反馈）：违约举报的对象不可能是自己 —— 后端同样拦（400），前端不提供选项 -->
        <el-radio-group v-model="breachParty">
          <el-radio :value="peerParty">对方（{{ peerPartyLabel }}）</el-radio>
        </el-radio-group>
        <div class="breach-label">情况说明（会展示给管理员作为判定依据）</div>
        <el-input
          v-model="breachReason"
          type="textarea"
          :rows="4"
          maxlength="255"
          show-word-limit
          placeholder="例如：卖家成交后反悔不发货 / 买家放鸽子未按约见面 / 到手后砍价 / 货不对板"
        />
      </div>
      <template #footer>
        <el-button @click="breachVisible = false">再想想</el-button>
        <el-button type="danger" :loading="breachSubmitting" @click="submitBreach">提交举报</el-button>
      </template>
    </el-dialog>

    <!-- 2026-11-19 售后申报弹窗：交易已完成后的违约入口。
         与取消违约的关键区别：提交后交易状态不变（已完成），商品也不回在售（已是 SOLD）。 -->
    <el-dialog v-model="afterSaleVisible" title="申请售后" width="540px" :close-on-click-modal="false">
      <div class="breach-dialog">
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          title="本笔交易已完成，售后申报不会改变交易状态。提交后由管理员确认是否构成违约，确认后违约方会被扣减信誉分。"
        />
        <div class="breach-label">谁是违约方？</div>
        <!-- 2026-11-19（spapy 反馈）：同上，售后申报只能指向对方 -->
        <el-radio-group v-model="afterSaleParty">
          <el-radio :value="peerParty">对方（{{ peerPartyLabel }}）</el-radio>
        </el-radio-group>
        <div class="breach-label">情况说明（会展示给管理员作为判定依据）</div>
        <el-input
          v-model="afterSaleReason"
          type="textarea"
          :rows="4"
          maxlength="255"
          show-word-limit
          placeholder="例如：收到的商品与描述严重不符 / 卖家虚假发货 / 买家到手后恶意砍价"
        />
      </div>
      <template #footer>
        <el-button @click="afterSaleVisible = false">再想想</el-button>
        <el-button type="warning" :loading="afterSaleSubmitting" @click="submitAfterSale">提交售后申报</el-button>
      </template>
    </el-dialog>

    <!-- 2026-11-20 证据补充弹窗：申报违约后追加文字 + 截图，管理员在违约工作台查看 -->
    <el-dialog v-model="evidenceVisible" title="补充证据" width="540px" :close-on-click-modal="false">
      <div class="breach-dialog">
        <el-alert
          type="info"
          :closable="false"
          show-icon
          title="补充的证据只有管理员能看到。请尽量上传聊天截图、物流记录等能说明情况的材料；每方最多 5 条。"
        />
        <div class="breach-label">证据说明（必填，≤500 字）</div>
        <el-input
          v-model="evidenceContent"
          type="textarea"
          :rows="4"
          maxlength="500"
          show-word-limit
          placeholder="例如：补充与对方的聊天记录说明 / 物流单号与签收情况 / 商品实拍对比"
        />
        <div class="breach-label">证据截图（选填，最多 3 张）</div>
        <ImageUploader v-model="evidenceImages" :limit="3" :cover-mode="false" :max-size-mb="5" />
      </div>
      <template #footer>
        <el-button @click="evidenceVisible = false">取消</el-button>
        <el-button type="primary" :loading="evidenceSubmitting" @click="submitEvidence">提交证据</el-button>
      </template>
    </el-dialog>

    <!-- 2026-11-18 迭代十：模拟支付弹窗（选渠道 → 模拟处理中动画 → 调后端拿支付单号；无真实资金流） -->
    <el-dialog v-model="payVisible" title="模拟支付" width="420px" :close-on-click-modal="false">
      <div class="pay-dialog">
        <div class="pay-amount">￥{{ formatAmount(trade.price) }}</div>
        <div class="pay-amount-tip">交易单 {{ trade.tradeNo }}</div>
        <div
          v-for="m in PAY_METHODS"
          :key="m.value"
          class="pay-method"
          :class="{ selected: payMethod === m.value }"
          @click="payMethod = m.value"
        >
          <span class="pay-method-icon" :style="{ background: m.color }">{{ m.icon }}</span>
          <span class="pay-method-name">{{ m.label }}</span>
          <span class="pay-method-check">{{ payMethod === m.value ? '●' : '' }}</span>
        </div>
        <div v-if="paying" class="pay-processing">
          <span class="pay-spinner"></span> 正在连接支付渠道，请稍候…
        </div>
      </div>
      <template #footer>
        <el-button @click="payVisible = false" :disabled="paying">取消</el-button>
        <el-button type="primary" :disabled="!payMethod" :loading="paying" @click="submitPay">
          确认支付
        </el-button>
      </template>
    </el-dialog>

    <!-- P13：评价弹窗（前端只传 tradeId + rating + content + images，reviewee 由后端从交易推导） -->
    <el-dialog v-model="reviewVisible" title="评价这次交易" width="520px" :close-on-click-modal="false">
      <div class="review-dialog">
        <div class="review-rate-label">这次交易体验如何？</div>
        <el-rate v-model="reviewRating" :max="5" show-score score-template="{value} 星" />
        <el-input
          v-model="reviewContent"
          type="textarea"
          :rows="4"
          maxlength="500"
          show-word-limit
          placeholder="说说这次交易的体验（选填，最多 500 字）"
        />
        <!-- 2026-11-18 迭代八：评价内容经后端自动审核过滤不良发言（辱骂/低俗/违规/导流），命中即拒 -->
        <div class="review-audit-tip">提交前会经自动审核，请勿发布辱骂、低俗、违规或含联系方式的内容</div>
        <!-- 2026-11-18 新增：评价晒图（选填，最多 3 张；URL 由通用上传接口先拿好，提交时只传 URL 数组） -->
        <div class="review-rate-label">晒图（选填，最多 3 张）</div>
        <ImageUploader v-model="reviewImages" :limit="3" :cover-mode="false" />
      </div>
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button type="primary" :disabled="reviewRating < 1" :loading="reviewing" @click="submitReview">
          提交评价
        </el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 交易卡片（P11 · 接口契约 §8.10）
 *
 * 商品详情页与聊天页共用它，避免两处各写一份状态展示与按钮逻辑
 * （P6 的教训：同一段判断写在两个页面，改一处忘一处）。
 *
 * 设计要点：
 *  - **只展示、只透传**：状态中文用后端给 statusLabel，可操作态用后端给 canAccept/canComplete/canCancel。
 *    前端**不自行翻译枚举、不自行判断"我现在能不能点"**（总指令第二十七条、第二十八条）。
 *  - 2026-11-18 状态机简化：卖家确认后直接进入交易中，原 canStart/「开始交易」已删；
 *    新增「进入沟通」按钮（按后端 conversationId 跳回会话，与「商品 → 沟通 → 交易」链路呼应）。
 *  - 2026-11-18 二次决策：完成 = 买家「确认收货」（后端 canComplete 仅买家）；
 *    评价弹窗支持晒图（选填 ≤3 张，ImageUploader 复用，cover-mode 关掉主图语义）。
 *  - 动作完成后把后端返回的最新 TradeVO 通过 `changed` 抛给父组件，由父组件决定刷新方式。
 *  - 失败时直接展示后端文案（403 / 409 / 410 的说明后端已经写好了）。
 *  - P13：另增「去评价」按钮（按后端 TradeVO.canReview）+ 评价弹窗，提交后同样 emit('changed')。
 */
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { acceptTrade, addEvidence, cancelTrade, completeTrade, declareAfterSale, payTrade, reportBreach } from '@/api/trade'
import { createReview } from '@/api/review'
import { TRADE_STATUS, TRADE_STATUS_LABEL, labelOf } from '@/constants/enums'
import ImageUploader from '@/components/ImageUploader.vue'

const props = defineProps({
  /** 后端返回的 TradeVO */
  trade: { type: Object, required: true }
})

const emit = defineEmits(['changed'])

const router = useRouter()
const acting = ref(false)

// P13：评价弹窗状态
const reviewVisible = ref(false)
const reviewRating = ref(0)
const reviewContent = ref('')
const reviewImages = ref([])
const reviewing = ref(false)

const isInitiator = computed(() => props.trade.role === 'initiated')

/**
 * 角色名：一律用后端下发的 myRoleLabel / peerRoleLabel。
 * 出售交易是"买家/卖家"，求购交易是"供货方/需求方" —— 前端不按类型自己拼中文
 * （字段名 buyer/seller 不变，只是语义随商品类型变化，见接口契约 §8.10.4）。
 */
const myRoleLabel = computed(() => props.trade.myRoleLabel || (isInitiator.value ? '买家' : '卖家'))
const peerRoleLabel = computed(() => props.trade.peerRoleLabel || (isInitiator.value ? '卖家' : '买家'))

// ---- 2026-11-19 售后申报（交易完成后）----
const afterSaleVisible = ref(false)
const afterSaleParty = ref('')
const afterSaleReason = ref('')
const afterSaleSubmitting = ref(false)

function openAfterSale() {
  // 2026-11-19（spapy 反馈）：违约申报只能指向对方（后端同样拦截），不再有"我自己"可切
  afterSaleParty.value = peerParty.value
  afterSaleReason.value = ''
  afterSaleVisible.value = true
}

async function submitAfterSale() {
  const reason = afterSaleReason.value.trim()
  if (!reason) {
    ElMessage.warning('请填写情况说明，管理员需要它作为判定依据')
    return
  }
  const who = `${peerPartyLabel.value}（对方）`
  const ok = await ElMessageBox.confirm(
    `将申报「${who}」售后违约。交易状态不会改变，提交后需管理员确认才会扣减信誉分，确定提交吗？`,
    '确认申请售后',
    { type: 'warning', confirmButtonText: '确定提交', cancelButtonText: '再想想' }
  ).then(() => true).catch(() => false)
  if (!ok) return

  afterSaleSubmitting.value = true
  try {
    const latest = await declareAfterSale(props.trade.id, afterSaleParty.value, reason)
    ElMessage.success(latest?.responseMessage || '售后申报已提交，等待管理员处理')
    afterSaleVisible.value = false
    emit('changed', latest)
  } catch (e) {
    // 409（已申报过/状态已变）、403（不是参与方）：直接展示后端文案
    ElMessage.error(e.message || '售后申报失败')
  } finally {
    afterSaleSubmitting.value = false
  }
}

// ---- 2026-11-20 违约/售后证据补充 ----
// 申报后追加证据（文字 + 截图 ≤3 张），管理员在违约工作台「证据」里看。
// 后端限制每人每交易最多 5 条；证据只是判定参考，不改交易状态、不动信誉分。
const evidenceVisible = ref(false)
const evidenceContent = ref('')
const evidenceImages = ref([])
const evidenceSubmitting = ref(false)

function openEvidence() {
  evidenceContent.value = ''
  evidenceImages.value = []
  evidenceVisible.value = true
}

async function submitEvidence() {
  const content = evidenceContent.value.trim()
  if (!content) {
    ElMessage.warning('请填写证据说明，管理员需要它作为判定依据')
    return
  }
  evidenceSubmitting.value = true
  try {
    await addEvidence(props.trade.id, content, evidenceImages.value)
    ElMessage.success('证据已提交，管理员将在违约处理时查看')
    evidenceVisible.value = false
  } catch (e) {
    // 409（未申报/超过 5 条）、403（非参与方）：直接展示后端文案
    ElMessage.error(e.message || '证据提交失败')
  } finally {
    evidenceSubmitting.value = false
  }
}

// ---- 2026-11-18 违约 L1：举报违约（申报）----
const breachVisible = ref(false)
const breachParty = ref('')
const breachReason = ref('')
const breachSubmitting = ref(false)

/** 我是买家（role=initiated）时，对方是卖家；反之对方是买家。违约方枚举与后端 BreachParty 对齐 */
const peerParty = computed(() => (isInitiator.value ? 'SELLER' : 'BUYER'))
/** 弹窗里的角色名走后端下发（求购场景显示"供货方/需求方"） */
const peerPartyLabel = computed(() => peerRoleLabel.value)
// 2026-11-19：申报方恒为本人、违约方恒为对方（requireNotSelfBreach），
// 不再需要"我自己"一侧的 myParty/myPartyLabel 变量。

function openBreach() {
  // 2026-11-19（spapy 反馈）：违约举报只能指向对方（后端同样拦截），不再有"我自己"可切
  breachParty.value = peerParty.value
  breachReason.value = ''
  breachVisible.value = true
}

async function submitBreach() {
  const reason = breachReason.value.trim()
  if (!reason) {
    ElMessage.warning('请填写情况说明，管理员需要它作为判定依据')
    return
  }
  const who = `${peerPartyLabel.value}（对方）`
  const ok = await ElMessageBox.confirm(
    `将举报「${who}」违约并取消本笔交易。提交后需管理员确认才会扣减信誉分，确定提交吗？`,
    '确认举报违约',
    { type: 'warning', confirmButtonText: '确定提交', cancelButtonText: '再想想' }
  ).then(() => true).catch(() => false)
  if (!ok) return

  breachSubmitting.value = true
  try {
    const latest = await reportBreach(props.trade.id, breachParty.value, reason)
    ElMessage.success(latest?.responseMessage || '违约已申报，等待管理员确认')
    breachVisible.value = false
    emit('changed', latest)
  } catch (e) {
    // 409（PENDING 不能申报 / 状态已变）、403（不是参与方）：直接展示后端文案
    ElMessage.error(e.message || '举报失败')
  } finally {
    breachSubmitting.value = false
  }
}

// ---- 2026-11-18 迭代十：模拟支付 ----
const PAY_METHODS = [
  { value: 'WECHAT', label: '微信支付', icon: '微', color: '#07c160' },
  { value: 'ALIPAY', label: '支付宝', icon: '支', color: '#1677ff' },
  { value: 'CAMPUS_CARD', label: '校园卡', icon: '校', color: '#f59e0b' }
]
const payVisible = ref(false)
const payMethod = ref('')
const paying = ref(false)

function openPay() {
  payMethod.value = ''
  payVisible.value = true
}

/** 模拟支付：先播 1.2s 处理动画再调后端（后端瞬时返回模拟支付单号） */
async function submitPay() {
  if (!payMethod.value) return
  paying.value = true
  try {
    await new Promise((r) => setTimeout(r, 1200))
    const latest = await payTrade(props.trade.id, payMethod.value)
    const label = PAY_METHODS.find((m) => m.value === payMethod.value)?.label || '支付渠道'
    ElMessage.success(`支付成功（${label}，单号 ${latest?.payNo || '-'}）`)
    payVisible.value = false
    emit('changed', latest)
  } catch (e) {
    ElMessage.error(e.message || '支付失败')
  } finally {
    paying.value = false
  }
}

const hasAction = computed(
  () => props.trade.canAccept || props.trade.canComplete || props.trade.canCancel
    || props.trade.canPay || props.trade.canReview || props.trade.canDeclareBreach
    || props.trade.canDeclareAfterSale
    || Boolean(props.trade.conversationId)
)

/** 无按钮时的说明文案：终态说清楚"结束了 / 评没评"，非终态说清楚"等谁" */
const hint = computed(() => {
  const status = props.trade.status
  const peer = peerRoleLabel.value
  if (status === TRADE_STATUS.COMPLETED) {
    // 评价入口只给一方（后端 canReview 按商品类型推导：出售=买家 / 求购=需求方）
    if (props.trade.canReview) return '交易已完成，去评价一下吧'
    const meReviewed = props.trade.reviewedByMe
    const peerReviewed = props.trade.reviewedByPeer
    if (meReviewed && peerReviewed) return '双方已评价'
    if (meReviewed) return `我已评价，等待${peer}评价`
    if (peerReviewed) return `${peer}已评价`
    return `交易已完成，等待${peer}评价`
  }
  if (status === TRADE_STATUS.CANCELLED) return '交易已取消'
  if (status === TRADE_STATUS.PENDING) return `等待${peer}确认`
  if (status === TRADE_STATUS.ACCEPTED) return `交易已确认，等待${peer}支付后收货`
  if (status === TRADE_STATUS.TRADING) {
    // 2026-11-18 迭代十：TRADING 阶段按支付状态分流文案（未付 → 等支付；已付 → 等收货）；
    // 2026-11-19：付款方/收货方按商品类型推导，文案里的角色名同样用后端下发的值
    if (props.trade.payStatus === 'UNPAID') {
      return props.trade.canPay ? '交易进行中，请先完成模拟支付' : `交易进行中，等待${peer}支付`
    }
    return props.trade.canComplete ? '交易进行中，确认收货后可去评价' : `交易进行中，等待${peer}确认收货`
  }
  return labelOf(TRADE_STATUS_LABEL, status)
})

const statusTagType = computed(() => {
  switch (props.trade.status) {
    case TRADE_STATUS.PENDING:
      return 'info'
    case TRADE_STATUS.ACCEPTED:
      return 'primary'
    case TRADE_STATUS.TRADING:
      return 'warning'
    case TRADE_STATUS.COMPLETED:
      return 'success'
    default:
      return 'info'
  }
})

const lastTime = computed(() => {
  const t = props.trade.completeTime || props.trade.cancelTime || props.trade.acceptTime || props.trade.createTime
  return formatTime(t)
})

function formatTime(value) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 16)
}

function formatAmount(value) {
  const n = Number(value)
  if (!Number.isFinite(n)) return '-'
  return Number.isInteger(n) ? String(n) : n.toFixed(2)
}

async function act(kind) {
  if (kind === 'cancel') {
    const ok = await ElMessageBox.confirm('取消后这笔交易将结束，确定取消吗？', '取消交易', {
      type: 'warning',
      confirmButtonText: '确定取消',
      cancelButtonText: '再想想'
    }).then(() => true).catch(() => false)
    if (!ok) return
  }
  acting.value = true
  try {
    let latest
    if (kind === 'accept') latest = await acceptTrade(props.trade.id)
    else if (kind === 'complete') latest = await completeTrade(props.trade.id)
    else latest = await cancelTrade(props.trade.id)
    ElMessage.success(latest?.responseMessage || '操作成功')
    emit('changed', latest)
  } catch (e) {
    // 403（不是你的交易 / 不是卖家）、409（状态已变、商品不可交易）等：直接展示后端文案
    ElMessage.error(e.message || '操作失败')
  } finally {
    acting.value = false
  }
}

// ---- 进入沟通：跳回这笔交易对应的会话（买卖双方共用同一条会话，后端按三元组反查） ----
function goConversation() {
  router.push(`/conversations/${props.trade.conversationId}`)
}

// ---- P13 评价 ----
function openReview() {
  reviewRating.value = 0
  reviewContent.value = ''
  reviewImages.value = []
  reviewVisible.value = true
}

async function submitReview() {
  if (reviewRating.value < 1) {
    ElMessage.warning('请先选择星级')
    return
  }
  reviewing.value = true
  try {
    const latest = await createReview(props.trade.id, reviewRating.value, reviewContent.value, reviewImages.value)
    ElMessage.success(latest?.responseMessage || '评价已提交')
    reviewVisible.value = false
    // 沿用既有事件名，让父页面（我的交易）刷新卡片上的 canReview / reviewedByMe 标记
    emit('changed', latest)
  } catch (e) {
    // 403（非参与方）/ 409（未完成或已评过）/ 410（交易不存在）等：直接展示后端文案
    ElMessage.error(e.message || '评价失败')
  } finally {
    reviewing.value = false
  }
}
</script>

<style scoped>
.trade-card {
  border-radius: 10px;
  margin-top: 16px;
}

.trade-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.trade-title {
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.trade-desc {
  margin-bottom: 12px;
}

.trade-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.trade-hint {
  font-size: 13px;
  color: #909399;
}

/* ---- 2026-11-18 违约 L1 ---- */
.breach-reason {
  margin-left: 8px;
  color: #606266;
}

.breach-pending-tip {
  margin-left: 6px;
  font-size: 12px;
  color: #e6a23c;
}

/* 2026-11-20：申报信息行内的「补充证据」链接，紧跟提示语之后 */
.evidence-link {
  margin-left: 8px;
  font-size: 12px;
}

.breach-dialog {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.breach-label {
  font-size: 14px;
  color: #606266;
}

.review-dialog {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.review-rate-label {
  font-size: 14px;
  color: #606266;
}

/* 2026-11-18 迭代八：自动审核提示（小号灰字，紧贴输入框下方） */
.review-audit-tip {
  font-size: 12px;
  color: #909399;
  line-height: 1.4;
}

/* ---- 2026-11-18 迭代十：模拟支付弹窗 ---- */
.pay-dialog {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.pay-amount {
  font-size: 30px;
  font-weight: 700;
  color: #303133;
  text-align: center;
}

.pay-amount-tip {
  font-size: 12px;
  color: #909399;
  text-align: center;
  margin-bottom: 6px;
}

.pay-method {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1.5px solid #e4e7ed;
  border-radius: 8px;
  cursor: pointer;
  transition: border-color 0.15s, background 0.15s;
}

.pay-method:hover {
  background: #f5f7fa;
}

.pay-method.selected {
  border-color: var(--el-color-primary, #409eff);
  background: var(--el-color-primary-light-9, #ecf5ff);
}

.pay-method-icon {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
}

.pay-method-name {
  flex: 1;
  font-size: 14px;
  color: #303133;
}

.pay-method-check {
  color: var(--el-color-primary, #409eff);
  font-size: 12px;
}

.pay-processing {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: #909399;
  justify-content: center;
  padding: 4px 0;
}

.pay-spinner {
  width: 14px;
  height: 14px;
  border: 2px solid #dcdfe6;
  border-top-color: var(--el-color-primary, #409eff);
  border-radius: 50%;
  animation: pay-spin 0.8s linear infinite;
}

@keyframes pay-spin {
  to { transform: rotate(360deg); }
}
</style>
