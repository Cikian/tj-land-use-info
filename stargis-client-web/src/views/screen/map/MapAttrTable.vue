<template>
  <!--
    MapAttrTable 地图管理页底部「属性表」里的要素属性表
    ==================================================================
    字段名 / 字段值 两列（复用拾取查询面板的表头、表体、隔行切图），
    原先是地名定位右面板里的内嵌块（MapPlacePanel），现按要求移到底部属性表。
    行数据 rows = [{name, value}]，由页面通过 slot 塞进 ScreenBottomDock。
  -->
  <div class="map-attr-table">
    <div class="map-attr-table__head">
      <img class="map-attr-table__head-bg" :src="hf.pickTableHead" alt="" aria-hidden="true" />
      <span class="map-attr-table__th is-name">字段名</span>
      <span class="map-attr-table__th is-value">字段值</span>
    </div>
    <div class="map-attr-table__body">
      <img class="map-attr-table__body-bg" :src="hf.pickTableBody" alt="" aria-hidden="true" />
      <div
        v-for="(row, index) in rows"
        :key="`${index}-${row.name}`"
        class="map-attr-table__trow"
      >
        <img
          v-if="index % 2 === 0"
          class="map-attr-table__trow-bg"
          :src="hf.tableRow"
          alt=""
          aria-hidden="true"
        />
        <span class="map-attr-table__td is-name" :title="row.name">{{ row.name }}</span>
        <span class="map-attr-table__td is-value" :title="row.value">{{ row.value }}</span>
      </div>
    </div>
  </div>
</template>

<script>
import { hf } from '@/assets/screen-blue'

export default {
  name: 'MapAttrTable',
  props: {
    /** [{name, value}] 行数组 */
    rows: { type: Array, default: () => [] }
  },
  data () {
    return { hf }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.map-attr-table {
  // 铺满属性表内容区：表头 36 高，表体滚动
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;

  &__head {
    position: absolute;
    left: 0;
    right: 0;
    top: 0;
    height: 36px;
  }

  &__head-bg {
    position: absolute;
    left: 0;
    top: 0;
    width: 100%;
    height: 36px;
    display: block;
    pointer-events: none;
  }

  &__th {
    position: absolute;
    top: 8px;
    font-size: var(--screen-font-sm);
    line-height: 20px;
    color: #ffffff;
    white-space: nowrap;

    // 30/360、161/360（设计稿 px → 内容宽百分比）
    &.is-name { left: 8.3333%; }
    &.is-value { left: 44.7222%; }
  }

  &__body {
    position: absolute;
    left: 0;
    right: 0;
    top: 36px;
    bottom: 0;
    overflow-y: auto;
    overflow-x: hidden;
  }

  &__body-bg {
    position: absolute;
    left: 0;
    top: 0;
    width: 100%;
    height: 100%;
    display: block;
    pointer-events: none;
  }

  &__trow {
    position: relative;
    width: 100%;
    height: 46px;
  }

  &__trow-bg {
    position: absolute;
    left: 0;
    top: 0;
    width: 100%;
    height: 46px;
    display: block;
    pointer-events: none;
  }

  &__td {
    position: absolute;
    top: 12px;
    font-size: var(--screen-font-sm);
    line-height: 20px;
    color: #82c6ff;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    font-variant-numeric: tabular-nums;

    // 与表头同一套百分比（列位置 + 列宽都随面板宽度变化）
    &.is-name {
      left: 8.3333%;
      width: 33.3333%;
    }

    &.is-value {
      left: 44.7222%;
      width: 52.7778%;
    }
  }
}
</style>
