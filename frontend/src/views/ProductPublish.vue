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
      title="提交后商品进入「待审核」，审核通过前不会出现在公开市场"
      description="请如实填写商品信息与照片。平台会对商品内容进行审核，审核通过后其他同学才能搜索到它。"
    />

    <ProductForm @saved="handleSaved" />
  </el-card>
</template>

<script setup>
/**
 * 发布闲置页 —— P4。
 *
 * 实际表单在 ProductForm 组件里（与编辑页共用）。
 * P4 行为变化：提交后状态为「待审核」而不是草稿（P3 是草稿，本项目已按 P4 任务书调整）。
 */
import { ElMessage } from 'element-plus'
import { useRouter } from 'vue-router'
import ProductForm from '@/components/ProductForm.vue'

const router = useRouter()

function handleSaved() {
  ElMessage.success('商品已提交，正在等待平台审核')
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
