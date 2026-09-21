<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <span>分类管理</span>
        <div>
          <el-button type="primary" @click="openCreate(0)">新增一级分类</el-button>
          <el-button @click="loadTree">刷新</el-button>
        </div>
      </div>
    </template>

    <el-table
      v-loading="loading"
      :data="tree"
      row-key="id"
      border
      default-expand-all
      :tree-props="{ children: 'children' }"
    >
      <el-table-column prop="name" label="分类名称" min-width="200" />
      <el-table-column prop="code" label="编码" width="160" />
      <el-table-column prop="sortOrder" label="排序" width="80" align="center" />
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.status === CATEGORY_STATUS.ENABLED ? 'success' : 'info'">
            {{ row.statusLabel || labelOf(CATEGORY_STATUS_LABEL, row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="180">
        <template #default="{ row }">
          {{ formatTime(row.createTime) }}
        </template>
      </el-table-column>
      <el-table-column label="操作" width="260" align="center">
        <template #default="{ row }">
          <el-button
            v-if="isRoot(row)"
            size="small"
            type="primary"
            link
            @click="openCreate(row.id)"
          >添加子分类</el-button>
          <el-button size="small" link @click="openEdit(row)">编辑</el-button>
          <el-button size="small" link :type="row.status === CATEGORY_STATUS.ENABLED ? 'warning' : 'success'" @click="toggleStatus(row)">
            {{ row.status === CATEGORY_STATUS.ENABLED ? '停用' : '启用' }}
          </el-button>
          <el-button size="small" type="danger" link @click="handleDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 新增 / 编辑对话框 -->
    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑分类' : '新增分类'" width="480px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="父分类">
          <el-input :model-value="form.parentId === 0 ? '（一级分类）' : parentName" disabled />
        </el-form-item>
        <el-form-item label="名称" prop="name">
          <el-input v-model="form.name" maxlength="50" placeholder="同级下名称不可重复" />
        </el-form-item>
        <el-form-item label="编码" prop="code">
          <el-input v-model="form.code" :disabled="!!form.id" placeholder="小写字母开头，如 books" />
          <div v-if="form.id" class="form-tip">编码创建后不建议修改，前端程序按编码取值</div>
        </el-form-item>
        <el-form-item label="排序" prop="sortOrder">
          <el-input-number v-model="form.sortOrder" :min="0" :max="9999" />
          <span class="form-tip" style="margin-left: 8px">小的在前</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="CATEGORY_STATUS.ENABLED">启用</el-radio>
            <el-radio :value="CATEGORY_STATUS.DISABLED">停用</el-radio>
          </el-radio-group>
          <div class="form-tip">停用后新商品不可选择该分类，已有商品不受影响</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
/**
 * 管理员分类管理页 —— P3。
 *
 * 后端契约（/admin/categories/**）：
 * - 树形展示全量（含停用），级联增删改；
 * - 删除被商品引用的分类时后端返回 409，message 说明原因 —— 前端如实展示即可，
 *   不要在前端自行预判"能不能删"（引用计数归后端管）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getAdminCategoryTree,
  createCategory,
  updateCategory,
  deleteCategory
} from '@/api/category'
import { CATEGORY_STATUS, CATEGORY_STATUS_LABEL, labelOf } from '@/constants/enums'

const tree = ref([])
const loading = ref(false)
const dialogVisible = ref(false)
const submitting = ref(false)
const formRef = ref(null)

const form = reactive({
  id: null,
  parentId: 0,
  parentName: '',
  name: '',
  code: '',
  sortOrder: 0,
  status: CATEGORY_STATUS.ENABLED
})

const rules = {
  name: [{ required: true, message: '请输入分类名称', trigger: 'blur' }],
  code: [
    { required: true, message: '请输入分类编码', trigger: 'blur' },
    { pattern: /^[a-z][a-z0-9_]{1,49}$/, message: '小写字母开头，仅含小写字母/数字/下划线', trigger: 'blur' }
  ]
}

const parentName = computed(() => form.parentName)

function isRoot(row) {
  return !row.parentId || row.parentId === 0
}

function formatTime(value) {
  if (!value) return ''
  return String(value).replace('T', ' ').slice(0, 19)
}

async function loadTree() {
  loading.value = true
  try {
    tree.value = await getAdminCategoryTree()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function findNodeById(nodes, id) {
  for (const node of nodes) {
    if (node.id === id) return node
    if (node.children?.length) {
      const found = findNodeById(node.children, id)
      if (found) return found
    }
  }
  return null
}

function openCreate(parentId) {
  form.id = null
  form.parentId = parentId
  form.parentName = parentId === 0 ? '' : findNodeById(tree.value, parentId)?.name || ''
  form.name = ''
  form.code = ''
  form.sortOrder = 0
  form.status = CATEGORY_STATUS.ENABLED
  dialogVisible.value = true
}

function openEdit(row) {
  form.id = row.id
  form.parentId = row.parentId ?? 0
  form.parentName = isRoot(row) ? '' : findNodeById(tree.value, row.parentId)?.name || ''
  form.name = row.name
  form.code = row.code
  form.sortOrder = row.sortOrder ?? 0
  form.status = row.status
  dialogVisible.value = true
}

function handleSubmit() {
  formRef.value.validate(async (valid) => {
    if (!valid) return
    submitting.value = true
    try {
      const payload = {
        name: form.name,
        code: form.code,
        parentId: form.parentId || 0,
        sortOrder: form.sortOrder,
        status: form.status
      }
      if (form.id) {
        await updateCategory(form.id, payload)
        ElMessage.success('分类修改成功')
      } else {
        await createCategory(payload)
        ElMessage.success('分类创建成功')
      }
      dialogVisible.value = false
      await loadTree()
    } catch (e) {
      ElMessage.error(e.message)
    } finally {
      submitting.value = false
    }
  })
}

function toggleStatus(row) {
  const next = row.status === CATEGORY_STATUS.ENABLED ? CATEGORY_STATUS.DISABLED : CATEGORY_STATUS.ENABLED
  const action = next === CATEGORY_STATUS.ENABLED ? '启用' : '停用'
  ElMessageBox.confirm(`确定要${action}分类「${row.name}」吗？`, '提示', { type: 'warning' })
    .then(async () => {
      try {
        await updateCategory(row.id, {
          name: row.name,
          code: row.code,
          parentId: row.parentId ?? 0,
          sortOrder: row.sortOrder ?? 0,
          status: next
        })
        ElMessage.success(`已${action}`)
        await loadTree()
      } catch (e) {
        ElMessage.error(e.message)
      }
    })
    .catch(() => {})
}

async function handleDelete(row) {
  const tip = row.children?.length
    ? `「${row.name}」下还有子分类，删除前需先处理子分类。确定继续吗？`
    : `确定删除分类「${row.name}」吗？若已被商品使用将无法删除（可改用停用）。`
  try {
    await ElMessageBox.confirm(tip, '删除确认', { type: 'warning', confirmButtonText: '删除' })
  } catch {
    return
  }
  try {
    await deleteCategory(row.id)
    ElMessage.success('分类已删除')
    await loadTree()
  } catch (e) {
    // 409：被商品引用 / 有子分类 —— 后端 message 已说明原因
    ElMessage.error(e.message)
  }
}

onMounted(loadTree)
</script>

<style scoped>
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.form-tip {
  font-size: 12px;
  color: #909399;
  line-height: 1.4;
}
</style>
