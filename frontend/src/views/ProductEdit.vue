<template>
  <el-card class="edit-card">
    <template #header>
      <div class="header-row">
        <span>编辑商品</span>
        <el-button link type="primary" @click="router.push('/products/my')">返回我的商品</el-button>
      </div>
    </template>

    <el-alert
      type="warning"
      show-icon
      :closable="false"
      class="audit-tip"
      title="修改保存后会立即重新审核商品内容"
      description="为防止审核通过后再改动内容，编辑保存后系统会重新审核：通过即自动重新上架，未通过会给出原因。交易中或已售出的商品不可编辑。"
    />

    <ProductForm :product-id="productId" @saved="handleSaved" />
  </el-card>
</template>

<script setup>
/**
 * 编辑商品页 —— P4 落地 · P7 更新。
 *
 * 表单直接复用 ProductForm（传 productId 即进入编辑模式，挂载时自动回显）。
 * 页面本身只负责"提示重审规则"与"保存后跳回我的商品"。
 * P7 行为变化：保存后后端同一事务内重跑审核并直接落终态 ——
 * 提示语用后端返回的 message 原文（随审核结论变化），前端只按结论选提示类型，不自拼文案。
 */
import { computed } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import ProductForm from '@/components/ProductForm.vue'

const route = useRoute()
const router = useRouter()

const productId = computed(() => route.params.id)

function handleSaved(saved) {
  const message = saved?.responseMessage || '商品已保存'
  if (saved?.status === 'REJECTED' || saved?.status === 'MANUAL_REVIEW') {
    ElMessage.warning(message)
  } else {
    ElMessage.success(message)
  }
  router.push('/products/my')
}
</script>

<style scoped>
.edit-card {
  max-width: 860px;
  margin: 0 auto;
}

.header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.audit-tip {
  margin-bottom: 16px;
}
</style>
