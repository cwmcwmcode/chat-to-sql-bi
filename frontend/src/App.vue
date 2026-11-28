<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Sidebar from './components/Sidebar.vue'
import ChatWorkspace from './components/ChatWorkspace.vue'
import { fetchHistory, fetchHistoryDetail, fetchSchema } from './api/bi'
import type { HistoryDetail, HistoryItem, SchemaTable } from './api/bi'

const sessions = ref<HistoryItem[]>([])
const schema = ref<SchemaTable[]>([])
const activeId = ref('')
const chatSessionId = ref('')
const activeDetail = ref<HistoryDetail | null>(null)
const mobileSidebarOpen = ref(false)

async function loadSchema() {
  try {
    schema.value = await fetchSchema()
  } catch {
    schema.value = []
  }
}

async function loadHistory() {
  try {
    sessions.value = await fetchHistory(20)
  } catch {
    sessions.value = []
  }
}

onMounted(() => {
  void loadSchema()
  void loadHistory()
})

function createSession() {
  const id = `new-${crypto.randomUUID()}`
  activeId.value = id
  chatSessionId.value = id
  activeDetail.value = null
  mobileSidebarOpen.value = false
}

async function selectSession(id: number) {
  activeId.value = String(id)
  chatSessionId.value = `history-${id}`
  activeDetail.value = null
  mobileSidebarOpen.value = false
  try {
    const detail = await fetchHistoryDetail(id)
    activeDetail.value = detail
    chatSessionId.value = detail.sessionId ?? `history-${id}`
  } catch {
    activeDetail.value = null
  }
}

function handleHistoryUpdated() {
  void loadHistory()
  void loadSchema()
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
      :schema="schema"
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
        :schema="schema"
        @new="createSession"
        @select="selectSession"
      />
    </el-drawer>

    <!-- 主工作台 -->
    <main class="relative z-10 flex min-h-0 min-w-0 flex-1 flex-col">
      <ChatWorkspace
        :active-session-id="activeId"
        :session-id="chatSessionId"
        :history-detail="activeDetail"
        @toggle-sidebar="mobileSidebarOpen = true"
        @history-updated="handleHistoryUpdated"
      />
    </main>
  </div>
</template>
