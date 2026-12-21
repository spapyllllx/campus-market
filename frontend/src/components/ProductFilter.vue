<template>
  <div class="filter-bar">
    <div class="filter-toolbar">
      <!-- 关键词：放大成主搜索框 -->
      <div class="search-box">
        <svg class="search-ico" viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <line x1="21" y1="21" x2="16.65" y2="16.65" />
        </svg>
        <input
          v-model="form.keyword"
          class="search-input"
          type="text"
          :placeholder="isWant ? '搜索求购需求（物品 / 用途）' : '搜索商品名称或描述'"
          @keyup.enter="handleSearch"
        />
        <el-button type="primary" :loading="loading" class="search-btn" @click="handleSearch">
          搜索
        </el-button>
      </div>

      <!-- 分类：复用全局级联选择器（下拉已统一精修） -->
      <div class="field">
        <span class="field-label">分类</span>
        <div class="field-control" style="width: 200px">
          <CategorySelect v-model="form.categoryId" placeholder="全部分类" @change="handleSearch" />
        </div>
      </div>

      <!-- 价格区间（求购 tab 下语义是"预算区间"，筛选逻辑与出售完全一致） -->
      <div class="field">
        <span class="field-label">{{ isWant ? '预算' : '价格' }}</span>
        <div class="field-control price-range">
          <el-input-number
            v-model="form.minPrice"
            :min="0"
            :precision="2"
            :controls="false"
            placeholder="最低"
            class="price-num"
          />
          <span class="price-sep">—</span>
          <el-input-number
            v-model="form.maxPrice"
            :min="0"
            :precision="2"
            :controls="false"
            placeholder="最高"
            class="price-num"
          />
        </div>
      </div>

      <!-- 状态：21st.dev 风分段控件（替代默认 select） -->
      <div class="field">
        <span class="field-label">状态</span>
        <div class="seg">
          <button
            v-for="opt in STATUS_OPTS"
            :key="opt.value"
            type="button"
            class="seg-item"
            :class="{ active: form.status === opt.value }"
            @click="setStatus(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <!-- 排序：分段控件 -->
      <div class="field">
        <span class="field-label">排序</span>
        <div class="seg">
          <button
            v-for="opt in SORT_OPTS"
            :key="opt.value"
            type="button"
            class="seg-item"
            :class="{ active: form.sort === opt.value }"
            @click="setSort(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <el-button text class="reset-btn" @click="handleReset">重置</el-button>
    </div>
  </div>
</template>

<script setup>
/**
 * 商品筛选条 —— P5（商品广场 / 搜索结果共用）。
 *
 * 设计取舍（与业务约束见原注释）：
 *  - 组件不自己发请求，只把筛选条件 emit 给页面，由页面统一管理分页与请求；
 *  - 状态下拉只给「在售 / 交易中」两个选项 —— 公开市场允许口径，绝不能在前端放"待审核"；
 *  - 价格用 el-input-number 而非 input[type=number]（避免 Vue 自动转 number 后调 .trim() 的运行期坑）。
 *
 * 【UI 升级 · 本文件】
 *  - 关键词升级为放大主搜索框；状态 / 排序由默认 el-select 改为 21st.dev 风「分段控件」，
 *    点击即筛选，视觉更出彩、移动端也更友好；分类仍用级联选择器（下拉已全局精修）。
 *  - 全部筛选语义与 emit 接口保持原样，页面层（ProductMarket）零改动。
 */
import { computed, reactive, watch } from 'vue'
import CategorySelect from '@/components/CategorySelect.vue'
import { PRODUCT_SORT, PRODUCT_STATUS, PRODUCT_TYPE } from '@/constants/enums'

const props = defineProps({
  modelValue: { type: Object, default: () => ({}) },
  loading: { type: Boolean, default: false },
  /** 当前 tab：SALE-出售 / WANT-求购（只影响文案，不影响筛选语义） */
  type: { type: String, default: PRODUCT_TYPE.SALE }
})

const emit = defineEmits(['search'])

/** 求购 tab 下"价格"叫"预算"、"搜索商品"叫"搜索求购需求" —— 同一套筛选，两种业务语言 */
const isWant = computed(() => props.type === PRODUCT_TYPE.WANT)

const STATUS_OPTS = [
  { label: '全部', value: '' },
  { label: '在售', value: PRODUCT_STATUS.ON_SALE }
]
// 2026-11-18 起「交易中」不再对广场公开（仅买卖双方可见），筛选项随之移除

const SORT_OPTS = [
  { label: '最新', value: PRODUCT_SORT.LATEST },
  { label: '价格↑', value: PRODUCT_SORT.PRICE_ASC },
  { label: '价格↓', value: PRODUCT_SORT.PRICE_DESC },
  // 原为 PRODUCT_SORT.POPULAR —— 该键在 enums.js 里不存在（后端叫 VIEWS），
  // 会导致"最热"传 undefined、静默退化成"最新"。顺手对齐成真实枚举值。
  { label: '最热', value: PRODUCT_SORT.VIEWS }
]

const EMPTY = {
  keyword: '',
  categoryId: null,
  minPrice: null,
  maxPrice: null,
  status: '',
  sort: PRODUCT_SORT.LATEST
}

const form = reactive({ ...EMPTY })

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

function setStatus(v) {
  form.status = v
  handleSearch()
}

function setSort(v) {
  form.sort = v
  handleSearch()
}
</script>

<style scoped>
.filter-bar {
  background: var(--cm-surface);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-lg);
  box-shadow: var(--cm-shadow-sm);
  padding: 16px 18px;
  margin-bottom: 22px;
}

.filter-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px 18px;
}

/* 主搜索框 */
.search-box {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1 1 280px;
  padding: 6px 6px 6px 16px;
  background: var(--cm-surface-2);
  border: 1px solid var(--cm-border);
  border-radius: var(--cm-radius-pill);
  transition: border-color var(--cm-duration) var(--cm-ease),
    box-shadow var(--cm-duration) var(--cm-ease);
}

.search-box:focus-within {
  border-color: var(--cm-brand);
  box-shadow: 0 0 0 3px var(--cm-brand-ring);
  background: var(--cm-surface);
}

.search-ico {
  width: 18px;
  height: 18px;
  flex: none;
  fill: none;
  stroke: var(--cm-text-3);
  stroke-width: 2;
  stroke-linecap: round;
}

.search-input {
  flex: 1;
  min-width: 120px;
  border: none;
  outline: none;
  background: transparent;
  font-size: var(--cm-text-base);
  color: var(--cm-text);
  font-family: inherit;
}

.search-input::placeholder {
  color: var(--cm-text-3);
}

.search-btn {
  flex: none;
  border-radius: var(--cm-radius-pill);
  padding: 0 22px;
}

/* 字段组 */
.field {
  display: flex;
  align-items: center;
  gap: 10px;
}

.field-label {
  font-size: var(--cm-text-sm);
  font-weight: 600;
  color: var(--cm-text-2);
  white-space: nowrap;
}

.field-control {
  display: flex;
  align-items: center;
  gap: 8px;
}

.price-range {
  gap: 6px;
}

.price-num {
  width: 96px;
}

.price-sep {
  color: var(--cm-text-3);
}

/* 分段控件（21st.dev 风） */
.seg {
  display: inline-flex;
  padding: 4px;
  background: var(--cm-surface-2);
  border-radius: var(--cm-radius-pill);
  gap: 2px;
}

.seg-item {
  border: none;
  cursor: pointer;
  padding: 7px 14px;
  border-radius: var(--cm-radius-pill);
  background: transparent;
  color: var(--cm-text-2);
  font-size: var(--cm-text-sm);
  font-weight: 600;
  font-family: inherit;
  white-space: nowrap;
  transition: color var(--cm-duration) var(--cm-ease),
    background var(--cm-duration) var(--cm-ease),
    box-shadow var(--cm-duration) var(--cm-ease);
}

.seg-item:hover {
  color: var(--cm-brand);
}

.seg-item.active {
  background: var(--cm-surface);
  color: var(--cm-brand);
  box-shadow: var(--cm-shadow-sm);
}

.reset-btn {
  margin-left: auto;
  color: var(--cm-text-3);
}

@media (max-width: 760px) {
  .reset-btn {
    margin-left: 0;
  }
}
</style>
