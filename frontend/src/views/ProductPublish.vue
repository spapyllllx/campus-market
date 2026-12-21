<template>
  <el-card class="publish-card">
    <template #header>
      <div class="publish-head">
        <span>{{ isWant ? '发布求购需求' : '发布闲置商品' }}</span>

        <!-- 2026-11-19 求购/需求广场：出售与求购共用同一张表单与同一套审核，
             差别只在类型、文案与"价格语义"。切换不丢已填内容，用户不必重填。 -->
        <el-radio-group v-model="mode" size="small">
          <el-radio-button :value="PRODUCT_TYPE.SALE">我要出售</el-radio-button>
          <el-radio-button :value="PRODUCT_TYPE.WANT">我要求购</el-radio-button>
        </el-radio-group>
      </div>
    </template>

    <el-alert
      type="info"
      show-icon
      :closable="false"
      class="audit-tip"
      :title="isWant
        ? '求购需求提交后会立即审核，通过即进入「求购广场」'
        : '提交后系统会立即审核商品内容，通过即自动上架'"
      :description="isWant
        ? '写清楚你想要的物品、预算与成色要求，供货方看到后会主动联系你；图片是可选项。'
        : '请如实填写商品信息与照片。审核通过的商品会立刻进入公开市场；未通过审核会给出原因，修改后可重新提交。'"
    />

    <ProductForm :type="mode" @saved="handleSaved" />
  </el-card>
</template>

<script setup>
/**
 * 发布页 —— P4 落地 · P7 更新 · 2026-11-19 增加「求购需求」模式。
 *
 * 实际表单在 ProductForm 组件里（与编辑页共用）。
 * P7 行为：提交后后端同一事务内完成同步审核并直接落终态 ——
 * 提示语用后端返回的 message 原文（随审核结论与类型变化），前端只按结论选提示类型，不自拼文案。
 *
 * 求购模式（本次新增）：
 *  - 同一个 POST /products，只多一个 type=WANT；
 *  - 图片选填（0~6 张），价格语义变成"期望价/预算"（由表单文案区分）；
 *  - 审核通过后同样落 ON_SALE，但出现在广场的「求购」tab，而不是「出售」tab。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import ProductForm from '@/components/ProductForm.vue'
import { PRODUCT_TYPE } from '@/constants/enums'

const route = useRoute()
const router = useRouter()

/** 支持 /publish?type=WANT 直接进求购模式（首页/广场的"我也要求购"按钮用它） */
const mode = ref(route.query.type === PRODUCT_TYPE.WANT ? PRODUCT_TYPE.WANT : PRODUCT_TYPE.SALE)
const isWant = computed(() => mode.value === PRODUCT_TYPE.WANT)

// 把模式同步回地址栏：刷新后仍是同一个模式，也可以把链接发给同学
watch(mode, (val) => {
  const query = val === PRODUCT_TYPE.WANT ? { type: PRODUCT_TYPE.WANT } : {}
  router.replace({ path: '/publish', query })
})

function handleSaved(saved) {
  const message = saved?.responseMessage || '已提交'
  if (saved?.status === 'REJECTED') {
    ElMessage.warning(message)
  } else if (saved?.status === 'MANUAL_REVIEW') {
    ElMessage.warning(message)
  } else {
    ElMessage.success(message)
  }
  router.push('/products/my')
}
</script>

<style scoped>
.publish-card {
  max-width: 860px;
  margin: 0 auto;
}

.publish-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.audit-tip {
  margin-bottom: 16px;
}
</style>
