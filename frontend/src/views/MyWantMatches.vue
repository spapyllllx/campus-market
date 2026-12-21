<template>
  <div class="want-matches">
    <div class="head">
      <div>
        <h2 class="head-title">求购推荐</h2>
        <p class="head-sub">你在售的求购帖 × 商品广场在售好物：别人已经出了的，第一时间告诉你</p>
      </div>
      <el-button @click="router.push('/publish')">再发一条求购</el-button>
    </div>

    <!-- 错误态：给重试入口而不是白屏（与「我的收藏」同款） -->
    <el-alert
      v-if="errorMsg"
      class="state-block"
      type="error"
      :closable="false"
      show-icon
      :title="errorMsg"
    >
      <template #default>
        <el-button link type="primary" @click="load">重新加载</el-button>
      </template>
    </el-alert>

    <div v-loading="loading" class="list-wrap">
      <!-- 空态一：还没有在售中的求购帖 -->
      <div v-if="!loading && !errorMsg && groups.length === 0" class="state-block">
        <el-empty description="你还没有在售中的求购帖，发布后这里会帮你盯着商品广场">
          <el-button type="primary" @click="router.push('/publish')">去发布求购</el-button>
        </el-empty>
      </div>

      <template v-else>
        <section v-for="group in groups" :key="group.want.id" class="want-group">
          <!-- 我的求购帖摘要 -->
          <div class="want-head">
            <div class="want-info">
              <el-tag type="warning" size="small">求购中</el-tag>
              <span class="want-title">{{ group.want.title }}</span>
              <span v-if="group.want.categoryName" class="chip">{{ group.want.categoryName }}</span>
            </div>
            <div class="want-price">
              {{ group.want.priceLabel || '期望价' }}
              <span class="yen">￥</span>{{ group.want.price }}
            </div>
          </div>

          <!-- 主证据：关键词命中 —— "你要的东西，广场已经有了" -->
          <template v-if="group.matched.length > 0">
            <div class="sec-title">
              广场已经有人出了
              <el-tag type="success" size="small" effect="plain">关键词匹配 {{ group.matched.length }}</el-tag>
            </div>
            <div class="grid">
              <ProductCard
                v-for="item in group.matched"
                :key="item.id"
                :product="item"
                clickable
              />
            </div>
          </template>

          <!-- 次要：同分类补充，标题写法不同也能逛到 -->
          <template v-if="group.similar.length > 0">
            <div class="sec-title sec-sub">
              同分类其他在售
              <el-tag size="small" effect="plain">{{ group.similar.length }}</el-tag>
            </div>
            <div class="grid">
              <ProductCard
                v-for="item in group.similar"
                :key="item.id"
                :product="item"
                clickable
              />
            </div>
          </template>

          <!-- 该求购帖两档皆空：如实说明，不假装有推荐 -->
          <el-empty
            v-if="group.matchCount === 0"
            class="group-empty"
            :image-size="72"
            description="商品广场暂时没有匹配的在售商品，有新货上架后再来看看"
          />
        </section>
      </template>
    </div>
  </div>
</template>

<script setup>
/**
 * 求购推荐 —— 2026-11-20 迭代十五（接口契约 §8.2.1 `GET /products/want-recommendations`）。
 *
 * 【解决什么问题】
 * 求购帖发出去之后是"挂着的"：求购的人不知道广场上其实已经有人出了他要的东西，
 * 只能自己一遍遍翻市场。本页把"我的求购"和"广场在售"对起来，一次看清每条求购
 * 有没有现成的货可买 —— 主证据是关键词命中（型号 / 分类名 / 整题短语），
 * 补充是同分类在售（标题写法不同也能逛到），两档都由后端算好下发。
 *
 * 【文案纪律】
 * priceLabel / 状态 / 分类名全部来自后端（总指令第二十七条），前端不自行翻译；
 * 匹配范围（SALE + ON_SALE + 非本人 + 在售）由后端强制，前端不做二次过滤。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import ProductCard from '@/components/ProductCard.vue'
import { getWantRecommendations } from '@/api/product'

const router = useRouter()

const groups = ref([])
const loading = ref(false)
const errorMsg = ref('')

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    const list = await getWantRecommendations()
    groups.value = Array.isArray(list) ? list : []
  } catch (e) {
    groups.value = []
    errorMsg.value = e.message || '推荐列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.want-matches {
  max-width: 1160px;
  margin: 0 auto;
}

.head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.head-title {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.head-sub {
  margin-top: 6px;
  font-size: 13px;
  color: #909399;
}

.state-block {
  margin-bottom: 16px;
}

.list-wrap {
  min-height: 220px;
}

.want-group {
  background: var(--cm-surface, #fff);
  border: 1px solid var(--cm-border, #ebeef5);
  border-radius: 12px;
  padding: 16px 18px 18px;
  margin-bottom: 16px;
}

.want-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--cm-border, #ebeef5);
}

.want-info {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.want-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chip {
  flex: none;
  font-size: 12px;
  color: #909399;
  background: var(--cm-surface-2, #f5f7fa);
  border-radius: 999px;
  padding: 2px 10px;
}

.want-price {
  flex: none;
  font-size: 14px;
  color: #909399;
}

.want-price .yen {
  color: #e6502e;
  font-weight: 600;
}

.sec-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 14px 0 10px;
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.sec-title.sec-sub {
  color: #909399;
  font-weight: 500;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 16px;
}

.group-empty {
  padding: 8px 0 0;
}
</style>
