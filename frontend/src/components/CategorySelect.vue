<template>
  <el-cascader
    v-model="innerValue"
    :options="options"
    :props="cascaderProps"
    :loading="loading"
    :placeholder="placeholder"
    clearable
    style="width: 100%"
    @change="handleChange"
  />
</template>

<script setup>
/**
 * 分类选择器 —— P3 全局复用组件（发布商品、商品编辑、后续市场筛选共用）。
 *
 * - 数据源：公开分类树 /categories/tree（只含启用分类，停用分类天然不可选）；
 * - 两级结构，checkStrictly 允许只选一级（兼容尚无子分类的一级分类）；
 * - emitPath: false → v-model 直接就是 categoryId（数字），父组件无需再从路径数组里取。
 */
import { onMounted, ref, watch } from 'vue'
import { getCategoryTree } from '@/api/category'

const props = defineProps({
  modelValue: { type: [Number, String], default: null },
  placeholder: { type: String, default: '请选择商品分类' }
})

const emit = defineEmits(['update:modelValue', 'change'])

const options = ref([])
const loading = ref(false)
const innerValue = ref(props.modelValue)

const cascaderProps = {
  value: 'id',
  label: 'name',
  children: 'children',
  checkStrictly: true,
  emitPath: false,
  // 父级分类也可以被选中（没有子分类的一级分类必须可选）
  expandTrigger: 'hover'
}

// 外部值变化（如表单回显）→ 同步到级联框
watch(
  () => props.modelValue,
  (val) => {
    innerValue.value = val
  }
)

async function loadTree() {
  loading.value = true
  try {
    options.value = await getCategoryTree()
  } catch (e) {
    // 让调用页处理错误提示，这里只保证组件不崩
    options.value = []
    console.error('[CategorySelect] 分类树加载失败', e)
  } finally {
    loading.value = false
  }
}

function handleChange(value) {
  emit('update:modelValue', value ?? null)
  // 转发给父组件，便于「选完分类立即触发筛选」
  emit('change', value ?? null)
}

onMounted(loadTree)
</script>
