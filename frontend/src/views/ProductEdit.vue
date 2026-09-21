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
      title="修改后商品会重新进入「待审核」"
      description="为防止审核通过后再改动内容，编辑保存后需要再次通过审核才会重新上架。交易中或已售出的商品不可编辑。"
    />

    <ProductForm :product-id="productId" @saved="handleSaved" />
  </el-card>
</template>

<script setup>
/**
 * 编辑商品页 —— P4。
 *
 * 表单直接复用 ProductForm（传 productId 即进入编辑模式，挂载时自动回显）。
 * 页面本身只负责"提示重审规则"与"保存后跳回我的商品"。
 */
import { computed } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import ProductForm from '@/components/ProductForm.vue'

const route = useRoute()
const router = useRouter()

const productId = computed(() => route.params.id)

function handleSaved() {
  ElMessage.success('商品修改成功，已重新提交审核')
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
