import axios from 'axios'
import { ElMessage } from 'element-plus'

/** 与 docs/API.md §1.2 对齐的统一响应体 */
export interface ApiResponse<T> {
  code: number
  message: string
  data: T
  traceId: string
  timestamp: string
}

export type ChartType = 'line' | 'bar' | 'pie' | 'stat' | 'table'

/** POST /api/bi/gen-sql 返回数据 */
export interface GenSqlResponse {
  intent: 'DATA' | 'CHAT' | 'ANSWER' | 'WRITE'
  question: string
  reply: string | null
  generatedSql: string | null
  safeSql: string | null
  chartType: string | null
  xAxis: string | null
  yAxis: string | null
  columns: string[]
  rows: unknown[][]
  rowCount: number
  elapsedMs: number
  executionStatus: 'SUCCESS' | 'FAILED' | 'CHAT' | 'ANSWERED' | 'PENDING_AUTH'
  executionMessage: string
  matchedTables: string[]
  schemaDegraded: boolean
  retryCount: number
  historyId: number | null
  sessionId: string | null
  insights: string | null
  riskLevel: string | null
  riskMessage: string | null
  authToken: string | null
}

export interface SchemaColumn {
  columnName: string
  dataType: string
  comment: string
}

export interface SchemaTable {
  tableName: string
  tableComment: string
  columns: SchemaColumn[]
}

export interface HistoryItem {
  id: number
  question: string
  chartType: string | null
  createTime: string
  sessionId: string | null
}

export interface HistoryDetail {
  id: number
  question: string
  sql: string | null
  chartType: string | null
  columns: string[]
  rows: unknown[][]
  rowCount: number
  elapsedMs: number
  createTime: string
  sessionId: string | null
  insights: string | null
}

export interface ChartSeries {
  name: string
  data: number[]
}

/** 前端图表装配描述（由真实结果集构建） */
export interface ChartSpec {
  type: ChartType
  title: string
  categories: string[]
  series: ChartSeries[]
  unit?: string
}

const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? '',
  timeout: 120_000,
  headers: { 'Content-Type': 'application/json' },
})

http.interceptors.response.use(
  (response) => response,
  (error) => {
    const message =
      (error?.response?.data as { message?: string } | undefined)?.message ??
      error?.message ??
      '网络请求失败，请稍后重试'
    ElMessage.error(message)
    return Promise.reject(new Error(message))
  },
)

async function unwrap<T>(promise: Promise<{ data: ApiResponse<T> }>): Promise<T> {
  const { data } = await promise
  if (data.code !== 0) {
    ElMessage.error(data.message || '请求失败')
    throw new Error(data.message || '请求失败')
  }
  return data.data
}

/** 自然语言 → 安全 SQL → 真实执行结果（携带会话上下文） */
export function genSql(question: string, sessionId?: string): Promise<GenSqlResponse> {
  return unwrap(http.post<ApiResponse<GenSqlResponse>>('/api/bi/gen-sql', { question, sessionId }))
}

/** 管理员授权后执行写操作 */
export function executeAuthorized(token: string): Promise<{
  success: boolean
  message: string
  affectedRows: number
}> {
  return unwrap(
    http.post<ApiResponse<{ success: boolean; message: string; affectedRows: number }>>(
      '/api/bi/execute-authorized',
      { token },
    ),
  )
}

/** 当前库真实 Schema 树 */
export function fetchSchema(): Promise<SchemaTable[]> {
  return unwrap(http.get<ApiResponse<SchemaTable[]>>('/api/bi/schema'))
}

/** 历史会话列表 */
export function fetchHistory(limit = 20): Promise<HistoryItem[]> {
  return unwrap(http.get<ApiResponse<HistoryItem[]>>('/api/bi/history', { params: { limit } }))
}

/** 历史会话详情（含真实结果集） */
export function fetchHistoryDetail(id: number): Promise<HistoryDetail> {
  return unwrap(http.get<ApiResponse<HistoryDetail>>(`/api/bi/history/${id}`))
}
