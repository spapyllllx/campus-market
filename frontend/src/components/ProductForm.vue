<template>
  <el-form
    ref="formRef"
    :model="form"
    :rules="rules"
    label-width="100px"
    style="max-width: 680px"
    v-loading="loading"
  >
    <el-form-item :label="isWant ? '求购配图' : '商品图片'" prop="images">
      <ImageUploader v-model="form.images" :limit="isWant ? 6 : 9" :max-size-mb="5" />
      <span v-if="isWant" class="form-tip block-tip">
        选填（0~6 张）。有参考图能更快匹配到愿意供货的同学；无图时列表会用占位图兜底。
      </span>
    </el-form-item>

    <el-form-item :label="isWant ? '求购分类' : '商品分类'" prop="categoryId">
      <CategorySelect v-model="form.categoryId" />
    </el-form-item>

    <el-form-item :label="isWant ? '求购物品' : '商品名称'" prop="title">
      <el-input
        v-model="form.title"
        maxlength="100"
        show-word-limit
        :placeholder="isWant ? '例如：求购一台 24 寸二手显示器' : '例如：考研数学复习全书（几乎全新）'"
      />
    </el-form-item>

    <el-form-item :label="isWant ? '需求说明' : '商品描述'" prop="description">
      <el-input
        v-model="form.description"
        type="textarea"
        :rows="4"
        maxlength="2000"
        show-word-limit
        :placeholder="isWant
          ? '想要的型号/规格、可接受的预算区间、希望的成色与交付方式等'
          : '购买渠道、使用时长、转让原因等'"
      />
    </el-form-item>

    <el-form-item :label="`${priceLabel}（元）`" prop="price">
      <el-input-number v-model="form.price" :min="0" :precision="2" :step="1" style="width: 200px" />
      <span v-if="isWant" class="form-tip">你愿意出的预算上限，供货方会看到这个价格</span>
    </el-form-item>

    <el-form-item v-if="!isWant" label="原价（元）" prop="originalPrice">
      <el-input-number v-model="form.originalPrice" :min="0" :precision="2" :step="1" style="width: 200px" />
      <span class="form-tip">选填</span>
    </el-form-item>

    <el-form-item :label="isWant ? '成色要求' : '成色'" prop="conditionLevel">
      <el-select v-model="form.conditionLevel" :placeholder="isWant ? '你希望收到的成色' : '请选择成色'" style="width: 240px">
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

    <el-form-item
      v-if="form.tradeMethod === TRADE_METHOD.FACE_TO_FACE"
      label="交易地点"
      prop="tradeLocation"
    >
      <el-input v-model="form.tradeLocation" maxlength="100" placeholder="例如：东区图书馆门口" />
    </el-form-item>

    <el-form-item>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">
        {{ isEdit ? '保存并重新提交审核' : (isWant ? '发布求购需求' : '提交审核') }}
      </el-button>
      <el-button v-if="isEdit" @click="reload">还原</el-button>
      <el-button v-else @click="handleReset">重置</el-button>
    </el-form-item>
  </el-form>
</template>

<script setup>
/**
 * 商品表单 —— 发布与编辑共用（P4）。
 *
 * 复用价值：两个页面的字段、校验规则、图片上传行为完全一致，
 * 差别只有"提交到哪个接口"与"是否先回显"。
 * 拆成组件可以避免两边字段/规则各改一份导致不一致。
 *
 * 传入 productId 即为编辑模式：挂载时拉详情回显，提交走 PUT。
 * P7 起：提交 / 保存后后端会同步审核并直接落终态，saved 参数携带
 * 审核后的状态与提示语（responseMessage），由父页面据此提示用户。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import CategorySelect from '@/components/CategorySelect.vue'
import ImageUploader from '@/components/ImageUploader.vue'
import { createProduct, getProductDetail, updateProduct } from '@/api/product'
import {
  PRICE_LABEL,
  PRODUCT_CONDITION,
  PRODUCT_CONDITION_LABEL,
  PRODUCT_TYPE,
  TRADE_METHOD,
  TRADE_METHOD_LABEL
} from '@/constants/enums'

const props = defineProps({
  /** 有值 = 编辑模式；null = 发布模式 */
  productId: { type: [Number, String], default: null },
  /**
   * 发布类型（发布模式下由父页面决定：出售 / 求购）。
   * 编辑模式下以商品实际类型为准（后端也不允许改类型，见 PUT /products/{id}）。
   */
  type: { type: String, default: PRODUCT_TYPE.SALE }
})

const emit = defineEmits(['saved'])

const formRef = ref(null)
const loading = ref(false)
const submitting = ref(false)

const isEdit = computed(() => props.productId !== null && props.productId !== undefined && props.productId !== '')

/** 是否求购：只影响文案、必填项（原价）与图片数量上限，字段与接口与出售完全一致 */
const isWant = computed(() => form.type === PRODUCT_TYPE.WANT)
const priceLabel = computed(() => PRICE_LABEL[form.type] || PRICE_LABEL.SALE)

const emptyForm = () => ({
  type: props.type || PRODUCT_TYPE.SALE,
  images: [],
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
  categoryId: [{ required: true, message: '请选择分类', trigger: 'change' }],
  title: [
    { required: true, message: '请输入名称', trigger: 'blur' },
    { max: 100, message: '名称不能超过 100 个字符', trigger: 'blur' }
  ],
  // price 为 null / undefined 时必填校验要能拦住（el-input-number 清空后是 undefined）
  price: [{ required: true, message: '请输入价格', trigger: 'blur' }],
  conditionLevel: [{ required: true, message: '请选择成色', trigger: 'change' }],
  tradeMethod: [{ required: true, message: '请选择交易方式', trigger: 'change' }]
}

// 发布页切换「出售 / 求购」时，表单不需要清空（用户已填的内容可复用），只切换文案与类型字段
watch(
  () => props.type,
  (val) => {
    if (isEdit.value) return
    form.type = val || PRODUCT_TYPE.SALE
    if (form.type === PRODUCT_TYPE.WANT) {
      // 求购不展示原价，避免把"原价"这个出售概念带到需求帖里
      form.originalPrice = null
    }
  }
)

onMounted(() => {
  if (isEdit.value) {
    reload()
  }
})

async function reload() {
  loading.value = true
  try {
    const detail = await getProductDetail(props.productId)
    Object.assign(form, {
      // 编辑时以库里的类型为准：类型不可改（后端 409 守着），这里只是回显
      type: detail.productType || PRODUCT_TYPE.SALE,
      images: (detail.images || []).map((item) => item.url),
      categoryId: detail.categoryId,
      title: detail.title,
      description: detail.description || '',
      price: detail.price,
      originalPrice: detail.originalPrice,
      conditionLevel: detail.conditionLevel,
      tradeMethod: detail.tradeMethod,
      tradeLocation: detail.tradeLocation || ''
    })
  } catch (e) {
    ElMessage.error(e.message || '信息加载失败')
  } finally {
    loading.value = false
  }
}

function handleSubmit() {
  formRef.value.validate(async (valid) => {
    if (!valid) return
    submitting.value = true
    try {
      const payload = {
        // 类型随表单提交：后端只在创建时采信；编辑时若与库里不一致会 409（前端不会给出改类型的入口）
        type: form.type,
        categoryId: form.categoryId,
        title: form.title,
        description: form.description,
        price: form.price,
        // 求购帖没有"原价"概念，一律不传，避免把出售语义带进需求帖
        originalPrice: isWant.value ? null : form.originalPrice,
        conditionLevel: form.conditionLevel,
        tradeMethod: form.tradeMethod,
        tradeLocation: form.tradeLocation,
        // 相册全量替换；主图由后端取第一张，无需单独传 coverImage（求购帖允许为空数组）
        images: form.images
      }
      const saved = isEdit.value
        ? await updateProduct(props.productId, payload)
        : await createProduct(payload)
      emit('saved', saved)
    } catch (e) {
      ElMessage.error(e.message || '提交失败')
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
.form-tip {
  margin-left: 8px;
  font-size: 12px;
  color: #909399;
}

/* 多行提示（图片选填说明）需要独占一行，不能挂在控件右侧 */
.block-tip {
  display: block;
  margin-left: 0;
  margin-top: 4px;
  line-height: 1.6;
}
</style>
