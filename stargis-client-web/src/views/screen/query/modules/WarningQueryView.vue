<template>
  <!--
    WarningQueryView 预警信息查询（查询统计页第 4 个页签，契约 §6.1）
    ===============================================================
    版式与另外三个页签一致（左右下三块抽屉，见 QuerySplitLayout）：
      右抽屉     筛选条（预警分类 / 等级 / 行政区划 / 地块名称 / 配套项目 /
                 宗地编号 / 关键词 + 查询 · 重置 · 重新计算 · 导出）
                 下面是四色统计卡（WarningSummaryCards）
      底抽屉     结果表（WarningResultPanel + 行内「查看」开详情）
      中间       留白给地图

    ★ 为什么列表与统计**永远一起发、用同一个条件对象**：
      两次调用各拼一次条件，稍有差异就会出现「表格 12 条、统计说 15 条」这种
      最难解释的问题（查询统计页已有同样注释）。所以一次查询只允许有一条条件路径：
      筛选条抛出拍平后的条件 → 存进 `query` → 列表与汇总都用它。

    ★ 为什么统计卡不在 ScreenPanel 里：它是「抬头数字」，四张卡自带玻璃底
      （.screen-glass），再套一层面板会出现双层描边与双份内边距。

    ★ pointer-events：本组件不是铺满画布的容器（铺满画布的是 QuerySplitLayout
      的定位根，那里已 `pointer-events: none`）——右抽屉与底抽屉各自 `stage-hit`
      打开命中测试，中间那片留给地图。新增铺满画布的层时请回看
      components/screen/README.md 第 6 节第 4 条。
  -->
  <query-split-layout class="warning-query" dock-title="预警结果">
    <template #condition>
      <warning-filter-bar
        ref="filterBar"
        class="warning-query__filter"
        :level-options="levelOptions"
        :type-options="typeOptions"
        :loading="loading"
        :recalc-loading="recalcLoading"
        :export-disabled="!pagination.total"
        @search="handleSearch"
        @recalc="handleRecalc"
        @export="handleExport"
      />
    </template>

    <!-- ---------- 预警统计（底抽屉标题行） ---------- -->
    <template #dock-extra>
      <warning-summary-cards
        strip
        :by-level="byLevel"
        :total="summary.total"
        :calc-time="summary.calcTime"
        :loading="loading"
      />
    </template>

    <!-- ---------- 结果表（底抽屉） ---------- -->
    <template #result>
      <warning-result-panel
        class="warning-query__result"
        plain
        :rows="rows"
        :loading="loading"
        :total="pagination.total"
        :page-no="pagination.current"
        :page-size="pagination.pageSize"
        :page-size-options="pageSizeOptions"
        @page-change="handlePageChange"
        @refresh="loadAll()"
        @open-detail="handleOpenDetail"
      />
    </template>

    <warning-detail-modal
      :visible="detailVisible"
      :row="detailRow"
      @close="detailVisible = false"
    />
  </query-split-layout>
</template>

<script>
import { toast } from '@/components/screen/toast'
import {
  exportWarning,
  listWarning,
  recalcWarning,
  summaryWarning,
  warningOptions
} from '@/api/land/statWarning'
import WarningDetailModal from './warning/WarningDetailModal.vue'
import WarningFilterBar from './warning/WarningFilterBar.vue'
import WarningResultPanel from './warning/WarningResultPanel.vue'
import WarningSummaryCards from './warning/WarningSummaryCards.vue'
import QuerySplitLayout from './QuerySplitLayout.vue'
import {
  WARNING_DEFAULT_PAGE_SIZE,
  WARNING_PAGE_SIZE_OPTIONS,
  YJ_TYPE_FALLBACK
} from './warning/constants'

export default {
  name: 'WarningQueryView',
  components: {
    QuerySplitLayout,
    WarningDetailModal,
    WarningFilterBar,
    WarningResultPanel,
    WarningSummaryCards
  },
  data () {
    return {
      /** 当前生效的条件（已拍平，空值不出现）—— 列表与汇总共用这一份 */
      query: {},
      rows: [],
      summary: {},
      loading: false,
      /** 重算中：与查询分开，否则重算期间列表会被「查询中」的遮罩误伤 */
      recalcLoading: false,
      /** 页码字段与契约 §5.1 一致：pageNo / pageSize */
      pagination: { current: 1, pageSize: WARNING_DEFAULT_PAGE_SIZE, total: 0 },
      pageSizeOptions: WARNING_PAGE_SIZE_OPTIONS,
      /** 下拉候选（来自 /options；加载失败时分类回落到兜底三分类，等级留空） */
      levelOptions: [],
      typeOptions: YJ_TYPE_FALLBACK.map((type) => ({ value: type, label: type })),
      detailVisible: false,
      detailRow: null
    }
  },
  computed: {
    /** `/summary` 的 byLevel（四档，可能缺项，卡片组件会补 0） */
    byLevel () {
      return this.summary.byLevel || []
    }
  },
  created () {
    this.loadOptions()
  },
  methods: {
    /**
     * 下拉候选。
     * ★ 等级下拉的 value 用 levelId（唯一键）；预警分类直接用中文字符串，
     *   与 `t_process_warning.yj_type` 的存值一致，不做枚举映射。
     */
    async loadOptions () {
      try {
        const res = await warningOptions()
        if (!res || !res.success) {
          toast.error((res && res.message) || '预警下拉选项加载失败')
          return
        }
        const result = res.result || {}
        this.levelOptions = (result.levels || []).map((level) => ({
          value: level.id,
          label: `${level.levelName}（${level.minDays}-${level.maxDays} 天）`
        }))
        if (result.yjTypes && result.yjTypes.length) {
          this.typeOptions = result.yjTypes.map((type) => ({ value: type, label: type }))
        }
      } catch (e) {
        toast.error('预警下拉选项加载失败：' + (e && e.message ? e.message : '网络异常'))
      } finally {
        // 选项失败也照常查一次列表：能出数据就先给人看，别让下拉的错误把整页拦住
        await this.loadAll(1)
      }
    },

    /**
     * 查询：列表 + 汇总一起发（同一个条件对象，见文件头说明）。
     * @param {number} [pageNo] 不传时沿用当前页（翻页 / 刷新的场景）
     */
    async loadAll (pageNo) {
      const current = typeof pageNo === 'number' ? pageNo : this.pagination.current
      const params = this.buildParams(current)
      this.loading = true
      try {
        const [pageRes, summaryRes] = await Promise.all([
          listWarning(params),
          summaryWarning(params)
        ])

        if (!pageRes || !pageRes.success) {
          toast.error((pageRes && pageRes.message) || '预警列表查询失败')
          return
        }
        // 契约 §4 用的是 jeecg 的 IPage（records/total/size/current）；
        // 这里对 records/rows 做一次兜底，避免后端换了包装类就静默变成空表
        const page = pageRes.result || {}
        this.rows = page.records || page.rows || []
        this.pagination = {
          current: Number(page.current || current),
          pageSize: Number(page.size || this.pagination.pageSize),
          total: Number(page.total || 0)
        }
        this.summary = (summaryRes && summaryRes.success && summaryRes.result) || {}
      } catch (e) {
        toast.error('预警列表查询失败：' + (e && e.message ? e.message : '网络异常'))
      } finally {
        this.loading = false
      }
    },

    /** 条件 + 分页 → 请求参数（导出时不带分页，后端忽略分页参数） */
    buildParams (pageNo) {
      const params = Object.assign({}, this.query)
      if (typeof pageNo === 'number') {
        params.pageNo = pageNo
        params.pageSize = this.pagination.pageSize
      }
      return params
    },

    /** 筛选条抛出条件（含「重置」后的空条件）：换条件一律回到第 1 页 */
    handleSearch (params) {
      this.query = params || {}
      this.loadAll(1)
    },

    /**
     * 清单 P2-01 的统一契约：清条件、页码回 1、清选中行（这里是「正在看的详情」），
     * 然后按空条件重查 —— 界面上必须立刻是「全量」。
     *
     * ★ 条件状态在 WarningFilterBar 内部，所以先让它清控件（clearConditions），
     *   再清父组件持有的 query；只清一边就会出现「控件显示全部、请求仍带条件」。
     * ★ 名称与查询统计其余页签一致（resetFilters），父级 query/index.vue 才能统一调用。
     */
    async resetFilters () {
      const filterBar = this.$refs.filterBar
      if (filterBar && typeof filterBar.clearConditions === 'function') {
        filterBar.clearConditions()
      }
      this.query = {}
      this.pagination = Object.assign({}, this.pagination, { current: 1 })
      this.detailVisible = false
      this.detailRow = null
      return this.loadAll(1)
    },

    handlePageChange (payload) {
      const current = payload && payload.current ? payload.current : this.pagination.current
      const pageSize = payload && payload.pageSize ? payload.pageSize : this.pagination.pageSize
      this.pagination = Object.assign({}, this.pagination, { current, pageSize })
      this.loadAll(current)
    },

    /**
     * 重新计算（全量：ptId 传 null）。
     * ★ 成功后必须刷新统计与列表：重算会按当前库里的数据**增删**预警行，
     *   不刷新的话屏幕上还是旧快照，看起来像「点了没反应」。
     */
    async handleRecalc () {
      this.recalcLoading = true
      try {
        const res = await recalcWarning({ ptId: null })
        if (!res || !res.success) {
          toast.error((res && res.message) || '重新计算失败')
          return
        }
        const result = res.result || {}
        toast.success(
          `重新计算完成：新增 ${result.created || 0} 条、更新 ${result.updated || 0} 条、` +
          `删除 ${result.removed || 0} 条`
        )
        // 等级表为空 / 逾期天数低于最小下界时不产生预警，这时「0 新增」不是失败，
        // 但用户需要知道原因，否则会反复点重算
        if (result.levelMissing) {
          toast.warning('预警等级表为空，本次没有生成任何预警；请先到管理端维护预警等级')
        }
        await this.loadAll(1)
      } catch (e) {
        toast.error('重新计算失败：' + (e && e.message ? e.message : '网络异常'))
      } finally {
        this.recalcLoading = false
      }
    },

    /**
     * 导出：`window.open(带 token 的下载地址)`，与档案 / 查询统计导出同一套。
     * 条件取筛选条**当前**的条件（屏幕上看到什么就导出什么）；
     * ★ 不写回 `this.query` —— 那是「已生效、列表正在用的条件」，
     *   用户改了条件但还没点查询时导出，不应该顺手把列表的口径也改掉。
     */
    handleExport (params) {
      window.open(exportWarning(params || this.query), '_blank')
    },

    handleOpenDetail (row) {
      if (!row) {
        return
      }
      this.detailRow = row
      this.detailVisible = true
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

/*
  右抽屉只有筛选条，底抽屉是「预警统计条（标题行）+ 结果表」。
  ★ 筛选条 `flex: 1 1 0` 独占整块抽屉高度：7 个条件两列排，仍可能要滚动，
    但比「四色卡再抢一块」宽裕得多（理由同 StatQueryView）。
*/
.warning-query {
  &__filter {
    flex: 1 1 0;
    min-height: 0;
  }

  /*
   * 结果面板的尺寸由它自己声明（WarningResultPanel 的 `.warning-result` 铺满底抽屉槽位），
   * 这里不再写 flex / height（理由同 StatQueryView）。
   */
}
</style>
