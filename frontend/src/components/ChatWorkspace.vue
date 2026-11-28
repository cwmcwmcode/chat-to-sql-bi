<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import { ElMessage } from 'element-plus'
import { CopyDocument, Menu, Promotion } from '@element-plus/icons-vue'
import { executeAuthorized, genSql } from '../api/bi'
import type { ChartSpec, ChartType, GenSqlResponse, HistoryDetail } from '../api/bi'
import EChartsWidget from './EChartsWidget.vue'

interface PendingAuth {
  token: string
  sql: string
  riskLevel: string
  riskMessage: string
}

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  sql?: string
  chartSpec?: ChartSpec
  insights?: string
  pendingAuth?: PendingAuth
  authResolved?: boolean
  executionStatus?: string
  matchedTables?: string[]
  error?: boolean
}

const props = defineProps<{
  activeSessionId: string
  sessionId: string
  historyDetail: HistoryDetail | null
}>()
const emit = defineEmits<{
  (event: 'toggle-sidebar'): void
  (event: 'history-updated'): void
}>()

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

function normalizeChartType(raw?: string | null): ChartType | null {
  if (!raw) {
    return null
  }
  const allowed: ChartType[] = ['line', 'bar', 'pie', 'stat', 'table']
  return allowed.includes(raw as ChartType) ? (raw as ChartType) : null
}

/**
 * 用真实结果集装配图表：backend 返回 columns / rows / xAxis / yAxis / chartType。
 */
function buildChartSpec(
  type: ChartType,
  columns: string[],
  rows: unknown[][],
  xAxisRaw?: string | null,
  yAxisRaw?: string | null,
): ChartSpec | undefined {
  if (!columns.length || !rows.length) {
    return undefined
  }
  const xIndex = resolveIndex(xAxisRaw, columns, 0)
  const yIndices = resolveYIndices(yAxisRaw, columns)
  const categories = rows.map((row) => formatCell(row[xIndex]))
  const series = yIndices.map((index) => ({
    name: columns[index],
    data: rows.map((row) => {
      const value = Number(row[index])
      return Number.isFinite(value) ? value : 0
    }),
  }))
  if (series.length === 0) {
    return undefined
  }
  return {
    type,
    title: type === 'pie' ? '占比分析' : type === 'line' ? '趋势分析' : '查询结果',
    categories,
    series,
  }
}

function resolveIndex(raw: string | null | undefined, columns: string[], fallback: number): number {
  if (raw) {
    const found = columns.indexOf(raw.trim())
    if (found >= 0) {
      return found
    }
  }
  return Math.min(fallback, columns.length - 1)
}

function resolveYIndices(raw: string | null | undefined, columns: string[]): number[] {
  if (raw) {
    const indices = raw
      .split(',')
      .map((item) => columns.indexOf(item.trim()))
      .filter((index) => index >= 0)
    if (indices.length > 0) {
      return indices
    }
  }
  return columns.length > 1 ? [1] : [0]
}

function formatCell(value: unknown): string {
  if (value === null || value === undefined) {
    return '未知'
  }
  return String(value)
}

async function scrollToBottom() {
  await nextTick()
  if (scrollRef.value) {
    scrollRef.value.scrollTop = scrollRef.value.scrollHeight
  }
}

function buildAnswerContent(result: GenSqlResponse): string {
  if (result.executionStatus === 'FAILED') {
    return `执行失败：${result.executionMessage}`
  }
  const tables = result.matchedTables?.length
    ? result.matchedTables.map((table) => `\`${table}\``).join('、')
    : '（降级全量 Schema）'
  const retryTip = result.retryCount > 0 ? `\n- 自动纠错：${result.retryCount} 次` : ''
  return `已生成 SQL 并在真实数据库执行成功。\n\n- 命中表：${tables}\n- 返回行数：${result.rowCount}\n- 耗时：${result.elapsedMs} ms${retryTip}`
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
    const result = await genSql(question, props.sessionId)
    if (result.executionStatus === 'PENDING_AUTH') {
      messages.value.push({
        id: crypto.randomUUID(),
        role: 'assistant',
        content: result.executionMessage || '检测到写操作，已拦截并等待管理员授权。',
        sql: result.generatedSql ?? undefined,
        pendingAuth: {
          token: result.authToken ?? '',
          sql: result.generatedSql ?? result.safeSql ?? '',
          riskLevel: result.riskLevel ?? 'HIGH',
          riskMessage: result.riskMessage ?? '该操作将变更数据库内容',
        },
      })
    } else if (result.intent === 'CHAT' || result.intent === 'ANSWER') {
      messages.value.push({
        id: crypto.randomUUID(),
        role: 'assistant',
        content: result.reply || '我是 Chat-to-SQL 数据分析助手，请提出具体的数据分析问题。',
      })
    } else {
      const type = normalizeChartType(result.chartType)
      const chartSpec =
        type && result.executionStatus === 'SUCCESS'
          ? buildChartSpec(type, result.columns, result.rows, result.xAxis, result.yAxis)
          : undefined
      messages.value.push({
        id: crypto.randomUUID(),
        role: 'assistant',
        content: buildAnswerContent(result),
        sql: result.safeSql ?? undefined,
        chartSpec,
        insights: result.insights ?? undefined,
        executionStatus: result.executionStatus,
        matchedTables: result.matchedTables,
        error: result.executionStatus === 'FAILED',
      })
      if (result.executionStatus === 'SUCCESS') {
        emit('history-updated')
      }
    }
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

const authorizingToken = ref('')

async function authorizeWrite(message: ChatMessage) {
  const pending = message.pendingAuth
  if (!pending || message.authResolved || authorizingToken.value) {
    return
  }
  authorizingToken.value = pending.token
  try {
    const result = await executeAuthorized(pending.token)
    message.authResolved = true
    messages.value.push({
      id: crypto.randomUUID(),
      role: 'assistant',
      content: `已授权执行：${result.message}`,
      executionStatus: 'SUCCESS',
    })
    emit('history-updated')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '授权执行失败')
  } finally {
    authorizingToken.value = ''
  }
}

function rejectWrite(message: ChatMessage) {
  if (!message.pendingAuth || message.authResolved) {
    return
  }
  message.authResolved = true
  messages.value.push({
    id: crypto.randomUUID(),
    role: 'assistant',
    content: '已拒绝该写操作，数据库未发生任何变更。',
  })
}

watch(
  [() => props.activeSessionId, () => props.historyDetail],
  ([sessionId, detail]) => {
    input.value = ''
    if (detail && String(detail.id) === sessionId) {
      const type = normalizeChartType(detail.chartType)
      const chartSpec = type ? buildChartSpec(type, detail.columns, detail.rows, null, null) : undefined
      messages.value = [
        { id: `hist-user-${detail.id}`, role: 'user', content: detail.question },
        {
          id: `hist-ai-${detail.id}`,
          role: 'assistant',
          content: `历史会话回放：真实执行返回 ${detail.rowCount} 行，耗时 ${detail.elapsedMs} ms。`,
          sql: detail.sql ?? undefined,
          chartSpec,
          insights: detail.insights ?? undefined,
          executionStatus: 'SUCCESS',
        },
      ]
    } else if (sessionId) {
      messages.value = [welcome]
    }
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

              <!-- 管理员授权确认卡片 -->
              <div
                v-if="message.pendingAuth"
                class="mt-3 rounded-xl border border-rose-400/30 bg-rose-500/[0.07] p-3.5"
              >
                <div class="flex items-center gap-2">
                  <span
                    class="rounded-md bg-rose-500/15 px-2 py-0.5 font-mono text-[10px] font-semibold text-rose-300"
                  >
                    {{ message.pendingAuth.riskLevel }} RISK
                  </span>
                  <span class="text-xs font-medium text-rose-200">管理员授权确认</span>
                </div>
                <p class="mt-2 text-[11.5px] leading-relaxed text-rose-200/80">
                  {{ message.pendingAuth.riskMessage }}
                </p>
                <pre
                  class="mt-2 max-h-40 overflow-auto rounded-lg bg-[#040812] p-2.5 font-mono text-[11px] leading-relaxed text-rose-100/90"
                ><code>{{ message.pendingAuth.sql }}</code></pre>
                <div class="mt-3 flex items-center justify-end gap-2">
                  <button
                    type="button"
                    class="rounded-lg border border-white/10 px-3 py-1.5 text-[11px] text-slate-300 transition hover:bg-white/5 disabled:cursor-not-allowed disabled:opacity-40"
                    :disabled="message.authResolved || !!authorizingToken"
                    @click="rejectWrite(message)"
                  >
                    拒绝
                  </button>
                  <button
                    type="button"
                    class="rounded-lg bg-rose-500 px-3 py-1.5 text-[11px] font-medium text-white transition hover:bg-rose-400 disabled:cursor-not-allowed disabled:opacity-50"
                    :disabled="message.authResolved || !!authorizingToken"
                    @click="authorizeWrite(message)"
                  >
                    {{ authorizingToken ? '执行中…' : '【管理员授权】点击执行' }}
                  </button>
                </div>
                <p class="mt-2 text-[10px] text-slate-500">
                  一次性凭证，5 分钟内有效；拒绝或超时后需重新发起请求。
                </p>
              </div>

              <!-- 💡 业务洞察 -->
              <div
                v-if="message.insights"
                class="mt-3 rounded-xl border border-amber-300/25 bg-amber-400/[0.06] p-3.5"
              >
                <p class="flex items-center gap-1.5 text-xs font-semibold text-amber-200">
                  💡 经营决策与行动建议
                </p>
                <div class="markdown-body mt-1.5 text-[12px]" v-html="renderMarkdown(message.insights)" />
              </div>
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
