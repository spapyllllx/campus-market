<template>
  <div class="app-container">
    <el-menu mode="horizontal" :router="true" :default-active="$route.path">
      <el-menu-item index="/">
        <span class="logo-text">校园闲置交易平台</span>
      </el-menu-item>
    </el-menu>

    <div class="app-body">
      <router-view />
    </div>
  </div>
</template>

<script setup></script>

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
