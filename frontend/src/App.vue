<script setup lang="ts">
import { ref } from 'vue'
import Sidebar from './components/Sidebar.vue'
import ChatWorkspace from './components/ChatWorkspace.vue'
import type { SessionItem } from './types/session'

const sessions = ref<SessionItem[]>([
  { id: 's-001', title: '统计最近 30 天各渠道订单金额', time: '今天 10:15' },
  { id: 's-002', title: '系统用户增长趋势分析', time: '昨天 18:42' },
  { id: 's-003', title: '查询 TOP 10 活跃用户', time: '11-26 14:08' },
])

const activeId = ref(sessions.value[0]?.id ?? '')
const mobileSidebarOpen = ref(false)

function createSession() {
  const id = crypto.randomUUID()
  sessions.value.unshift({ id, title: '未命名分析会话', time: '刚刚' })
  activeId.value = id
  mobileSidebarOpen.value = false
}

function selectSession(id: string) {
  activeId.value = id
  mobileSidebarOpen.value = false
}
</script>

<template>
  <div class="relative flex h-screen w-screen overflow-hidden bg-ink-950 text-slate-100">
    <!-- 背景光晕 -->
    <div class="pointer-events-none absolute inset-0 overflow-hidden">
      <div class="absolute -left-32 -top-32 h-96 w-96 rounded-full bg-brand-500/10 blur-[120px]" />
      <div class="absolute -bottom-40 right-0 h-[28rem] w-[28rem] rounded-full bg-indigo-500/10 blur-[140px]" />
    </div>

    <!-- 桌面端侧边栏 -->
    <Sidebar
      class="relative z-10 hidden lg:flex"
      :sessions="sessions"
      :active-id="activeId"
      @new="createSession"
      @select="selectSession"
    />

    <!-- 移动端抽屉 -->
    <el-drawer
      v-model="mobileSidebarOpen"
      direction="ltr"
      size="18rem"
      :with-header="false"
      class="lg:hidden"
    >
      <Sidebar
        :sessions="sessions"
        :active-id="activeId"
        @new="createSession"
        @select="selectSession"
      />
    </el-drawer>

    <!-- 主工作台 -->
    <main class="relative z-10 flex min-h-0 min-w-0 flex-1 flex-col">
      <ChatWorkspace
        :active-session-id="activeId"
        @toggle-sidebar="mobileSidebarOpen = true"
      />
    </main>
  </div>
</template>
