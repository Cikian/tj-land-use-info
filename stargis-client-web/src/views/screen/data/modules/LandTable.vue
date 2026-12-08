<template>
  <!--
    LandTable 经营性用地列表表格
    --------------------------------
    这是一个**纯展示**组件：不发任何请求，全部交互通过事件抛给父组件
    （与 ArchiveTable 同一取舍：维护页与后续的「只读」入口才能零成本复用）。

    ★ 四个「配套 / 附件 / 变更」列的值由**后端列表接口**一并返回
      （`/land/data/landAdmin/list` 的 Land 上挂着 facilityCount / attachmentCount /
      changeCount 三个聚合值，见 LandAdminServiceImpl#fillListCounts）。
      这里只负责渲染，并且区分三种状态：
        · 数字 > 0      可点的链接（跳到配套 / 附件 / 操作记录）
        · 数字 == 0     次级文本色的 0（"确实没有"，数据管理页最常找的就是这种宗地）
        · null / 未拿到  「—」（"还没查"，接口异常时才会出现，不能和 0 混）
      「配套齐全」是 t_land 里的「是/否」字段（ptsfqq），实测填写率很低（857 条里 35 条），
      空值显示「未填」而不是「—」：那是「这条数据缺了哪一格」，与「还没查」不是一回事。

    事件：
      detail  (row)  查看详情
      history (row)  查看操作记录（只由「变更次数」列抛出：入口已收进详情弹窗的页签）
      edit    (row)  编辑
      remove  (row)  移除（父组件负责收集原因并发请求）
      facilities (row) 跳到该宗地的配套录入面板
      locate   (row)  整行双击：地图定位并高亮该宗地（父组件负责有图形的判断与飞行）

    ★ 列宽和 = 1320 = min-width：两者必须相等，否则内容窄于容器时右侧留一条多余空隙、
      宽于容器时又出现横向滚动（与 30b9181 的取舍一致）。
      「变更次数」给 70 而不是 60：60 时表头四个字被截成「变更次」，
      而这一列的内容只是「3 次」，多出来的宽度并不浪费。
  -->
  <screen-data-table
    :columns="columns"
    :data="dataSource"
    :loading="loading"
    row-key="id"
    :min-width="1320"
    :selectable="selectable"
    :selected-keys="selectedRowKeys"
    :empty-text="emptyText"
    @select-change="handleSelectChange"
    @row-dblclick="handleRowDblclick"
  >
    <!-- 出让宗地编号：主键列，点击看详情（不给它单独的「详情」按钮，省一列宽度） -->
    <template #crzdbh="{ row }">
      <button type="button" class="land-table__link" @click.stop="$emit('detail', row)">
        {{ row.crzdbh || '—' }}
      </button>
    </template>

    <!-- 地块名称：主标题 + 受让人副行（一行里同时给出「哪块地」和「谁受让」） -->
    <template #dkmc="{ row }">
      <span class="land-table__name" :title="row.dkmc || ''">{{ row.dkmc || '—' }}</span>
      <span v-if="row.srr" class="land-table__sub">{{ row.srr }}</span>
    </template>

    <template #xzqh="{ row }">
      <span>{{ row.xzqh || '—' }}</span>
    </template>

    <template #xmfl="{ row }">
      <screen-tag :tone="row.xmfl === '市级项目' ? 'success' : 'info'" size="sm">
        {{ row.xmfl || '—' }}
      </screen-tag>
    </template>

    <template #srr="{ row }">
      <span class="land-table__ellipsis" :title="row.srr || ''">{{ row.srr || '—' }}</span>
    </template>

    <template #crsj="{ row }">
      <span class="land-table__date">{{ row.crsj || '—' }}</span>
    </template>

    <template #crj="{ row }">
      <span class="land-table__num">{{ row.crj === null || row.crj === undefined ? '—' : row.crj }}</span>
    </template>

    <!-- 配套齐全：t_land 的「是/否」字段；空 = 这条数据没填过这一格 -->
    <template #ptsfqq="{ row }">
      <screen-tag v-if="row.ptsfqq" :tone="row.ptsfqq === '是' ? 'success' : 'warning'" size="sm">
        {{ row.ptsfqq }}
      </screen-tag>
      <span v-else class="land-table__mute" title="该宗地还没填「配套是否齐全」，可在编辑里补充">未填</span>
    </template>

    <!-- 配套数：点击直接跳到「配套地块数据录入」，这是 1 宗地 N 配套的主入口 -->
    <template #facilityCount="{ row }">
      <button
        v-if="isCount(row.facilityCount) && row.facilityCount > 0"
        type="button"
        class="land-table__link"
        :title="`查看该宗地下的 ${row.facilityCount} 个配套项目`"
        @click.stop="$emit('facilities', row)"
      >
        {{ row.facilityCount }} 个
      </button>
      <span
        v-else-if="isCount(row.facilityCount)"
        class="land-table__zero"
        title="该宗地还没有配套项目（可在「配套地块数据录入」里新增）"
      >0 个</span>
      <span v-else class="land-table__mute">—</span>
    </template>

    <!-- 附件数：有附件时可点，直接跳到详情弹窗的「附件」页签看目录树 -->
    <template #attachmentCount="{ row }">
      <button
        v-if="isCount(row.attachmentCount) && row.attachmentCount > 0"
        type="button"
        class="land-table__link"
        title="查看该宗地的附件（按材料类型分组）"
        @click.stop="$emit('attachments', row)"
      >
        {{ row.attachmentCount }}
      </button>
      <span v-else-if="isCount(row.attachmentCount)" class="land-table__zero">0</span>
      <span v-else class="land-table__num">—</span>
    </template>

    <template #changeCount="{ row }">
      <button
        v-if="isCount(row.changeCount) && row.changeCount > 0"
        type="button"
        class="land-table__link"
        title="查看该宗地的字段级操作记录"
        @click.stop="$emit('history', row)"
      >
        {{ row.changeCount }} 次
      </button>
      <span v-else-if="isCount(row.changeCount)" class="land-table__zero">0</span>
      <span v-else class="land-table__mute">—</span>
    </template>

    <!--
      操作列：用插槽而不是内置 actions，因为移除要挂二次确认气泡。
      ★ 「操作记录」不再占一列位（2026-11-30 用户要求）：入口收进详情弹窗的页签，
        这里只留「详情 / 编辑 / 移除」三个动作 —— 查看履历是「了解这条数据」的一部分，
        与「改它」不是同一类操作，混在同一列里既挤又容易误点。
        列里的「变更次数」仍可点（那是数据列，点了同样落详情弹窗的「操作记录」页签）。
    -->
    <template #action="{ row }">
      <span class="land-table__actions">
        <button type="button" class="land-table__link" @click.stop="$emit('detail', row)">详情</button>

        <template v-if="!readonly">
          <button type="button" class="land-table__link" @click.stop="$emit('edit', row)">编辑</button>

          <screen-popconfirm
            title="移除后可在「数据更新与移除」里恢复，确定移除该宗地吗？"
            :description="row.crzdbh ? `宗地编号：${row.crzdbh}` : ''"
            :width="300"
            @confirm="$emit('remove', row)"
          >
            <button type="button" class="land-table__link is-danger">移除</button>
          </screen-popconfirm>
        </template>
      </span>
    </template>
  </screen-data-table>
</template>

<script>
import { ScreenDataTable, ScreenTag, ScreenPopconfirm } from '@/components/screen'

export default {
  name: 'LandTable',
  components: { ScreenDataTable, ScreenTag, ScreenPopconfirm },
  props: {
    dataSource: { type: Array, default: () => [] },
    loading: { type: Boolean, default: false },
    selectable: { type: Boolean, default: false },
    selectedRowKeys: { type: Array, default: () => [] },
    /** 只读模式：隐藏编辑/移除 */
    readonly: { type: Boolean, default: false },
    emptyText: { type: String, default: '暂无经营性用地' }
  },
  data () {
    return {
      columns: [
        { key: 'crzdbh', title: '出让宗地编号', width: 170, type: 'slot' },
        { key: 'dkmc', title: '地块名称 / 受让人', width: 200, type: 'slot' },
        { key: 'xzqh', title: '行政区划', width: 70, type: 'slot', align: 'center' },
        { key: 'xmfl', title: '项目分类', width: 100, type: 'slot', align: 'center' },
        { key: 'ghydxz', title: '规划用地性质', width: 140, ellipsis: true },
        { key: 'crj', title: '出让金(亿元)', width: 100, type: 'slot', align: 'center' },
        { key: 'crsj', title: '出让时间', width: 110, type: 'slot', align: 'center' },
        { key: 'ptsfqq', title: '配套齐全', width: 70, type: 'slot', align: 'center' },
        { key: 'facilityCount', title: '配套数', width: 60, type: 'slot', align: 'center' },
        { key: 'attachmentCount', title: '附件数', width: 60, type: 'slot', align: 'center' },
        { key: 'changeCount', title: '变更次数', width: 70, type: 'slot', align: 'center' },
        // 170：三个两字链接在 15px 字号下是 3×30 = 90，加 2 个 12px 间距与单元格左右
        // padding 24 共 138 —— 留 32px 余量，字体/缩放有波动也不会折成两行
        // （折行的代价是整张表行高变高，比列宽多 30px 更难看）。原来是 200，留给已移除的「操作记录」。
        { key: 'action', title: '操作', width: 170, type: 'slot', align: 'center' }
      ]
    }
  },
  methods: {
    /**
     * 「已经统计出来的计数」判定：只认真正的数字（含 0）。
     * 后端异常 / 字段缺失时是 undefined，那时仍然显示「—」——
     * 0 与「—」必须分开：0 是「确实没有配套」，— 是「没统计到」。
     */
    isCount (value) {
      return typeof value === 'number' && !Number.isNaN(value)
    },
    handleSelectChange (keys, rows) {
      this.$emit('select-change', keys, rows)
    },
    handleRowDblclick (row) {
      this.$emit('locate', row)
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.land-table {
  &__name {
    display: block;
    color: var(--screen-text);
    .screen-ellipsis();
  }

  &__sub {
    display: block;
    margin-top: 1px;
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
    .screen-ellipsis();
  }

  &__ellipsis {
    display: block;
    .screen-ellipsis();
  }

  &__date {
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    color: var(--screen-text-sub);
  }

  &__num {
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    color: var(--screen-text);
  }

  &__mute {
    color: var(--screen-text-mute);
  }

  /*
   * 「确实是 0」的计数（配套数 / 附件数 / 变更次数）。
   * ★ 不能用 __mute：--screen-text-mute(#4a7396) 在深底上单看一个「0」几乎看不见
   *   （真机截图实测），用户会以为这列又是空的 —— 与这次要修的「整列—」是同一种观感。
   *   也不能用白色主文本：附件数 853/857 条都是 0，满屏亮白反而喧闹。
   *   次级文本色正好：看得清、但明显弱于可点的「N 个 / N 次」。
   */
  &__zero {
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    color: var(--screen-text-sub);
  }

  &__actions {
    display: inline-flex;
    align-items: center;
    gap: var(--screen-space-3);
    // 四个操作在窄列里一定会换行，允许换行避免横向溢出
    flex-wrap: wrap;
    justify-content: center;
  }

  &__link {
    .screen-link-action();
  }
}
</style>
