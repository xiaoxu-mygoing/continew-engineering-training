<template>
  <section ref="panel" class="training-dashboard" aria-label="实时资料看板">
    <header class="dashboard-header">
      <div>
        <h2>实时资料看板</h2>
        <p>当前账号 · 个人资料与索引状态</p>
      </div>
      <div class="dashboard-actions">
        <a-button type="outline" :loading="loading" @click="refresh">刷新</a-button>
        <a-button type="outline" :disabled="!snapshot" :loading="exporting" @click="download">
          导出 Excel
        </a-button>
        <a-button type="primary" @click="toggle()">{{ isFullscreen ? '退出全屏' : '全屏' }}</a-button>
      </div>
    </header>

    <div class="live-status" role="status" :data-transport="transport">
      <span class="status-dot" />
      <span>{{ statusText }}</span>
      <time v-if="update" :datetime="new Date(update.observedAt).toISOString()">
        数据时间 {{ clock.format(update.observedAt) }}
      </time>
    </div>

    <template v-if="snapshot">
      <dl class="metric-grid">
        <div v-for="metric in metrics" :key="metric.label" class="metric">
          <dt>{{ metric.label }}</dt>
          <dd>{{ metric.value }}<small v-if="metric.unit">{{ metric.unit }}</small></dd>
        </div>
      </dl>

      <div class="chart-grid">
        <article class="chart-panel">
          <h3>索引状态</h3>
          <Chart v-if="snapshot.documentCount" :option="indexChart" height="188px" aria-hidden="true" />
          <div v-else class="chart-empty">上传资料后显示索引状态</div>
          <table class="index-legend">
            <caption class="sr-only">普通 RAG 与 GraphRAG 索引状态明细</caption>
            <thead>
              <tr><th scope="col">状态</th><th scope="col">RAG</th><th scope="col">GraphRAG</th></tr>
            </thead>
            <tbody>
              <tr v-for="item in states" :key="item.key">
                <th scope="row"><i :style="{ background: item.color }" />{{ item.label }}</th>
                <td>{{ snapshot.rag[item.key] }}</td>
                <td>{{ snapshot.graph[item.key] }}</td>
              </tr>
            </tbody>
          </table>
        </article>
        <article class="chart-panel">
          <h3>文件类型</h3>
          <div v-if="snapshot.documentCount" class="format-chart">
            <Chart :option="fileChart" height="212px" aria-hidden="true" />
            <div class="donut-count">
              <strong>{{ number.format(snapshot.documentCount) }}</strong>
              <span>份资料</span>
            </div>
          </div>
          <div v-else class="chart-empty">当前没有资料</div>
          <ul class="format-legend">
            <li v-for="item in formats" :key="item.name">
              <span><i :style="{ background: item.color }" />{{ item.name }}</span>
              <strong>{{ item.value }}</strong>
            </li>
          </ul>
        </article>
      </div>
    </template>
    <div v-else class="dashboard-empty">
      <template v-if="failed">
        <p>暂时无法读取资料统计</p>
        <a-button type="outline" @click="refresh">重试</a-button>
      </template>
      <a-spin v-else tip="正在读取资料统计" />
    </div>
  </section>
</template>

<script setup lang="ts">
import { useFullscreen } from '@vueuse/core'
import { use } from 'echarts/core'
import { BarChart, PieChart } from 'echarts/charts'
import { GridComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsOption } from 'echarts'
import { useTrainingDashboard } from './useTrainingDashboard'
import Chart from '@/components/Chart/index.vue'
import { exportTrainingDashboard } from '@/apis/training/dashboard'
import { useDownload } from '@/hooks'
import { formatFileSize } from '@/utils'

use([BarChart, PieChart, GridComponent, TooltipComponent, CanvasRenderer])

const panel = ref<HTMLElement>()
const { isFullscreen, toggle } = useFullscreen(panel)
const { update, transport, failed, loading, refresh } = useTrainingDashboard()
const snapshot = computed(() => update.value?.snapshot)
const exporting = ref(false)
const number = new Intl.NumberFormat('zh-CN')
const clock = new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
const statusText = computed(() => failed.value
  ? '数据暂不可用'
  : { live: '实时更新', connecting: '连接中', fallback: '定时刷新' }[transport.value])
const states = [
  { key: 'ready', label: '可问答', color: '#54d8b1' },
  { key: 'pending', label: '建立中', color: '#8da7ff' },
  { key: 'failed', label: '失败', color: '#fb8b87' },
  { key: 'disabled', label: '未启用', color: '#586884' },
] as const
const fileTypes = [
  { key: 'txt', name: 'TXT', color: '#63b7ff' },
  { key: 'pdf', name: 'PDF', color: '#56d8ad' },
  { key: 'docx', name: 'DOCX', color: '#ae9fff' },
  { key: 'other', name: '其他', color: '#8191ad' },
] as const

const metrics = computed(() => {
  const data = snapshot.value
  if (!data) return []
  return [
    { label: '资料总量', value: number.format(data.documentCount), unit: '份' },
    { label: '占用空间', value: formatFileSize(data.totalBytes) },
    { label: 'RAG 可问答', value: number.format(data.rag.ready), unit: '份' },
    { label: 'GraphRAG 可问答', value: number.format(data.graph.ready), unit: '份' },
  ]
})

const formats = computed(() =>
  fileTypes.map((item) => ({ ...item, value: snapshot.value?.fileTypes[item.key] ?? 0 })))

const indexChart = computed<EChartsOption>(() => ({
  grid: { top: 14, right: 14, bottom: 12, left: 8, containLabel: true },
  tooltip: { trigger: 'axis', confine: true, axisPointer: { type: 'shadow' } },
  xAxis: {
    type: 'value',
    minInterval: 1,
    axisLabel: { color: '#acbdd7' },
    splitLine: { lineStyle: { color: '#293954', type: 'dashed' } },
  },
  yAxis: {
    type: 'category',
    data: ['GraphRAG', 'RAG'],
    axisTick: { show: false },
    axisLine: { show: false },
    axisLabel: { color: '#e9efff' },
  },
  series: states.map((item) => ({
    type: 'bar',
    name: item.label,
    stack: 'status',
    barMaxWidth: 27,
    itemStyle: { color: item.color },
    data: [snapshot.value?.graph[item.key] ?? 0, snapshot.value?.rag[item.key] ?? 0],
  })),
}))

const fileChart = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'item', confine: true, valueFormatter: (value) => `${value} 份` },
  series: [{
    type: 'pie',
    radius: ['61%', '83%'],
    avoidLabelOverlap: true,
    stillShowZeroSum: false,
    label: { show: false },
    itemStyle: { borderColor: '#14213a', borderWidth: 3, borderRadius: 5 },
    data: formats.value.map((item) => ({ name: item.name, value: item.value, itemStyle: { color: item.color } })),
  }],
}))

async function download() {
  exporting.value = true
  try {
    await useDownload(exportTrainingDashboard, '资料看板统计.xlsx')
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.training-dashboard {
  box-sizing: border-box;
  overflow: auto;
  min-height: 650px;
  padding: clamp(16px, 3vw, 30px);
  border: 1px solid #24334d;
  border-radius: 12px;
  background: #0e192e;
  color: #eaf0fd;
}

.training-dashboard:fullscreen {
  border: 0;
  border-radius: 0;
  padding: clamp(20px, 4vw, 70px);
}

.dashboard-header,
.dashboard-actions,
.live-status {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.dashboard-header { justify-content: space-between; gap: 18px; }
.dashboard-header h2 { margin: 0; font-size: clamp(24px, 3vw, 36px); font-weight: 650; }
.dashboard-header p { margin: 6px 0 0; color: #acbdd7; }
.dashboard-actions { gap: 8px; }
.dashboard-actions :deep(.arco-btn-outline) {
  color: #dceaff;
  border-color: #4b698e;
  background: #1d2e49;
}
.dashboard-actions :deep(.arco-btn-outline:not(.arco-btn-disabled):hover) {
  color: #fff;
  border-color: #79a8ea;
  background: #29446b;
}

.live-status { min-height: 22px; gap: 8px; margin: 18px 0 20px; color: #bfd4ee; font-size: 13px; }
.live-status time { margin-left: auto; font-variant-numeric: tabular-nums; }
.status-dot { width: 8px; height: 8px; border-radius: 50%; background: #f0be72; }
.live-status[data-transport="live"] .status-dot { background: #54d8b1; }

.metric-grid,
.chart-grid { display: grid; gap: 14px; }
.metric-grid { grid-template-columns: repeat(4, minmax(0, 1fr)); margin: 0 0 14px; }
.chart-grid { grid-template-columns: minmax(0, 1.55fr) minmax(0, 1fr); }

.metric,
.chart-panel {
  min-width: 0;
  border: 1px solid #2b3c58;
  border-radius: 9px;
  background: #14213a;
  padding: 17px 19px;
}

.metric dt { color: #bccee7; font-size: 13px; }
.metric dd { margin: 8px 0 0; font-size: clamp(22px, 3vw, 34px); font-weight: 650; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.metric small { margin-left: 6px; color: #bacce7; font-size: 13px; font-weight: 400; }
.chart-panel h3 { margin: 0 0 7px; font-size: 17px; }
.chart-panel { overflow: hidden; }
.chart-empty, .dashboard-empty { display: grid; place-content: center; gap: 12px; text-align: center; min-height: 188px; color: #bacce7; }
.dashboard-empty { min-height: 410px; }

.index-legend { margin-top: 4px; width: 100%; border-collapse: collapse; font-size: 13px; color: #cad8ed; }
.index-legend th,
.index-legend td { text-align: left; padding: 7px 4px; border-top: 1px solid #2b3c58; font-variant-numeric: tabular-nums; }
.index-legend th { font-weight: 500; }
.index-legend i,
.format-legend i { display: inline-block; width: 8px; height: 8px; margin-right: 7px; border-radius: 2px; }

.format-chart { position: relative; }
.donut-count { position: absolute; inset: 0; display: grid; place-content: center; text-align: center; pointer-events: none; }
.donut-count strong { font-size: 28px; line-height: 1.2; }
.donut-count span { color: #bacce7; font-size: 12px; }
.format-legend { list-style: none; padding: 0; margin: 2px 0 0; color: #cad8ed; font-size: 13px; }
.format-legend li { display: flex; justify-content: space-between; align-items: center; padding: 8px 4px; border-top: 1px solid #2b3c58; }

.sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }

@media (max-width: 900px) {
  .metric-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 720px) {
  .chart-grid { grid-template-columns: minmax(0, 1fr); }
  .live-status time { margin-left: 0; }
}
</style>
