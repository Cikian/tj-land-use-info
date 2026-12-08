<template>
  <!--
    FacilityTable 配套项目列表表格
    --------------------------------
    纯展示组件：不发任何请求，全部交互通过事件抛给父组件。

    ★ 2026-11-24 收口：列表不再承担「六大阶段」与环节进度入口
      · 「六大阶段」列已删除：一格里塞六个色块读不出内容（阶段名靠截断、
        进度靠悬浮），却把行高压成两行。
      · 行内只留「详情」这一个查看入口：操作记录、附件都收进详情弹窗的对应页签。
        同一条数据开三个入口，用户得先判断点哪个，而其中两个最终都只是打开同一个详情页。

    ★★ 2026-12-03：「整体进度」列也下掉了 —— 29 环节按业务决定整体停用，
      完成度与逾期数都由环节汇总而来，没有环节就没有可展示的进度。
      列表因此只剩「编号 / 名称 / 区划 / 分类 / 建设单位 / 投资估算 / 操作」。

    事件：
      byLand    (row)  只看该宗地下的全部配套
      detail    (row)  详情（唯一查看入口：基本信息 / 附件 / 操作记录）
      edit      (row)  编辑
      remove    (row)  移除
      locate   (row)  整行双击：地图定位并高亮该配套地块（父组件负责有图形的判断与飞行）
  -->
  <screen-data-table
    :columns="columns"
    :data="dataSource"
    :loading="loading"
    row-key="id"
    :min-width="1100"
    :selectable="selectable"
    :selected-keys="selectedRowKeys"
    :empty-text="emptyText"
    @select-change="handleSelectChange"
    @row-dblclick="handleRowDblclick"
  >
    <template #crzdbh="{ row }">
      <!-- 点编号 = 「只看这一宗地的配套」，这是 1 宗地 N 配套最自然的入口 -->
      <button type="button" class="facility-table__link" @click.stop="$emit('byLand', row)">
        {{ row.crzdbh || '—' }}
      </button>
    </template>
    <!-- 配套项目名称：主标题 + 配套设施类别副行（一行里同时给出「是哪条配套」和「什么类别」） -->
    <template #ptxmmc="{ row }">
      <span class="facility-table__name" :title="row.ptxmmc || ''">{{ row.ptxmmc || '—' }}</span>
      <span v-if="row.ptsslb" class="facility-table__sub">{{ row.ptsslb }}</span>
    </template>

    <template #xzqh="{ row }">
      <span>{{ row.xzqh || '—' }}</span>
    </template>

    <template #xmfl="{ row }">
      <screen-tag :tone="row.xmfl === '市级项目' ? 'success' : 'info'" size="sm">
        {{ row.xmfl || '—' }}
      </screen-tag>
    </template>

    <template #jsdw="{ row }">
      <span class="facility-table__ellipsis" :title="row.jsdw || ''">{{ row.jsdw || '—' }}</span>
    </template>

    <template #tzgs="{ row }">
      <span class="facility-table__num">
        {{ row.tzgs === null || row.tzgs === undefined ? '—' : row.tzgs }}
      </span>
    </template>

    <!-- 整体进度列已于 2026-12-03 随 29 环节停用一起下掉：完成度与逾期都由环节汇总而来 -->

    <template #action="{ row }">
      <span class="facility-table__actions">
        <!-- 唯一的查看入口：配套流程 / 附件 / 操作记录都在详情里，见组件头注释 -->
        <button type="button" class="facility-table__link" @click.stop="$emit('detail', row)">详情</button>

        <template v-if="!readonly">
          <button type="button" class="facility-table__link" @click.stop="$emit('edit', row)">编辑</button>

          <screen-popconfirm
            title="移除后可在「数据更新与移除」里恢复，确定移除该配套项目吗？"
            :description="row.ptxmmc ? `配套项目：${row.ptxmmc}` : ''"
            width="300"
            @confirm="$emit('remove', row)"
          >
            <button type="button" class="facility-table__link is-danger">移除</button>
          </screen-popconfirm>
        </template>
      </span>
    </template>
  </screen-data-table>
</template>

<script>
import { ScreenDataTable, ScreenTag, ScreenPopconfirm } from '@/components/screen'

export default {
  name: 'FacilityTable',
  components: {
    ScreenDataTable,
    ScreenTag,
    ScreenPopconfirm
  },
  props: {
    dataSource: { type: Array, default: () => [] },
    loading: { type: Boolean, default: false },
    selectable: { type: Boolean, default: false },
    selectedRowKeys: { type: Array, default: () => [] },
    /** 只读模式：隐藏编辑/移除 */
    readonly: { type: Boolean, default: false },
    emptyText: { type: String, default: '暂无配套项目' }
  },
  data () {
    return {
      /**
       * 列宽：**长文本列按百分比，短列与数字列按固定 px，操作列留 auto 吃余量**。
       *
       * ★★ 为什么不能全用固定 px（2026-12-03 用户反馈「各列宽度太奇怪」后改的）
       *   `ScreenDataTable` 是 `table-layout: fixed; width: 100%`：
       *   写死 px 的列宽合计（原 920）一旦小于面板实际宽度（约 1160），
       *   浏览器会把**多出来的空间按比例摊给每一列** ——
       *   于是「行政区划」「项目分类」这种只有三四个字的短列也被撑到 100px 以上，
       *   每列左边有内容、右边一大段空白，整张表看起来像没对齐。
       *   百分比列会跟着面板宽度走（面板还能拖宽），短列保持 px 不被撑开，
       *   剩下的零头交给最后一列（auto），比例才是稳定的。
       *
       * ★ 比例是按「内容长度」分的，不是按标题长度：
       *   · 宗地编号 16%：`津东丽沙（挂）2023-041号` 这类 18 字符，窄了会折两行；
       *   · 配套项目 22%：主标题 + 类别副行，且带省略号，值得最宽；
       *   · 建设单位 18%：单位全称，实测普遍 10 个字以上；
       *   · 区划 8% / 分类 9%：三四个字 + 一枚标签，居中显示；
       *   · 投资估算 10%：数字列，`104376` 这种六位数够用；
       *   · 操作 auto：三个文字链接必须一行放得下，宽度交给布局算。
       *
       * ★ 百分比合计 83%：剩下 17% 减去行选择列 40px 就是操作列的宽度，
       *   面板从 1100（min-width）拖到 1600 时，操作列从约 150 变成约 230，
       *   链接仍然居中、不会挤在一起。
       */
      columns: [
        { key: 'crzdbh', title: '出让宗地编号', width: '16%', type: 'slot' },
        { key: 'ptxmmc', title: '配套项目 / 类别', width: '22%', type: 'slot' },
        { key: 'xzqh', title: '行政区划', width: '8%', type: 'slot', align: 'center' },
        { key: 'xmfl', title: '项目分类', width: '9%', type: 'slot', align: 'center' },
        { key: 'jsdw', title: '建设单位', width: '18%', type: 'slot' },
        { key: 'tzgs', title: '投资估算(万元)', width: '10%', type: 'slot', align: 'center' },
        // ★ 不设 width（auto）：剩余宽度全部给操作列，保证链接一行放得下
        { key: 'action', title: '操作', type: 'slot', align: 'center' }
      ]
    }
  },
  methods: {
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

.facility-table {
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

  &__num {
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    color: var(--screen-text);
  }

  &__actions {
    display: inline-flex;
    align-items: center;
    gap: var(--screen-space-2);
    // 三个操作在窄列里仍可能换行，允许换行避免横向溢出
    flex-wrap: wrap;
    justify-content: center;
  }

  &__link {
    .screen-link-action();
  }
}
</style>
