<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import { ElMessage } from 'element-plus'
import { CopyDocument, Menu, Promotion } from '@element-plus/icons-vue'
import { genSql } from '../api/bi'
import type { ChartSpec, ChartType } from '../api/bi'
import EChartsWidget from './EChartsWidget.vue'

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  sql?: string
  chartSpec?: ChartSpec
  executionStatus?: string
  matchedTables?: string[]
  error?: boolean
}

const props = defineProps<{ activeSessionId: string }>()
const emit = defineEmits<{ (event: 'toggle-sidebar'): void }>()

const md = new MarkdownIt({ html: false, linkify: true, breaks: true })
const scrollRef = ref<HTMLDivElement | null>(null)
const input = ref('')
const loading = ref(false)

const welcome: ChatMessage = {
  id: 'welcome',
  role: 'assistant',
  content:
    '你好，我是 **Chat-to-SQL 数据分析助手**。\n\n直接用自然语言提问即可，我会：\n\n1. 从 `bi_database_schema` 召回相关表结构；\n2. 调用大模型生成 SQL；\n3. 经 **AST 安全沙箱**校验并自动追加 `LIMIT 100`；\n4. 给出图表类型建议。\n\n试试问我："统计系统用户数"',
}

const messages = ref<ChatMessage[]>([welcome])

function renderMarkdown(content: string): string {
  return md.render(content)
}

function normalizeChartType(raw: string): ChartType | null {
  const allowed: ChartType[] = ['line', 'bar', 'pie', 'stat', 'table']
  return allowed.includes(raw as ChartType) ? (raw as ChartType) : null
}

/**
 * 阶段四后端尚未返回结果集，图表组件以“模拟数据”示意装配能力；
 * 待执行器返回 rows 后，直接替换为真实数据即可。
 */
function buildDemoChart(type: ChartType): ChartSpec {
  const channels = ['抖音', '天猫', '京东', '小红书']
  switch (type) {
    case 'line':
      return {
        type,
        title: '查询结果趋势（示意）',
        categories: ['周一', '周二', '周三', '周四', '周五', '周六', '周日'],
        series: [{ name: '指标值', data: [320, 468, 392, 610, 748, 690, 820] }],
        demo: true,
      }
    case 'pie':
      return {
        type,
        title: '渠道占比（示意）',
        categories: channels,
        series: [{ name: '占比', data: [38, 27, 21, 14] }],
        unit: '%',
        demo: true,
      }
    case 'stat':
      return {
        type,
        title: '查询结果（示意）',
        categories: ['结果指标'],
        series: [{ name: '数值', data: [12048] }],
        unit: '条',
        demo: true,
      }
    case 'table':
      return {
        type,
        title: '明细结果（示意）',
        categories: ['示例维度 A', '示例维度 B'],
        series: [{ name: '指标值', data: [128, 96] }],
        demo: true,
      }
    case 'bar':
    default:
      return {
        type: 'bar',
        title: '渠道分布（示意）',
        categories: channels,
        series: [
          { name: '订单金额', data: [182344, 152001, 98420, 65120] },
          { name: '订单量', data: [1203, 987, 664, 431] },
        ],
        demo: true,
      }
  }
}

async function scrollToBottom() {
  await nextTick()
  if (scrollRef.value) {
    scrollRef.value.scrollTop = scrollRef.value.scrollHeight
  }
}

async function handleSend() {
  const question = input.value.trim()
  if (!question || loading.value) {
    return
  }

  messages.value.push({ id: crypto.randomUUID(), role: 'user', content: question })
  input.value = ''
  loading.value = true
  await scrollToBottom()

  try {
    const result = await genSql(question)
    const type = normalizeChartType(result.chartType)
    const tables = result.matchedTables?.length ? result.matchedTables.map((t) => `\`${t}\``).join('、') : '（降级全量 Schema）'

    messages.value.push({
      id: crypto.randomUUID(),
      role: 'assistant',
      content: `已生成 SQL 并通过 **AST 安全沙箱**校验。\n\n- 命中表：${tables}\n- 执行状态：\`${result.executionStatus}\`\n- 说明：${result.executionMessage}`,
      sql: result.safeSql,
      chartSpec: type ? buildDemoChart(type) : undefined,
      executionStatus: result.executionStatus,
      matchedTables: result.matchedTables,
    })
  } catch (error) {
    const message = error instanceof Error ? error.message : '生成失败，请稍后重试'
    messages.value.push({
      id: crypto.randomUUID(),
      role: 'assistant',
      content: `生成失败：${message}`,
      error: true,
    })
  } finally {
    loading.value = false
    await scrollToBottom()
  }
}

async function copySql(sql: string) {
  try {
    await navigator.clipboard.writeText(sql)
    ElMessage.success('SQL 已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

watch(
  () => props.activeSessionId,
  () => {
    messages.value = [welcome]
    input.value = ''
  },
)

watch(
  () => messages.value.length,
  () => {
    void scrollToBottom()
  },
)
</script>

<template>
  <section class="flex h-full min-h-0 min-w-0 flex-1 flex-col bg-ink-950/40">
    <!-- 顶部标题栏 -->
    <header
      class="flex shrink-0 items-center justify-between gap-3 border-b border-white/5 bg-ink-900/50 px-4 py-3 backdrop-blur-xl sm:px-6"
    >
      <div class="flex min-w-0 items-center gap-3">
        <button
          type="button"
          class="flex h-8 w-8 items-center justify-center rounded-lg border border-white/10 text-slate-400 transition hover:text-slate-200 lg:hidden"
          @click="emit('toggle-sidebar')"
        >
          <el-icon :size="16"><Menu /></el-icon>
        </button>
        <div class="min-w-0">
          <h1 class="truncate text-sm font-semibold tracking-wide text-slate-100">
            智能数据 BI 分析工作台
          </h1>
          <p class="truncate text-[10px] text-slate-500">
            Schema RAG · DeepSeek · AST 安全沙箱
          </p>
        </div>
      </div>

      <div class="flex shrink-0 items-center gap-2">
        <span
          class="hidden items-center gap-1.5 rounded-full border border-white/10 px-2.5 py-1 text-[10px] text-slate-400 sm:flex"
        >
          <span class="h-1.5 w-1.5 rounded-full bg-emerald-400" />
          deepseek-chat
        </span>
        <span
          class="flex items-center gap-1.5 rounded-full border border-brand-400/20 bg-brand-400/10 px-2.5 py-1 text-[10px] text-brand-400"
        >
          AST 沙箱已启用
        </span>
      </div>
    </header>

    <!-- 消息流 -->
    <div ref="scrollRef" class="min-h-0 flex-1 overflow-y-auto px-4 py-6 sm:px-8">
      <div class="mx-auto flex w-full max-w-3xl flex-col gap-6">
        <div
          v-for="message in messages"
          :key="message.id"
          class="flex gap-3"
          :class="message.role === 'user' ? 'flex-row-reverse' : ''"
        >
          <!-- 头像 -->
          <div
            class="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-[11px] font-semibold"
            :class="
              message.role === 'user'
                ? 'bg-white/10 text-slate-300'
                : 'bg-gradient-to-br from-brand-400 to-indigo-500 text-ink-950'
            "
          >
            {{ message.role === 'user' ? '我' : 'AI' }}
          </div>

          <div class="min-w-0 max-w-[85%]" :class="message.role === 'user' ? 'text-right' : ''">
            <!-- 用户气泡 -->
            <div
              v-if="message.role === 'user'"
              class="inline-block whitespace-pre-wrap break-words rounded-2xl rounded-tr-sm bg-gradient-to-br from-brand-500/90 to-indigo-500/90 px-4 py-2.5 text-[13px] leading-relaxed text-white shadow-lg shadow-brand-500/10"
            >
              {{ message.content }}
            </div>

            <!-- AI 气泡 -->
            <div
              v-else
              class="rounded-2xl rounded-tl-sm border border-white/5 bg-white/[0.035] px-4 py-3 text-left"
              :class="message.error ? 'border-rose-400/20 bg-rose-400/[0.06]' : ''"
            >
              <div class="markdown-body" v-html="renderMarkdown(message.content)" />

              <!-- SQL 面板 -->
              <div v-if="message.sql" class="mt-3 overflow-hidden rounded-xl border border-white/10 bg-[#040812]">
                <div class="flex items-center justify-between border-b border-white/5 px-3 py-2">
                  <span class="font-mono text-[10px] uppercase tracking-widest text-slate-500">
                    final sql · limit 100
                  </span>
                  <button
                    type="button"
                    class="flex items-center gap-1 rounded-md px-1.5 py-1 text-[10px] text-slate-500 transition hover:bg-white/5 hover:text-slate-300"
                    @click="copySql(message.sql)"
                  >
                    <el-icon :size="12"><CopyDocument /></el-icon>
                    复制
                  </button>
                </div>
                <pre class="max-h-56 overflow-auto px-3 py-2.5 font-mono text-[11.5px] leading-relaxed text-slate-300"><code>{{ message.sql }}</code></pre>
              </div>

              <!-- 图表装配 -->
              <EChartsWidget v-if="message.chartSpec" :spec="message.chartSpec" />
            </div>
          </div>
        </div>

        <!-- 加载态 -->
        <div v-if="loading" class="flex gap-3">
          <div
            class="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-gradient-to-br from-brand-400 to-indigo-500 text-[11px] font-semibold text-ink-950"
          >
            AI
          </div>
          <div class="flex items-center gap-2 rounded-2xl rounded-tl-sm border border-white/5 bg-white/[0.035] px-4 py-3">
            <span class="flex gap-1">
              <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-brand-400 [animation-delay:-0.3s]" />
              <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-brand-400 [animation-delay:-0.15s]" />
              <span class="h-1.5 w-1.5 animate-bounce rounded-full bg-brand-400" />
            </span>
            <span class="text-[11px] text-slate-500">正在召回 Schema 并生成 SQL…</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 输入区 -->
    <footer class="shrink-0 border-t border-white/5 bg-ink-900/50 px-4 py-4 backdrop-blur-xl sm:px-6">
      <div class="mx-auto w-full max-w-3xl">
        <div
          class="composer-shell flex items-end gap-2 rounded-2xl border border-white/10 bg-ink-800/80 px-3 py-2.5 transition"
        >
          <textarea
            v-model="input"
            rows="1"
            :disabled="loading"
            placeholder="用自然语言提问，例如：统计最近 30 天各渠道的订单金额"
            class="max-h-28 min-h-[40px] flex-1 resize-none bg-transparent px-2 py-2 text-[13px] leading-relaxed text-slate-200 placeholder:text-slate-600 focus:outline-none disabled:opacity-50"
            @keydown.enter.exact.prevent="handleSend"
          />
          <button
            type="button"
            class="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-gradient-to-br from-brand-400 to-indigo-500 text-ink-950 transition hover:brightness-110 disabled:cursor-not-allowed disabled:opacity-40"
            :disabled="loading || !input.trim()"
            @click="handleSend"
          >
            <el-icon :size="17"><Promotion /></el-icon>
          </button>
        </div>
        <p class="mt-2 text-center text-[10px] text-slate-600">
          Enter 发送 · Shift + Enter 换行 · 所有 SQL 均经 AST 安全校验并自动 LIMIT 100
        </p>
      </div>
    </footer>
  </section>
</template>
