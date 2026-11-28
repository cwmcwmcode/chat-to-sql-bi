<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts'
import type { ChartSpec } from '../api/bi'

const props = defineProps<{ spec: ChartSpec }>()

const chartRef = ref<HTMLDivElement | null>(null)
const wrapperRef = ref<HTMLDivElement | null>(null)
const palette = ['#2dd4bf', '#818cf8', '#f472b6', '#facc15', '#38bdf8']

let chart: echarts.ECharts | null = null
let observer: ResizeObserver | null = null

const drawable = computed(() => ['bar', 'line', 'pie'].includes(props.spec.type))
const headlineValue = computed(() => props.spec.series[0]?.data[0] ?? 0)

function buildOption(): echarts.EChartsOption {
  const spec = props.spec
  const base: echarts.EChartsOption = {
    color: palette,
    textStyle: { color: '#94a3b8', fontFamily: 'Inter, "PingFang SC", sans-serif' },
    tooltip: { trigger: spec.type === 'pie' ? 'item' : 'axis', confine: true },
    legend: {
      top: 0,
      right: 0,
      textStyle: { color: '#94a3b8', fontSize: 11 },
      icon: 'roundRect',
      itemWidth: 8,
      itemHeight: 8,
    },
    grid: { left: 8, right: 12, top: 36, bottom: 8, containLabel: true },
  }

  if (spec.type === 'pie') {
    return {
      ...base,
      series: [
        {
          type: 'pie',
          radius: ['48%', '74%'],
          center: ['50%', '56%'],
          itemStyle: { borderColor: '#080e1d', borderWidth: 2 },
          label: { color: '#94a3b8', fontSize: 11 },
          data: spec.categories.map((name, index) => ({
            name,
            value: spec.series[0]?.data[index] ?? 0,
          })),
        },
      ],
    }
  }

  const isBar = spec.type === 'bar'
  return {
    ...base,
    xAxis: {
      type: 'category',
      data: spec.categories,
      axisLine: { lineStyle: { color: 'rgba(148,163,184,0.18)' } },
      axisTick: { show: false },
      axisLabel: { color: '#94a3b8', fontSize: 11 },
    },
    yAxis: {
      type: 'value',
      splitLine: { lineStyle: { color: 'rgba(148,163,184,0.1)' } },
      axisLabel: { color: '#94a3b8', fontSize: 11 },
    },
    series: spec.series.map((item, index) => ({
      name: item.name,
      type: isBar ? 'bar' : 'line',
      data: item.data,
      smooth: !isBar,
      barMaxWidth: 30,
      symbolSize: 6,
      itemStyle: {
        color: palette[index % palette.length],
        borderRadius: isBar ? [6, 6, 0, 0] : 0,
      },
      areaStyle: isBar
        ? undefined
        : {
            opacity: 0.16,
            color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
              { offset: 0, color: palette[index % palette.length] },
              { offset: 1, color: 'rgba(5,9,20,0)' },
            ]),
          },
    })),
  }
}

function render() {
  if (!drawable.value || !chartRef.value) {
    return
  }
  if (!chart) {
    chart = echarts.init(chartRef.value, undefined, { renderer: 'canvas' })
  }
  chart.setOption(buildOption(), true)
}

onMounted(async () => {
  await nextTick()
  render()
  if (wrapperRef.value) {
    observer = new ResizeObserver(() => chart?.resize())
    observer.observe(wrapperRef.value)
  }
})

watch(
  () => props.spec,
  async () => {
    await nextTick()
    render()
  },
  { deep: true },
)

onBeforeUnmount(() => {
  observer?.disconnect()
  observer = null
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div
    ref="wrapperRef"
    class="mt-3 overflow-hidden rounded-xl border border-white/10 bg-[#080e1d]/90"
  >
    <div class="flex items-center justify-between gap-2 border-b border-white/5 px-3.5 py-2.5">
      <p class="truncate text-xs font-medium text-slate-300">{{ spec.title }}</p>
      <div class="flex shrink-0 items-center gap-1.5">
        <span
          v-if="spec.demo"
          class="rounded-full border border-amber-400/25 bg-amber-400/10 px-2 py-0.5 text-[10px] text-amber-300"
        >
          模拟数据
        </span>
        <span
          class="rounded-full border border-brand-400/20 bg-brand-400/10 px-2 py-0.5 font-mono text-[10px] uppercase text-brand-400"
        >
          {{ spec.type }}
        </span>
      </div>
    </div>

    <!-- 指标卡 -->
    <div v-if="spec.type === 'stat'" class="flex flex-col items-center justify-center px-4 py-8">
      <p class="font-mono text-2xl font-semibold text-brand-400">
        {{ headlineValue.toLocaleString() }}
        <span v-if="spec.unit" class="ml-1 text-xs font-normal text-slate-500">{{ spec.unit }}</span>
      </p>
      <p class="mt-1 text-[11px] text-slate-500">{{ spec.categories[0] }}</p>
    </div>

    <!-- 明细表格 -->
    <div v-else-if="spec.type === 'table'" class="max-h-64 overflow-auto px-3.5 py-3">
      <table class="w-full border-collapse text-left text-[11px] text-slate-400">
        <thead>
          <tr class="text-slate-500">
            <th class="border-b border-white/10 py-1.5 pr-3 font-medium">指标</th>
            <th
              v-for="category in spec.categories"
              :key="category"
              class="border-b border-white/10 px-3 py-1.5 font-medium"
            >
              {{ category }}
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in spec.series" :key="item.name">
            <td class="border-b border-white/5 py-1.5 pr-3 text-slate-300">{{ item.name }}</td>
            <td
              v-for="(value, index) in item.data"
              :key="`${item.name}-${index}`"
              class="border-b border-white/5 px-3 py-1.5 font-mono"
            >
              {{ value.toLocaleString() }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- ECharts 画布 -->
    <div v-else ref="chartRef" class="h-56 w-full px-1 pb-1" />
  </div>
</template>
