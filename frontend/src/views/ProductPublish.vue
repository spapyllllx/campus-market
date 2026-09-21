<template>
  <el-card class="publish-card">
    <template #header>
      <span>发布闲置商品</span>
    </template>

    <el-alert
      type="info"
      show-icon
      :closable="false"
      class="audit-tip"
      title="提交后系统会立即审核商品内容，通过即自动上架"
      description="请如实填写商品信息与照片。审核通过的商品会立刻进入公开市场；未通过审核会给出原因，修改后可重新提交。"
    />

    <ProductForm @saved="handleSaved" />
  </el-card>
</template>

<script setup>
/**
 * 发布闲置页 —— P4 落地 · P7 更新。
 *
 * 实际表单在 ProductForm 组件里（与编辑页共用）。
 * P7 行为变化：提交后后端同一事务内完成同步审核并直接落终态 ——
 * 提示语用后端返回的 message 原文（随审核结论变化），前端只按结论选提示类型，不自拼文案。
 */
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import ProductForm from '@/components/ProductForm.vue'

const router = useRouter()

function handleSaved(saved) {
  const message = saved?.responseMessage || '商品已提交'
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

.audit-tip {
  margin-bottom: 16px;
}
</style>
