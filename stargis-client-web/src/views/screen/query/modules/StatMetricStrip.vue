<template>
  <!--
    StatMetricStrip 「分析结果」指标条（查询统计 · 两个数据集共用）
    ==================================================================
    ★ 为什么不再是带标题的统计面板（2026-12-01 改）：
      指标面板原先放在右侧抽屉的条件面板下方，与「检索条件」抢同一块高度 ——
      1080 画布下右抽屉只有约 606 高，5~13 个条件 + 11~12 个指标必然有一边被压扁
      （用户实测「筛选条件只剩一个」）。指标本来就是**结果**，改成一条紧凑的
      指标条挂在下方「结果抽屉」的标题行里：条件区独占右抽屉，指标与结果表同处
      一个抽屉，且不占表格高度。

    ★ 两行一格（标签上、数值下）而不是一行排开：一行排 11 个指标还要带标签，
      1200 宽的标题行装不下，最后两个会被裁掉；两行一格总宽约 640，稳过。

    ★ 指标值全部来自后端 `StatSummaryVO`，前端只做格式化与拼单位（口径见
      constants.js 的 metricText），不在前端算比率、不在前端求和。
  -->
  <div class="stat-strip" role="group" :aria-label="ariaLabel" :class="{ 'is-loading': loading }">
    <span
      v-for="metric in metrics"
      :key="metric.key"
      class="stat-strip__item"
      :title="`${metric.label}：${valueText(metric)}${unitText(metric)}`"
    >
      <em class="stat-strip__label">{{ metric.label }}</em>
      <b class="stat-strip__value">
        {{ valueText(metric) }}<i v-if="unitText(metric)" class="stat-strip__unit">{{ unitText(metric) }}</i>
      </b>
    </span>
  </div>
</template>

<script>
import { metricText, metricUnitText } from '../constants'

export default {
  name: 'StatMetricStrip',
  props: {
    /** 指标定义：[{ key, label, unit, percent?, precision? }] */
    metrics: { type: Array, default: () => [] },
    /** 后端 StatSummaryVO */
    summary: { type: Object, default: () => ({}) },
    loading: { type: Boolean, default: false },
    /** 读屏用的分组标签（两套指标口径不同，标签跟着页签走） */
    ariaLabel: { type: String, default: '分析结果' }
  },
  methods: {
    valueText (metric) {
      return metricText(metric, this.summary)
    },
    unitText (metric) {
      return metricUnitText(metric)
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.stat-strip {
  display: flex;
  align-items: stretch;
  height: 100%;
  min-width: 0;
  overflow: hidden;

  &.is-loading {
    opacity: 0.55;
  }

  &__item {
    flex: 0 0 auto;
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 1px;
    padding: 0 10px;
    // 相邻指标之间一条细分割线：比加间距更省横向空间，也比什么都看不出来
    border-left: 1px solid var(--screen-border-soft);

    &:first-child {
      padding-left: 0;
      border-left: 0;
    }
  }

  &__label {
    font-size: 10px;
    font-style: normal;
    line-height: 12px;
    color: var(--screen-text-mute);
    white-space: nowrap;
  }

  &__value {
    font-size: 15px;
    font-weight: 600;
    line-height: 16px;
    color: var(--screen-text);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
  }

  &__unit {
    margin-left: 2px;
    font-size: 10px;
    font-style: normal;
    font-weight: 400;
    color: var(--screen-text-mute);
  }
}
</style>
