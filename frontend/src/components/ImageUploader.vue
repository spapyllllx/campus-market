<template>
  <div class="image-uploader">
    <div class="thumb-grid">
      <div v-for="(item, index) in images" :key="item.url" class="thumb">
        <img :src="item.url" :alt="`图片 ${index + 1}`" @click="openPreview(item.url)" />
        <span v-if="coverMode && index === 0" class="cover-badge">主图</span>
        <div class="thumb-actions">
          <el-button v-if="coverMode && index !== 0" link type="primary" size="small" @click="moveToFirst(index)">
            设为主图
          </el-button>
          <el-button link type="danger" size="small" @click="removeAt(index)">删除</el-button>
        </div>
      </div>

      <!-- el-upload 只当"文件选择器"用（show-file-list=false）：
           缩略图与顺序完全由本组件的 images 数组控制，
           避免 el-upload 内部 file-list 与 v-model 双向同步带来的状态漂移 -->
      <el-upload
        v-if="canAdd"
        class="picker"
        :show-file-list="false"
        :http-request="doUpload"
        :before-upload="beforeUpload"
        accept="image/jpeg,image/png,image/gif,image/webp"
      >
        <div class="picker-box" :class="{ uploading }">
          <span class="plus">+</span>
          <span class="picker-text">{{ uploading ? '上传中…' : '添加图片' }}</span>
        </div>
      </el-upload>
    </div>

    <div class="hint">
      最多 {{ limit }} 张，单张不超过 {{ maxSizeMb }}MB，支持 jpg / png / gif / webp<template v-if="coverMode">；第一张作为列表主图</template>
      <span v-if="remaining > 0">（还可上传 {{ remaining }} 张）</span>
    </div>

    <el-dialog v-model="previewVisible" title="图片预览" width="520px">
      <img v-if="previewUrl" :src="previewUrl" class="preview-img" alt="图片预览" />
    </el-dialog>
  </div>
</template>

<script setup>
/**
 * 图片上传组件（P4 复用组件：发布页、编辑页、评价晒图共用）。
 *
 * - v-model 是**图片 URL 数组**（不是 File 对象）：
 *   用户选图后立即调 POST /products/images 上传拿 URL，
 *   表单提交时只需要带上 URL 数组，后端不必处理 multipart 与 JSON 混在一起的问题；
 * - 数组顺序即相册顺序；coverMode=true（默认）时第 1 张自动成为主图（商品相册语义），
 *   评价晒图等无主图概念的场景传 :cover-mode="false" 隐藏「主图」角标与「设为主图」按钮；
 * - 校验分两层：这里先按类型/体积给友好提示，后端还会按魔术字节再验一次真实格式
 *   （改后缀、伪造 Content-Type 都过不去）。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { uploadImage } from '@/api/upload'

const props = defineProps({
  modelValue: { type: Array, default: () => [] },
  limit: { type: Number, default: 9 },
  maxSizeMb: { type: Number, default: 5 },
  /** 是否启用「主图」语义（商品相册用；评价晒图等场景传 false） */
  coverMode: { type: Boolean, default: true }
})

const emit = defineEmits(['update:modelValue'])

/** 与后端 UploadProperties 允许的格式保持一致 */
const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/gif', 'image/webp']

const images = ref(toList(props.modelValue))
const uploading = ref(false)
const previewVisible = ref(false)
const previewUrl = ref('')

function toList(value) {
  return (value || []).filter(Boolean).map((url) => ({ url }))
}

// 外部值变化（编辑页回显）→ 同步到内部。
// 用"内容比较"提前返回，避免「自己 emit → 父组件更新 → 再 watch → 再 emit」的死循环。
watch(
  () => props.modelValue,
  (value) => {
    const next = toList(value)
    if (next.length === images.value.length && next.every((n, i) => n.url === images.value[i].url)) {
      return
    }
    images.value = next
  }
)

function sync() {
  emit('update:modelValue', images.value.map((item) => item.url))
}

function beforeUpload(file) {
  if (!ALLOWED_TYPES.includes(file.type)) {
    ElMessage.error('只支持 jpg / png / gif / webp 格式的图片')
    return false
  }
  if (file.size > props.maxSizeMb * 1024 * 1024) {
    ElMessage.error(`图片大小不能超过 ${props.maxSizeMb}MB`)
    return false
  }
  return true
}

async function doUpload(options) {
  uploading.value = true
  try {
    const data = await uploadImage(options.file)
    images.value.push({ url: data.url })
    sync()
    options.onSuccess(data)
  } catch (e) {
    options.onError(e)
    ElMessage.error(e.message || '图片上传失败')
  } finally {
    uploading.value = false
  }
}

function removeAt(index) {
  images.value.splice(index, 1)
  sync()
}

/** 把第 index 张挪到首位（= 设为主图） */
function moveToFirst(index) {
  if (index <= 0) return
  const [item] = images.value.splice(index, 1)
  images.value.unshift(item)
  sync()
}

function openPreview(url) {
  previewUrl.value = url
  previewVisible.value = true
}

const canAdd = computed(() => images.value.length < props.limit)
const remaining = computed(() => props.limit - images.value.length)
</script>

<style scoped>
.thumb-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

.thumb {
  position: relative;
  width: 108px;
  height: 140px;
  border: 1px solid #dcdfe6;
  border-radius: 6px;
  overflow: hidden;
  background: #fafafa;
  display: flex;
  flex-direction: column;
}

.thumb img {
  width: 100%;
  height: 100px;
  object-fit: cover;
  cursor: zoom-in;
  display: block;
}

.thumb-actions {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 2px;
  height: 40px;
  border-top: 1px solid #ebeef5;
}

.cover-badge {
  position: absolute;
  top: 4px;
  left: 4px;
  padding: 1px 6px;
  font-size: 12px;
  color: #fff;
  background: #f56c6c;
  border-radius: 3px;
}

.picker-box {
  width: 108px;
  height: 140px;
  border: 1px dashed #dcdfe6;
  border-radius: 6px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: #8c939d;
  background: #fafafa;
  cursor: pointer;
  transition: border-color 0.2s, color 0.2s;
}

.picker-box:hover {
  border-color: #409eff;
  color: #409eff;
}

.picker-box.uploading {
  cursor: progress;
  color: #409eff;
  border-color: #409eff;
}

.picker-box .plus {
  font-size: 26px;
  line-height: 1;
}

.picker-text {
  font-size: 12px;
}

.hint {
  margin-top: 8px;
  font-size: 12px;
  color: #909399;
}

.preview-img {
  display: block;
  max-width: 100%;
  margin: 0 auto;
}
</style>
