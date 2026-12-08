<template>
  <!--
    WarningSummaryCards 预警信息查询 · 四色统计卡
    ===============================================================
    蓝 / 黄 / 橙 / 红 四档 + 合计，数据来自 `GET /land/stat/warning/summary`。

    ★ 为什么以「固定四档」为骨架去后端结果里取数（而不是直接遍历 byLevel）：
      契约 §5.2 要求 byLevel 四档齐全，但那是后端承诺；前端一旦直接渲染后端数组，
      某个等级被停用或接口只返回有数据的档位时，卡片会从五格变四格 → **跳色、版面抖动**，
      用户会以为「这一档这次不存在」。固定骨架 + 缺项补 0，版面与颜色语义都恒定。

    ★ 颜色取 `--screen-level-*`（与首页看板同一套令牌），见 ./level-tones.less。

    ★ 无障碍：卡片本身是「标签 + 数值」两个真实文本节点，颜色不是唯一线索；
      数值异步变化时用一个视觉隐藏的 role="status" 播报完整语义（不是只报一个裸数字）。
  -->
  <!--
    ★ strip 模式（2026-12-01）：只画一条紧凑指标条，给下方「结果抽屉」的标题行用。
      右抽屉要装 7 个筛选条件，指标再占一块面板就会把条件区压扁
      （用户反馈「筛选条件只剩地块名称」）。两行一格、色值照旧。
  -->
  <div v-if="strip" class="warning-strip" :class="{ 'is-loading': loading }" role="group" aria-label="预警等级统计">
    <span
      v-for="card in cards"
      :key="card.key"
      class="warning-strip__item"
      :class="card.toneClass"
      :title="`${card.label}：${card.count} 条`"
    >
      <em class="warning-strip__label">{{ card.label }}</em>
      <b class="warning-strip__value">{{ card.count }}<i>条</i></b>
    </span>
    <span class="warning-strip__foot">
      <template v-if="loading">统计中…</template>
      <template v-else-if="calcTime">统计时间 {{ calcTime }}</template>
    </span>
    <span class="warning-cards__sr-only" role="status" aria-live="polite" aria-atomic="true">
      {{ announceText }}
    </span>
  </div>

  <div v-else class="warning-cards">
    <div class="warning-cards__row" role="group" aria-label="预警等级统计">
      <div
        v-for="card in cards"
        :key="card.key"
        class="warning-cards__card"
        :class="card.toneClass"
      >
        <span class="warning-cards__label">{{ card.label }}</span>
        <span class="warning-cards__value">
          {{ card.count }}<em>条</em>
        </span>
      </div>
    </div>

    <p class="warning-cards__foot">
      <template v-if="loading">正在统计…</template>
      <template v-else-if="calcTime">统计时间：{{ calcTime }}</template>
      <template v-else>暂无统计结果</template>
    </p>

    <p class="warning-cards__sr-only" role="status" aria-live="polite" aria-atomic="true">
      {{ announceText }}
    </p>
  </div>
</template>

<script>
import { WARNING_LEVEL_SLOTS, levelToneClass } from './constants'

export default {
  name: 'WarningSummaryCards',
  props: {
    /** 紧凑指标条模式：给下方结果抽屉的标题行用（不占版面高度） */
    strip: { type: Boolean, default: false },
    /** `/summary` 的 byLevel：[{ levelId, levelCode, levelName, count }] */
    byLevel: { type: Array, default: () => [] },
    /** `/summary` 的 total（允许字符串：后端若把总数序列化成字符串也不该报警告） */
    total: { type: [Number, String], default: 0 },
    /** `/summary` 的 calcTime（本轮统计对应的重算时刻） */
    calcTime: { type: String, default: '' },
    loading: { type: Boolean, default: false }
  },
  computed: {
    cards () {
      const byLevel = this.byLevel || []
      const list = WARNING_LEVEL_SLOTS.map((slot) => {
        // 按 levelCode 匹配（不用 levelId：等级被重建后 id 会变，code 是稳定的着色语义）
        const hit = byLevel.filter((item) => String(item && item.levelCode).toLowerCase() === slot.code)[0]
        return {
          key: slot.code,
          label: (hit && hit.levelName) || slot.label,
          count: Number((hit && hit.count) || 0),
          toneClass: levelToneClass(slot.code)
        }
      })
      list.push({ key: 'total', label: '合计', count: Number(this.total || 0), toneClass: 'is-total' })
      return list
    },
    announceText () {
      const parts = this.cards
        .filter((card) => card.key !== 'total')
        .map((card) => `${card.label}${card.count}条`)
        .join('、')
      return `预警统计已更新：共 ${this.total || 0} 条${parts ? '，' + parts : ''}`
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';
@import './level-tones.less';

/*
 * 紧凑指标条（strip 模式）：挂在下方面板/抽屉的标题行里，高度约 30px。
 * 两行一格（等级名上、条数下），色值仍走 --screen-level-*（.warning-level-tones()）。
 */
.warning-strip {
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
    padding: 0 12px;
    border-left: 1px solid var(--screen-border-soft);
    .warning-level-tones();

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
    color: inherit;
    font-variant-numeric: tabular-nums;
    white-space: nowrap;

    i {
      margin-left: 2px;
      font-size: 10px;
      font-style: normal;
      font-weight: 400;
      color: var(--screen-text-mute);
    }
  }

  /* 合计不着等级色：与四档区分开（同卡片模式的处理） */
  &__item.is-total {
    color: var(--screen-text);
  }

  &__foot {
    flex: 0 0 auto;
    align-self: center;
    margin-left: auto;
    padding-left: 12px;
    font-size: 10px;
    color: var(--screen-text-mute);
    white-space: nowrap;
  }
}

.warning-cards {
  display: flex;
  flex-direction: column;
  gap: 6px;

  /*
   * 五格（蓝/黄/橙/红 + 合计）跟随面板实际宽度换行：本组件现在放在右抽屉里
   * （宽 320~620 可拖），写死 5 列在 320px 下会把每格压到 60px，「统计时间」
   * 那行也会被卡片挤掉。auto-fill 让它自己排成 2~5 列。
   */
  &__row {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(112px, 1fr));
    gap: var(--screen-space-2);
  }

  &__card {
    display: flex;
    flex-direction: column;
    gap: 2px;
    padding: var(--screen-space-2) var(--screen-space-3);
    .screen-glass();
    // 左侧语气条：与数值颜色一起构成非颜色单一线索（色弱用户也能分档）
    border-left: 3px solid currentColor;
    .warning-level-tones();
  }

  &__label {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-sub);
    .screen-ellipsis();
  }

  &__value {
    .screen-number-font(var(--screen-font-number-sm), 700);
    color: inherit;

    em {
      margin-left: 3px;
      font-family: var(--screen-font-family);
      font-size: var(--screen-font-xs);
      font-style: normal;
      font-weight: 400;
      color: var(--screen-text-mute);
    }
  }

  /* 合计卡不着等级色：它是「总量」，用主文本色与四档区分开 */
  &__card.is-total {
    color: var(--screen-text);
  }

  &__foot {
    margin: 0;
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  /* 视觉隐藏但可被读屏读到（数值播报用） */
  &__sr-only {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    margin: -1px;
    overflow: hidden;
    clip: rect(0, 0, 0, 0);
  }
}
</style>
