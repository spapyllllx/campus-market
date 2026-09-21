<template>
  <div class="app-container">
    <el-menu mode="horizontal" :router="true" :default-active="$route.path" class="nav-menu">
      <el-menu-item index="/">
        <span class="logo-text">校园闲置交易平台</span>
      </el-menu-item>

      <div class="nav-spacer" />

      <!-- 未登录：登录 / 注册 -->
      <template v-if="!store.isLogin">
        <el-menu-item index="/login">登录</el-menu-item>
        <el-menu-item index="/register">注册</el-menu-item>
      </template>

      <!-- 已登录：发布入口 + 个人中心 + 退出 -->
      <template v-else>
        <el-menu-item index="/publish">发布闲置</el-menu-item>
        <el-menu-item index="/profile">个人中心</el-menu-item>
        <el-sub-menu index="user">
          <template #title>
            <span class="nav-user">
              {{ store.nickname }}
              <el-tag v-if="store.isAdmin" size="small" type="warning">管理员</el-tag>
            </span>
          </template>
          <el-menu-item index="/profile">我的资料</el-menu-item>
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
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'

const store = useUserStore()
const router = useRouter()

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

.app-body {
  max-width: 1200px;
  margin: 0 auto;
  padding: 24px 16px;
}
</style>

<style scoped>
.nav-menu {
  padding: 0 24px;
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
