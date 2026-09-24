<template>
  <div class="app-container">
    <!-- P17：关闭 ellipsis（水平菜单默认 true）——把「我的交易/我的评价」等从「…」释放为显式顶栏项；
         overflow-x:auto（见 scoped 样式）兜底窄屏横向滚动，避免溢出破版 -->
    <el-menu mode="horizontal" :router="true" :default-active="activeIndex" :ellipsis="false" class="nav-menu">
      <!-- 品牌区做成普通元素而不是第二个 el-menu-item：el-menu 按 index 高亮，
           品牌项和「商品广场」都用 "/" 会导致两项同时高亮 -->
      <div class="logo" @click="router.push('/')">
        <span class="logo-text">校园闲置交易平台</span>
      </div>

      <el-menu-item index="/">商品广场</el-menu-item>

      <div class="nav-spacer" />

      <!-- 未登录：登录 / 注册 -->
      <template v-if="!store.isLogin">
        <el-menu-item index="/login">登录</el-menu-item>
        <el-menu-item index="/register">注册</el-menu-item>
      </template>

      <!-- 已登录：发布入口 + 我的商品 + 个人中心 + 退出 -->
      <template v-else>
        <el-menu-item index="/publish">发布闲置</el-menu-item>
        <el-menu-item index="/products/my">我的商品</el-menu-item>
        <el-menu-item index="/favorites">我的收藏</el-menu-item>
        <el-menu-item index="/conversations">我的消息</el-menu-item>
        <!-- P12：我的交易（与「我的消息」并列：沟通的下一步就是交易） -->
        <el-menu-item index="/trades">我的交易</el-menu-item>
        <!-- P13：我的评价（与「我的交易」并列：交易完成的下一步就是评价） -->
        <el-menu-item index="/reviews">我的评价</el-menu-item>
        <el-menu-item index="/profile">个人中心</el-menu-item>
        <el-sub-menu index="user">
          <template #title>
            <span class="nav-user">
              {{ store.nickname }}
              <el-tag v-if="store.isAdmin" size="small" type="warning">管理员</el-tag>
            </span>
          </template>
          <el-menu-item index="/profile">我的资料</el-menu-item>
          <el-menu-item index="/favorites">我的收藏</el-menu-item>
          <el-menu-item index="/conversations">我的消息</el-menu-item>
          <el-menu-item index="/trades">我的交易</el-menu-item>
          <el-menu-item index="/reviews">我的评价</el-menu-item>
          <el-menu-item v-if="store.isAdmin" index="/admin/stats">数据统计</el-menu-item>
          <el-menu-item v-if="store.isAdmin" index="/admin/audits">商品审核</el-menu-item>
          <el-menu-item v-if="store.isAdmin" index="/admin/categories">分类管理</el-menu-item>
          <el-menu-item @click="handleLogout">退出登录</el-menu-item>
        </el-sub-menu>
      </template>
    </el-menu>

    <div class="app-body">
      <router-view />
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'

const store = useUserStore()
const router = useRouter()
const route = useRoute()

/**
 * 导航高亮项。
 * 搜索结果页（/search）与商品广场是同一个页面，所以让它继续高亮「商品广场」，
 * 否则用户从广场搜索一次之后会发现导航里哪一项都不亮。
 */
const activeIndex = computed(() => (route.path === '/search' ? '/' : route.path))

const handleLogout = async () => {
  try {
    await ElMessageBox.confirm('确定要退出登录吗？', '提示', {
      type: 'warning',
      confirmButtonText: '退出',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }

  await store.logout()
  ElMessage.success('已退出登录')
  router.push('/login')
}
</script>

<style>
* {
  margin: 0;
  padding: 0;
  box-sizing: border-box;
}

body {
  font-family: "Helvetica Neue", Helvetica, "PingFang SC", "Hiragino Sans GB",
    "Microsoft YaHei", Arial, sans-serif;
  background-color: #f5f7fa;
  color: #303133;
}

.logo-text {
  font-size: 18px;
  font-weight: 600;
}

.logo {
  display: flex;
  align-items: center;
  height: 60px;
  padding: 0 20px 0 4px;
  cursor: pointer;
  margin-right: 8px;
}

.app-body {
  max-width: 1200px;
  margin: 0 auto;
  padding: 24px 16px;
}
</style>

<style scoped>
.nav-menu {
  padding: 0 24px;
  /* P17：与 :ellipsis=false 配套，窄屏时横向滚动而非溢出破版 */
  overflow-x: auto;
  white-space: nowrap;
}

.nav-spacer {
  flex: 1;
}

.nav-user {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
</style>
