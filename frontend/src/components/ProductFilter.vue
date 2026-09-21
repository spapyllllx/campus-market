<template>
  <div class="filter-bar">
    <el-form :inline="true" class="filter-form" @submit.prevent>
      <el-form-item label="关键词">
        <el-input
          v-model="form.keyword"
          placeholder="搜索商品名称或描述"
          clearable
          style="width: 200px"
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        />
      </el-form-item>

      <el-form-item label="分类">
        <div style="width: 190px">
          <CategorySelect v-model="form.categoryId" placeholder="全部分类" />
        </div>
      </el-form-item>

      <el-form-item label="价格">
        <el-input-number
          v-model="form.minPrice"
          :min="0"
          :precision="2"
          :controls="false"
          placeholder="最低价"
          style="width: 100px"
        />
        <span class="price-sep">—</span>
        <el-input-number
          v-model="form.maxPrice"
          :min="0"
          :precision="2"
          :controls="false"
          placeholder="最高价"
          style="width: 100px"
        />
      </el-form-item>

      <el-form-item label="状态">
        <el-select v-model="form.status" placeholder="全部" clearable style="width: 120px">
          <el-option label="在售" :value="PRODUCT_STATUS.ON_SALE" />
          <el-option label="交易中" :value="PRODUCT_STATUS.TRADING" />
        </el-select>
      </el-form-item>

      <el-form-item label="排序">
        <el-select v-model="form.sort" style="width: 150px">
          <el-option
            v-for="opt in PRODUCT_SORT_OPTIONS"
            :key="opt.value"
            :label="opt.label"
            :value="opt.value"
          />
        </el-select>
      </el-form-item>

      <el-form-item>
        <el-button type="primary" :loading="loading" @click="handleSearch">搜索</el-button>
        <el-button @click="handleReset">重置</el-button>
      </el-form-item>
    </el-form>
  </div>
</template>

<script setup>
/**
 * 商品筛选条 —— P5（商品广场 / 搜索结果共用）。
 *
 * 设计取舍：
 *  - 组件<b>不自己发请求</b>，只把筛选条件 emit 给页面，由页面统一管理分页与请求。
 *    否则"翻页时丢失筛选条件"这类缺陷几乎必然出现；
 *  - 状态下拉只给「在售 / 交易中」两个选项 —— 这是公开市场允许的口径，
 *    绝不能在前端提供一个"待审核"选项（后端也会 400 拦掉）。
 *
 * 价格用 el-input-number 而不是 input[type=number]：
 * 后者在 Vue 里 v-model 会自动把值转成 number，代码里再调 .trim() 就会运行期报错
 * （本项目已登记的坑）；el-input-number 直接给数字，语义也最清楚。
 */
import { reactive, watch } from 'vue'
import CategorySelect from '@/components/CategorySelect.vue'
import { PRODUCT_SORT, PRODUCT_SORT_OPTIONS, PRODUCT_STATUS } from '@/constants/enums'

const props = defineProps({
  /** 页面当前的筛选条件（路由 query 的解析结果），用于回填与"重置" */
  modelValue: { type: Object, default: () => ({}) },
  loading: { type: Boolean, default: false }
})

const emit = defineEmits(['search'])

const EMPTY = {
  keyword: '',
  categoryId: null,
  minPrice: null,
  maxPrice: null,
  status: '',
  sort: PRODUCT_SORT.LATEST
}

const form = reactive({ ...EMPTY })

/** 外部条件变化（首次进入、浏览器前进后退、点了分类标签）→ 同步回表单 */
watch(
  () => props.modelValue,
  (val) => {
    form.keyword = val?.keyword ?? ''
    form.categoryId = val?.categoryId ? Number(val.categoryId) : null
    form.minPrice = val?.minPrice === '' || val?.minPrice == null ? null : Number(val.minPrice)
    form.maxPrice = val?.maxPrice === '' || val?.maxPrice == null ? null : Number(val.maxPrice)
    form.status = val?.status ?? ''
    form.sort = val?.sort ?? PRODUCT_SORT.LATEST
  },
  { immediate: true, deep: true }
)

function payload() {
  return {
    keyword: (form.keyword || '').trim(),
    categoryId: form.categoryId ?? null,
    minPrice: form.minPrice === null || form.minPrice === '' ? '' : String(form.minPrice),
    maxPrice: form.maxPrice === null || form.maxPrice === '' ? '' : String(form.maxPrice),
    status: form.status || '',
    sort: form.sort || PRODUCT_SORT.LATEST
  }
}

function handleSearch() {
  emit('search', payload())
}

function handleReset() {
  Object.assign(form, EMPTY)
  emit('search', { ...EMPTY, minPrice: '', maxPrice: '' })
}
</script>

<style scoped>
.filter-bar {
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  padding: 16px 16px 0;
  margin-bottom: 16px;
}

.filter-form {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  row-gap: 4px;
}

.price-sep {
  margin: 0 6px;
  color: #909399;
}
</style>
