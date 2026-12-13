import http from '@/utils/http'

export interface IndexCounts {
  ready: number
  pending: number
  failed: number
  disabled: number
}

export interface DashboardUpdate {
  observedAt: number
  snapshot: {
    documentCount: number
    totalBytes: number
    rag: IndexCounts
    graph: IndexCounts
    fileTypes: { txt: number, pdf: number, docx: number, other: number }
  }
}

const base = '/training/dashboard'
export const fetchTrainingDashboard = (signal: AbortSignal) =>
  http.get<DashboardUpdate>(base, undefined, { signal, timeout: 8000, quiet: true })

export const exportTrainingDashboard = () => http.download(`${base}/export`)
