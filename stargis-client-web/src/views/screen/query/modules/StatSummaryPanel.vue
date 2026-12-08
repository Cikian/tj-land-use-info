<template>
  <!--
    StatSummaryPanel 分析结果（查询统计 · 两个数据集共用）「面板形态」
    --------------------------------
    ★ 2026-12-01 起页面上的指标用的是 StatMetricStrip（挂在下方结果抽屉的
      标题行里，不占版面高度）。本组件保留为**面板形态**的备选：哪天要让指标
      单独占一块面板（例如窄屏把右抽屉收起后的一屏汇总），直接换回它即可，
      数值格式化与它共用 constants.js 的 metricText，不会出现两套写法。

    高保真 `查询统计.html` 的「分析结果」是两列（字段名 / 字段值）的一长串指标；
    这里用「标签 + 数值」的小格子铺成自适应列，指标顺序与旧面板一致
    （指标定义在 views/screen/query/constants.js，顺序改了就是版面改了）。

    ★ 指标值全部来自后端 `StatSummaryVO`，前端**只做格式化与拼单位**：
      不在前端算比率、不在前端求和 —— 页面上的数、Excel 里的数、首页看板的数
      必须同源，否则中心对账时会出现「同一个指标三个值」。
  -->
  <screen-panel class="stat-summary" title="分析结果" scrollable>

    <div v-if="loading" class="stat-summary__loading">
      <screen-loading inline text="正在统计…" />
    </div>

    <div v-else class="stat-summary__grid">
      <div v-for="metric in metrics" :key="metric.key" class="stat-summary__item">
        <span class="stat-summary__label">{{ metric.label }}</span>
        <span class="stat-summary__value">
          <b>{{ display(metric) }}</b>
          <em v-if="unitOf(metric)">{{ unitOf(metric) }}</em>
        </span>
      </div>
    </div>
  </screen-panel>
</template>

<script>
import { ScreenIcon, ScreenLoading, ScreenPanel } from '@/components/screen'
import { metricText, metricUnitText } from '../constants'

export default {
  name: 'StatSummaryPanel',
  components: { ScreenIcon, ScreenLoading, ScreenPanel },
  props: {
    /** 指标定义：[{ key, label, unit, percent?, precision? }] */
    metrics: { type: Array, default: () => [] },
    /** 后端 StatSummaryVO */
    summary: { type: Object, default: () => ({}) },
    loading: { type: Boolean, default: false }
  },
  methods: {
    /**
     * 数值文本。格式化收口在 constants.js 的 metricText（与底抽屉标题行的
     * StatMetricStrip 同一份），这里只做转发。
     */
    display (metric) {
      return metricText(metric, this.summary)
    },
    unitOf (metric) {
      return metricUnitText(metric)
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.stat-summary {
  &__hint {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  &__loading {
    display: flex;
    align-items: center;
    justify-content: center;
    min-height: 120px;
  }

  /*
   * 指标格子：列数跟随面板实际宽度（auto-fill），不再写死 4 列。
   * ★ 本面板现在放在右抽屉里（宽 320~620 可拖），写死 4 列在 320px 下会把
   *   「配套项目名称为空」这类长标签压成两行；auto-fill 让它自己从 3 列退到 2 列，
   *   拖宽后自动回到 4 列，不需要再加一套断点。
   */
  &__grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(112px, 1fr));
    gap: 6px 8px;
  }

  /* 右抽屉里要装 11~12 个指标，格子比原来的 8/10 内边距紧一档：4 行指标刚好
     落在 42% 的高度上限里，不出现「半张卡被切断」的观感 */
  &__item {
    display: flex;
    flex-direction: column;
    gap: 2px;
    padding: 4px 8px;
    background: var(--screen-elevate);
    border: 1px solid var(--screen-border);
    border-radius: var(--screen-radius-sm);
  }

  &__label {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-sub);
    .screen-ellipsis();
  }

  &__value {
    display: flex;
    align-items: baseline;
    gap: 4px;
    font-family: var(--screen-font-number, inherit);

    b {
      font-size: 16px;
      font-weight: 600;
      color: var(--screen-text);
      line-height: 1.1;
    }

    em {
      font-size: var(--screen-font-xs);
      font-style: normal;
      color: var(--screen-text-mute);
    }
  }
}
</style>
