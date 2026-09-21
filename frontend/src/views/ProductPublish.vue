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
      title="商品保存为草稿后，将进入平台审核流程（本阶段暂未开启审核，P7/P8 上线）"
    />

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="100px"
      style="max-width: 640px"
      v-loading="submitting"
    >
      <el-form-item label="商品分类" prop="categoryId">
        <CategorySelect v-model="form.categoryId" />
      </el-form-item>

      <el-form-item label="商品名称" prop="title">
        <el-input v-model="form.title" maxlength="100" show-word-limit placeholder="例如：考研数学复习全书（几乎全新）" />
      </el-form-item>

      <el-form-item label="商品描述" prop="description">
        <el-input
          v-model="form.description"
          type="textarea"
          :rows="4"
          maxlength="2000"
          show-word-limit
          placeholder="购买渠道、使用时长、转让原因等"
        />
      </el-form-item>

      <el-form-item label="售价（元）" prop="price">
        <el-input-number v-model="form.price" :min="0" :precision="2" :step="1" style="width: 200px" />
      </el-form-item>

      <el-form-item label="原价（元）" prop="originalPrice">
        <el-input-number v-model="form.originalPrice" :min="0" :precision="2" :step="1" style="width: 200px" />
        <span class="form-tip">选填</span>
      </el-form-item>

      <el-form-item label="成色" prop="conditionLevel">
        <el-select v-model="form.conditionLevel" placeholder="请选择成色" style="width: 240px">
          <el-option
            v-for="(label, key) in PRODUCT_CONDITION_LABEL"
            :key="key"
            :label="label"
            :value="key"
          />
        </el-select>
      </el-form-item>

      <el-form-item label="交易方式" prop="tradeMethod">
        <el-radio-group v-model="form.tradeMethod">
          <el-radio v-for="(label, key) in TRADE_METHOD_LABEL" :key="key" :value="key">
            {{ label }}
          </el-radio>
        </el-radio-group>
      </el-form-item>

      <el-form-item v-if="form.tradeMethod === TRADE_METHOD.FACE_TO_FACE" label="交易地点" prop="tradeLocation">
        <el-input v-model="form.tradeLocation" maxlength="100" placeholder="例如：东区图书馆门口" />
      </el-form-item>

      <el-form-item>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">保存为草稿</el-button>
        <el-button @click="handleReset">重置</el-button>
      </el-form-item>
    </el-form>
  </el-card>
</template>

<script setup>
/**
 * 商品发布页 —— P3 骨架版。
 *
 * P3 范围：验证「发布商品时可选择分类」这一完成标准，字段走后端 ProductSaveRequest 校验。
 * P4 在此页扩展图片上传与相册；P7 在此页把「保存为草稿」改为「提交审核」。
 */
import { reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import CategorySelect from '@/components/CategorySelect.vue'
import { createProduct } from '@/api/product'
import { PRODUCT_CONDITION, PRODUCT_CONDITION_LABEL, TRADE_METHOD, TRADE_METHOD_LABEL } from '@/constants/enums'

const formRef = ref(null)
const submitting = ref(false)

const emptyForm = () => ({
  categoryId: null,
  title: '',
  description: '',
  price: null,
  originalPrice: null,
  conditionLevel: null,
  tradeMethod: TRADE_METHOD.FACE_TO_FACE,
  tradeLocation: ''
})

const form = reactive(emptyForm())

const rules = {
  categoryId: [{ required: true, message: '请选择商品分类', trigger: 'change' }],
  title: [
    { required: true, message: '请输入商品名称', trigger: 'blur' },
    { max: 100, message: '名称不能超过 100 个字符', trigger: 'blur' }
  ],
  price: [{ required: true, message: '请输入售价', trigger: 'blur' }],
  conditionLevel: [{ required: true, message: '请选择成色', trigger: 'change' }],
  tradeMethod: [{ required: true, message: '请选择交易方式', trigger: 'change' }]
}

function handleSubmit() {
  formRef.value.validate(async (valid) => {
    if (!valid) return
    submitting.value = true
    try {
      await createProduct({ ...form })
      ElMessage.success('商品已保存为草稿（审核流程将在后续阶段开启）')
      handleReset()
    } catch (e) {
      ElMessage.error(e.message)
    } finally {
      submitting.value = false
    }
  })
}

function handleReset() {
  formRef.value?.resetFields()
  Object.assign(form, emptyForm())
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

.form-tip {
  margin-left: 8px;
  font-size: 12px;
  color: #909399;
}
</style>
