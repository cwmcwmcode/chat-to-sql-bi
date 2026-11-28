<script setup lang="ts">
import { ChatDotRound, Clock, Coin, Plus, UserFilled } from '@element-plus/icons-vue'
import type { HistoryItem, SchemaTable } from '../api/bi'

defineProps<{
  sessions: HistoryItem[]
  activeId: string
  schema: SchemaTable[]
}>()

defineEmits<{
  (event: 'new'): void
  (event: 'select', id: number): void
}>()
</script>

<template>
  <aside
    class="flex h-full w-full flex-col border-r border-white/5 bg-ink-900/80 backdrop-blur-xl lg:w-72 lg:shrink-0"
  >
    <!-- 品牌区 -->
    <div class="flex items-center gap-3 px-5 pb-5 pt-6">
      <div
        class="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-brand-400 to-indigo-500 text-ink-950 shadow-glow"
      >
        <el-icon :size="20"><ChatDotRound /></el-icon>
      </div>
      <div class="min-w-0">
        <p class="truncate text-sm font-semibold tracking-wide text-slate-100">Chat-to-SQL BI</p>
        <p class="truncate text-[11px] text-slate-500">自然语言数据分析工作台</p>
      </div>
    </div>

    <!-- 新建会话 -->
    <div class="px-4">
      <button
        type="button"
        class="group flex w-full items-center justify-center gap-2 rounded-xl border border-brand-500/30 bg-brand-500/10 px-3 py-2.5 text-sm font-medium text-brand-400 transition hover:border-brand-400/60 hover:bg-brand-500/20"
        @click="$emit('new')"
      >
        <el-icon :size="16"><Plus /></el-icon>
        新建会话
      </button>
    </div>

    <!-- 历史会话 -->
    <div class="mt-5 flex min-h-0 flex-1 flex-col">
      <p class="px-5 pb-2 text-[11px] font-medium uppercase tracking-[0.18em] text-slate-500">
        历史会话
      </p>
      <div class="min-h-0 flex-1 overflow-y-auto px-2 pb-2">
        <button
          v-for="session in sessions"
          :key="session.id"
          type="button"
          class="group mb-1 flex w-full items-start gap-2.5 rounded-lg px-3 py-2.5 text-left transition"
          :class="
            String(session.id) === activeId
              ? 'bg-white/[0.07] text-slate-100'
              : 'text-slate-400 hover:bg-white/[0.04] hover:text-slate-200'
          "
          @click="$emit('select', session.id)"
        >
          <el-icon class="mt-0.5 shrink-0" :size="14"><Clock /></el-icon>
          <span class="min-w-0 flex-1">
            <span class="block truncate text-[13px]">{{ session.question }}</span>
            <span class="mt-0.5 block text-[10px] text-slate-500">{{ session.createTime }}</span>
          </span>
        </button>
        <p v-if="sessions.length === 0" class="px-3 py-6 text-center text-xs text-slate-500">
          暂无历史会话
        </p>
      </div>
    </div>

    <!-- 真实 Schema 树 -->
    <div class="mx-3 mb-2 flex max-h-[42%] min-h-0 flex-col rounded-xl border border-white/5 bg-white/[0.03]">
      <div class="flex shrink-0 items-center justify-between px-3 py-2.5">
        <span class="flex items-center gap-1.5 text-[11px] font-medium text-slate-400">
          <el-icon :size="13"><Coin /></el-icon>
          Database Schema
        </span>
        <span class="text-[10px] text-emerald-400">{{ schema.length }} tables</span>
      </div>
      <div class="min-h-0 overflow-y-auto px-2 pb-2">
        <details
          v-for="table in schema"
          :key="table.tableName"
          class="group mb-1 rounded-lg bg-white/[0.02] px-2 py-1.5"
        >
          <summary
            class="flex cursor-pointer list-none items-center justify-between gap-2 text-[11px] text-slate-300"
          >
            <span class="truncate font-mono">{{ table.tableName }}</span>
            <span class="shrink-0 text-[9px] text-slate-500">{{ table.columns.length }} 字段</span>
          </summary>
          <p v-if="table.tableComment" class="mt-1 text-[10px] text-slate-500">
            {{ table.tableComment }}
          </p>
          <ul class="mt-1 space-y-1 border-l border-white/5 pl-2">
            <li
              v-for="column in table.columns"
              :key="column.columnName"
              class="flex items-baseline justify-between gap-2 text-[10px]"
            >
              <span class="truncate font-mono text-slate-400">{{ column.columnName }}</span>
              <span class="shrink-0 truncate text-slate-600">{{ column.comment || column.dataType }}</span>
            </li>
          </ul>
        </details>
        <p v-if="schema.length === 0" class="px-2 py-4 text-center text-[10px] text-slate-500">
          Schema 加载中…
        </p>
      </div>
    </div>

    <!-- 用户 -->
    <div class="flex items-center gap-2.5 border-t border-white/5 px-5 py-3.5">
      <div class="flex h-8 w-8 items-center justify-center rounded-full bg-white/10 text-slate-300">
        <el-icon :size="15"><UserFilled /></el-icon>
      </div>
      <div class="min-w-0">
        <p class="truncate text-xs font-medium text-slate-300">analyst01</p>
        <p class="truncate text-[10px] text-slate-500">数据分析师</p>
      </div>
    </div>
  </aside>
</template>
