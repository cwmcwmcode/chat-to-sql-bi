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

/** 后端 POST /api/bi/gen-sql 的返回数据 */
export interface GenSqlResponse {
  question: string
  generatedSql: string
  safeSql: string
  chartType: ChartType | string
  executionStatus: string
  executionMessage: string
  matchedTables: string[]
  schemaDegraded: boolean
}

export interface ChartSeries {
  name: string
  data: number[]
}

/** 前端图表装配描述（阶段四：后端尚未返回结果集，使用标注为模拟的示意数据） */
export interface ChartSpec {
  type: ChartType
  title: string
  categories: string[]
  series: ChartSeries[]
  unit?: string
  demo?: boolean
}

const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? '',
  timeout: 90_000,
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

/**
 * 调用后端生成安全 SQL。
 *
 * 链路：Schema RAG → 大模型生成 → AST 安全沙箱（自动 LIMIT 100）→ 返回结果。
 */
export async function genSql(question: string): Promise<GenSqlResponse> {
  const { data } = await http.post<ApiResponse<GenSqlResponse>>('/api/bi/gen-sql', { question })
  if (data.code !== 0) {
    ElMessage.error(data.message || '生成 SQL 失败')
    throw new Error(data.message || '生成 SQL 失败')
  }
  return data.data
}
