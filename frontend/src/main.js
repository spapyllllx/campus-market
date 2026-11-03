import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'

// 全局设计令牌：必须在 element-plus 样式之后引入，确保 --el-* 覆盖生效
import '@/styles/design-tokens.css'

import App from './App.vue'
import router from './router'
import { useUserStore } from '@/stores/user'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 刷新页面后用本地令牌换回用户资料，恢复登录态；失败则静默清空
const store = useUserStore(pinia)
store.restore().finally(() => {
  app.mount('#app')
})
