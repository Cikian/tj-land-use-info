<template>
  <!--
    DocSendPanel 发文管理
    --------------------------------
    发文信息记录台账：登记发文登记号、标题、主送与抄送单位、签发人、拟稿人、日期与附件。
    发文 **没有流转环节**，登记后可直接归档到档案管理（归档时必须选择档案类别）。

    与「收文管理」保持同一套交互：统计卡兼作快捷筛选 → 检索条件 → 列表。

    相对管理端的两点增强（后端接口本来就支持，界面补齐以保持两个页签一致）：
      1. 统计卡可点击做「全部 / 已归档 / 未归档」快捷筛选（管理端只是展示数字）；
      2. 列表支持多选 + 批量删除（管理端只有单条删除）。

    无障碍：统计卡异步加载，因此用一个视觉隐藏的 role="status" 区域播报完整语义，
    避免读屏只念出一个裸数字。
  -->
  <div class="doc-send">
    <!-- ================= 统计卡（点击做快捷筛选） ================= -->
    <div class="doc-send__stats" role="group" aria-label="发文统计与快捷筛选">
      <button
        v-for="card in statCards"
        :key="card.key || 'all'"
        type="button"
        class="doc-send__stat"
        :class="[`is-${card.tone}`, { 'is-active': activeStat === card.key }]"
        :aria-pressed="activeStat === card.key ? 'true' : 'false'"
        @click="handleStatClick(card.key)"
      >
        <span class="doc-send__stat-label">{{ card.label }}</span>
        <span class="doc-send__stat-value">{{ card.value }}</span>
      </button>
    </div>

    <p class="doc-send__sr-only" role="status" aria-live="polite" aria-atomic="true">
      {{ statAnnouncement }}
    </p>

    <!-- ================= 检索条件 ================= -->
    <screen-panel class="doc-send__search" title="发文检索" collapsible>
      <div class="doc-send__grid">
        <screen-field label="发文登记号" :label-width="'84px'" html-for="ds-no">
          <screen-input id="ds-no" v-model="query.docNo" clearable placeholder="模糊匹配" @enter="handleSearch" />
        </screen-field>

        <screen-field label="文件标题" :label-width="'84px'" html-for="ds-title">
          <screen-input id="ds-title" v-model="query.docTitle" clearable placeholder="模糊匹配" @enter="handleSearch" />
        </screen-field>

        <screen-field label="主送单位" :label-width="'84px'" html-for="ds-to">
          <screen-input id="ds-to" v-model="query.toDept" clearable placeholder="模糊匹配" @enter="handleSearch" />
        </screen-field>

        <screen-field label="归档情况" :label-width="'84px'">
          <screen-select v-model="query.archived" :options="DOC_ARCHIVED_OPTIONS" placeholder="全部" aria-label="归档情况" />
        </screen-field>

        <template v-if="expanded">
          <screen-field label="抄送单位" :label-width="'84px'" html-for="ds-cc">
            <screen-input id="ds-cc" v-model="query.ccDept" clearable placeholder="模糊匹配" @enter="handleSearch" />
          </screen-field>

          <screen-field label="配套项目" :label-width="'84px'" html-for="ds-ptxm">
            <screen-input id="ds-ptxm" v-model="query.ptxmmc" clearable placeholder="项目名称，模糊匹配" @enter="handleSearch" />
          </screen-field>

          <screen-field label="宗地编号" :label-width="'84px'" html-for="ds-crz">
            <screen-input id="ds-crz" v-model="query.crzdbh" clearable placeholder="模糊匹配" @enter="handleSearch" />
          </screen-field>

          <screen-field label="发文日期" :label-width="'84px'">
            <screen-date-input v-model="dateRange" mode="range" @change="handleDateChange" />
          </screen-field>

          <screen-field label="密级" :label-width="'84px'">
            <screen-select v-model="query.secretLevel" :options="secretOptions" placeholder="全部密级" aria-label="密级" />
          </screen-field>

          <screen-field label="签发人" :label-width="'84px'" html-for="ds-signer">
            <screen-input id="ds-signer" v-model="query.signer" clearable placeholder="模糊匹配" @enter="handleSearch" />
          </screen-field>
        </template>
      </div>

      <div class="doc-send__foot">
        <button
          type="button"
          class="doc-send__toggle"
          :aria-expanded="expanded ? 'true' : 'false'"
          @click="expanded = !expanded"
        >
          <screen-icon :name="expanded ? 'chevron-up' : 'chevron-down'" :size="12" />
          {{ expanded ? '收起条件' : '更多条件' }}
        </button>

        <div class="doc-send__actions">
          <screen-button icon="rotate-ccw" @click="handleReset">重置</screen-button>
          <screen-button type="primary" icon="search" @click="handleSearch">查询</screen-button>
        </div>
      </div>
    </screen-panel>

    <!-- ================= 列表 ================= -->
    <screen-panel class="doc-send__list" title="发文列表">
      <template #extra>
        <span class="doc-send__total">
          共 <b>{{ total }}</b> 条发文
          <template v-if="selectedRowKeys.length">
            · 已选 <b class="is-accent">{{ selectedRowKeys.length }}</b> 项
          </template>
        </span>

        <screen-button type="primary" size="sm" icon="plus" @click="handleAdd">发文登记</screen-button>

        <screen-popconfirm
          v-if="selectedRowKeys.length"
          title="删除后不可恢复，确定批量删除选中的发文吗？"
          :description="`共 ${selectedRowKeys.length} 条发文及其附件会被删除`"
          width="286"
          @confirm="handleBatchDelete"
        >
          <screen-button type="danger" size="sm" icon="trash">批量删除</screen-button>
        </screen-popconfirm>

        <screen-button size="sm" icon="reload" :loading="loading" @click="loadData">刷新</screen-button>
      </template>

      <screen-data-table
        :columns="columns"
        :data="dataSource"
        row-key="id"
        :loading="loading"
        selectable
        :selected-keys="selectedRowKeys"
        :min-width="1660"
        empty-text="没有符合条件的发文，试试放宽检索条件"
        @select-change="handleSelectChange"
      >
        <template #docNo="{ row }">
          <button type="button" class="doc-send__link" @click="handleDetail(row)">{{ row.docNo }}</button>
        </template>

        <template #docTitle="{ row }">
          <span class="doc-send__title" :title="row.docTitle">{{ row.docTitle }}</span>
        </template>

        <template #attachmentCount="{ row }">
          <screen-tag v-if="row.attachmentCount" tone="info" size="sm">{{ row.attachmentCount }}</screen-tag>
          <span v-else class="doc-send__muted">—</span>
        </template>

        <template #archiveFlag="{ row }">
          <!-- 归档情况按「公文是否已归入案卷」显示（口径见 constants.js 的 docArchiveText）：
               案卷自身的未归档 / 审核中 不改这个结论；只有空卷（归档中）才显示「归档中」 -->
          <screen-tag :tone="archiveTone(row)" size="sm">{{ archiveText(row) }}</screen-tag>
        </template>

        <template #action="{ row }">
          <span class="doc-send__row-actions">
            <button type="button" class="doc-send__link" @click="handleDetail(row)">详情</button>

            <!-- 已归档的发文只读（后端 updateDoc 同步拒绝） -->
            <button
              v-if="!row.archiveId"
              type="button"
              class="doc-send__link"
              @click="handleEdit(row)"
            >
              编辑
            </button>

            <button
              v-if="!row.archiveId"
              type="button"
              class="doc-send__link"
              @click="handleArchive(row)"
            >
              归档
            </button>

            <screen-popconfirm
              title="删除后不可恢复，确定删除该发文吗？"
              :description="row.docNo"
              width="264"
              @confirm="handleDelete(row)"
            >
              <button type="button" class="doc-send__link is-danger">删除</button>
            </screen-popconfirm>
          </span>
        </template>
      </screen-data-table>

      <template #footer>
        <screen-pagination
          :current="pagination.current"
          :page-size="pagination.pageSize"
          :total="pagination.total"
          :page-size-options="pagination.pageSizeOptions"
          @change="handlePageChange"
        />
      </template>
    </screen-panel>

    <!-- ================= 弹窗 =================
         归档弹窗放在详情弹窗之后：同层 fixed 弹窗后声明者在上，避免归档被详情遮住。 -->
    <doc-send-form-modal ref="formModal" @ok="onChanged" />
    <doc-detail-modal ref="detailModal" @edit="handleEdit" @archive="handleArchive" />
    <doc-archive-modal ref="archiveModal" @ok="handleArchived" />

    <!-- 归档结果：三段计数（原附件 → 转换 → 落库），便于定位断点 -->
    <screen-modal
      :visible.sync="archiveResult.visible"
      title="归档完成"
      :width="600"
      ok-text="查看档案"
      cancel-text="关闭"
      @ok="handleOpenArchive"
      @cancel="handleCloseArchiveResult"
    >
      <div class="doc-send__archive-result">
        <p class="doc-send__archive-line">
          已归入档案 <b>{{ archiveResult.archiveNo || archiveResult.archiveId }}</b>
          <span class="doc-send__muted">
            {{ archiveResult.reusedCaseFile ? '（复用该项目已有案卷）' : '（新建案卷）' }}
          </span>
        </p>
        <p class="doc-send__archive-line" role="status" :class="{ 'is-warn': archiveLostFiles }">
          {{ archiveResult.verifyText }}
        </p>
        <!-- 落库数少于转换数 = 有文件没进 t_archive_file（P1-11），用告警语气，不能用成功绿 -->
        <p v-if="archiveLostFiles" class="doc-send__archive-line is-warn doc-send__alert" role="alert">
          <screen-icon name="alert-triangle" :size="12" />
          有 {{ lostFileCount }} 个文件未落库，请检查后端日志 / 磁盘（归档已写入的部分不会回滚）
        </p>
        <p
          v-if="archiveStatusHint"
          class="doc-send__archive-line is-warn"
        >
          {{ archiveStatusHint }}
        </p>
      </div>
    </screen-modal>
  </div>
</template>

<script>
import {
  ScreenPanel,
  ScreenButton,
  ScreenField,
  ScreenInput,
  ScreenSelect,
  ScreenDateInput,
  ScreenDataTable,
  ScreenPagination,
  ScreenTag,
  ScreenPopconfirm,
  ScreenModal,
  ScreenIcon
} from '@/components/screen'
import { toast } from '@/components/screen/toast'
import DocSendFormModal from './DocSendFormModal.vue'
import DocArchiveModal from './DocArchiveModal.vue'
import DocDetailModal from './DocDetailModal.vue'
import {
  queryDocSendList,
  deleteDocSend,
  deleteDocSendBatch,
  queryDocSendStat,
  queryDocSendById
} from '@/api/land/document'
import {
  DOC_ARCHIVED_OPTIONS,
  SECRET_LEVELS,
  toOptions,
  compactQuery,
  defaultPagination,
  docArchiveText,
  docArchiveTone
} from '../../constants'

function buildEmptyQuery () {
  return {
    docNo: '',
    docTitle: '',
    toDept: '',
    ccDept: '',
    signer: '',
    ptxmmc: '',
    crzdbh: '',
    secretLevel: '',
    archived: '',
    beginDate: '',
    endDate: ''
  }
}

export default {
  name: 'DocSendPanel',
  components: {
    ScreenPanel,
    ScreenButton,
    ScreenField,
    ScreenInput,
    ScreenSelect,
    ScreenDateInput,
    ScreenDataTable,
    ScreenPagination,
    ScreenTag,
    ScreenPopconfirm,
    ScreenModal,
    ScreenIcon,
    DocSendFormModal,
    DocArchiveModal,
    DocDetailModal
  },
  data () {
    return {
      DOC_ARCHIVED_OPTIONS,
      loading: false,
      expanded: false,
      dateRange: [],
      query: buildEmptyQuery(),
      activeStat: '',
      stat: { total: 0, archived: 0 },
      /** 归档结果（三段计数 + archiveId；visible 控制结果弹窗） */
      archiveResult: {
        visible: false,
        archiveId: '',
        archiveNo: '',
        archiveStatus: '',
        reusedCaseFile: false,
        verifyText: '',
        /** 三段计数（P1-11）：原附件 → 转换 → 落库，后端如实返回 */
        attachmentCount: 0,
        convertedFileCount: 0,
        savedFileCount: 0
      },
      dataSource: [],
      total: 0,
      selectedRowKeys: [],
      pagination: defaultPagination(10),
      secretOptions: toOptions(SECRET_LEVELS),
      columns: [
        { key: 'docNo', title: '发文登记号', width: 150, type: 'slot' },
        { key: 'docTitle', title: '文件标题', width: 260, type: 'slot' },
        { key: 'toDept', title: '主送单位', width: 190, ellipsis: true },
        { key: 'ccDept', title: '抄送单位', width: 160, ellipsis: true },
        { key: 'issueDate', title: '发文日期', width: 110 },
        { key: 'ptxmmc', title: '配套项目', width: 190, ellipsis: true },
        { key: 'signer', title: '签发人', width: 100 },
        { key: 'attachmentCount', title: '附件', width: 70, type: 'slot', align: 'center' },
        { key: 'archiveFlag', title: '归档', width: 90, type: 'slot', align: 'center' },
        { key: 'action', title: '操作', width: 220, type: 'slot', align: 'center' }
      ]
    }
  },
  computed: {
    statCards () {
      const total = this.stat.total || 0
      const archived = this.stat.archived || 0
      return [
        { key: '', label: '发文总数', value: total, tone: 'default' },
        { key: 'true', label: '已归档', value: archived, tone: 'ok' },
        { key: 'false', label: '未归档', value: Math.max(0, total - archived), tone: 'warn' }
      ]
    },
    statAnnouncement () {
      const total = this.stat.total || 0
      const archived = this.stat.archived || 0
      return `发文统计已更新：共 ${total} 条，已归档 ${archived} 条，未归档 ${Math.max(0, total - archived)} 条`
    },
    /**
     * 是否有文件没落库（P1-11）。
     * ★ 判据用后端两个真实计数比大小，而不是解析 verifyText 文案 ——
     *   文案是给人看的，改个措辞就会让前端判断失效。
     */
    archiveLostFiles () {
      const result = this.archiveResult
      const saved = Number(result.savedFileCount || 0)
      const converted = Number(result.convertedFileCount || 0)
      return converted > 0 && saved < converted
    },
    lostFileCount () {
      const result = this.archiveResult
      return Math.max(Number(result.convertedFileCount || 0) - Number(result.savedFileCount || 0), 0)
    },
    /**
     * 归档结果里「案卷还没成为已归档件」的说明。
     *
     * ★ 不能再用「该发文没有附件」一句话下结论：复用同项目案卷时旧卷状态不会被改写
     *   （ArchiveServiceImpl#appendFiles），所以「卷状态 = 未归档 / 归档中」既可能是
     *   本次没有附件，也可能是这个卷本来就还没归档 —— 按本次真实落库行数分开说，
     *   否则会出现「明明归入了 2 个文件，弹窗却说没有附件」的自相矛盾。
     */
    archiveStatusHint () {
      const result = this.archiveResult || {}
      const status = result.archiveStatus
      if (!status || status === '已归档') {
        return ''
      }
      const saved = Number(result.savedFileCount || 0)
      if (saved > 0) {
        return `案卷当前状态为「${status}」：本次归档已归入 ${saved} 个卷内文件，` +
          '但案卷本身还没标记为「已归档」，需到「档案管理 → 档案维护」确认并变更状态。'
      }
      return `案卷当前状态为「${status}」：该发文没有附件，卷内暂无文件，` +
        '需在档案维护里补传扫描件并变更状态。'
    }
  },
  created () {
    this.loadData()
    this.loadStat()
  },
  methods: {
    /* ---------------- 数据 ---------------- */

    loadData () {
      this.loading = true
      const params = Object.assign({}, this.query, {
        pageNo: this.pagination.current,
        pageSize: this.pagination.pageSize
      })

      return queryDocSendList(this.normalizeQuery(params))
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '发文列表加载失败')
            return
          }
          const page = res.result || {}
          this.dataSource = page.records || []
          this.total = page.total || 0
          this.pagination = Object.assign({}, this.pagination, { total: this.total })

          if (!this.dataSource.length && this.total > 0 && this.pagination.current > 1) {
            this.pagination.current -= 1
            return this.loadData()
          }
        })
        .finally(() => {
          this.loading = false
        })
    },

    /** 归档情况的字符串值转回布尔，并剔除空值 */
    normalizeQuery (params) {
      const next = Object.assign({}, params)
      if (next.archived === 'true') next.archived = true
      else if (next.archived === 'false') next.archived = false
      else delete next.archived
      return compactQuery(next)
    },

    loadStat () {
      return queryDocSendStat().then((res) => {
        if (res && res.success && res.result) {
          this.stat = Object.assign({}, this.stat, res.result)
        }
      })
    },

    onChanged () {
      this.loadData()
      this.loadStat()
    },

    /* ---------------- 检索 ---------------- */

    handleSearch () {
      this.pagination.current = 1
      this.selectedRowKeys = []
      this.loadData()
    },
    handleReset () {
      this.query = buildEmptyQuery()
      this.dateRange = []
      this.activeStat = ''
      this.pagination.current = 1
      this.loadData()
    },
    /**
     * 清空检索条件（页签壳 P2-01 的公开契约）。
     *
     * ★ 与 handleReset 的唯一区别是「清选中 + 重查汇总」：
     *   页签切换时用户看不到自己上次勾了哪些行，留着选中会让批量按钮继续可点。
     *   空结构复用 buildEmptyQuery，避免两处条件漂移。
     */
    resetFilters () {
      this.query = buildEmptyQuery()
      this.dateRange = []
      this.activeStat = ''
      this.selectedRowKeys = []
      this.pagination = Object.assign({}, this.pagination, { current: 1 })
      this.loadData()
      this.loadStat()
    },
    handleDateChange (range) {
      const values = Array.isArray(range) ? range : ['', '']
      this.query.beginDate = values[0] || ''
      this.query.endDate = values[1] || ''
    },
    handlePageChange ({ current, pageSize }) {
      this.pagination = Object.assign({}, this.pagination, { current, pageSize })
      this.loadData()
    },
    handleSelectChange (keys) {
      this.selectedRowKeys = keys || []
    },

    /** 统计卡快捷筛选：统计是全量口径，其它检索条件一并清空，避免数字与结果数不一致。 */
    handleStatClick (key) {
      this.activeStat = this.activeStat === key ? '' : key
      this.query = buildEmptyQuery()
      this.query.archived = this.activeStat
      this.dateRange = []
      this.selectedRowKeys = []
      this.pagination.current = 1
      this.loadData()
    },

    /* ---------------- 行操作 ---------------- */

    handleAdd () {
      this.$refs.formModal.showAdd()
    },
    /** 归档情况：口径见 constants.js 的 docArchiveText（公文是否已归入案卷，不是案卷进度） */
    archiveText: docArchiveText,
    archiveTone: docArchiveTone,
    handleEdit (record) {
      if (!record || !record.id) return
      if (record.archiveId) {
        toast.warning('该发文已归档，不能再编辑；如需更正请在档案维护里处理')
        return
      }
      this.$refs.formModal.showEdit(record)
    },
    /** 先关详情再开归档（双保险：模板里归档弹窗也已排到详情之后） */
    handleArchive (record) {
      const detail = this.$refs.detailModal
      if (detail && typeof detail.close === 'function') detail.close()
      this.$refs.archiveModal.open(record, 'send')
    },
    /** 归档成功：刷新列表与统计，并展示三段计数 */
    handleArchived (result) {
      this.onChanged()
      const data = result || {}
      this.archiveResult = {
        visible: true,
        archiveId: data.archiveId || '',
        archiveNo: data.archiveNo || '',
        archiveStatus: data.archiveStatus || '',
        reusedCaseFile: !!data.reusedCaseFile,
        verifyText: data.verifyText || '',
        attachmentCount: Number(data.attachmentCount || 0),
        convertedFileCount: Number(data.convertedFileCount || 0),
        savedFileCount: Number(data.savedFileCount || 0)
      }
    },
    /** 「查看档案」走页签壳的 drill 通道，用同一个 archiveId 打开档案详情 */
    handleOpenArchive () {
      const archiveId = this.archiveResult.archiveId
      this.handleCloseArchiveResult()
      if (!archiveId) return
      this.$emit('drill', { archiveId })
    },
    handleCloseArchiveResult () {
      this.archiveResult = Object.assign({}, this.archiveResult, { visible: false })
    },
    handleDetail (record) {
      queryDocSendById(record.id).then((res) => {
        if (!res || !res.success) {
          toast.error((res && res.message) || '发文详情加载失败')
          return
        }
        this.$refs.detailModal.open(res.result, 'send')
      })
    },

    handleDelete (record) {
      deleteDocSend(record.id).then((res) => {
        if (!res || !res.success) {
          toast.error((res && res.message) || '删除失败')
          return
        }
        toast.success(res.message || '删除成功')
        this.onChanged()
      })
    },
    handleBatchDelete () {
      if (!this.selectedRowKeys.length) return
      deleteDocSendBatch(this.selectedRowKeys).then((res) => {
        if (!res || !res.success) {
          toast.error((res && res.message) || '批量删除失败')
          return
        }
        toast.success(res.message || '批量删除成功')
        this.selectedRowKeys = []
        this.onChanged()
      })
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.doc-send {
  display: flex;
  flex-direction: column;
  gap: var(--screen-space-3);
  height: 100%;
  min-height: 0;

  &__stats {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: var(--screen-space-2);
    flex: 0 0 auto;
  }

  &__stat {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 2px;
    padding: var(--screen-space-2) var(--screen-space-3);
    font-family: inherit;
    text-align: left;
    cursor: pointer;
    .screen-glass();
    border-left: 3px solid var(--screen-bar-muted-to);
    transition: border-color var(--screen-duration) var(--screen-ease),
      background-color var(--screen-duration) var(--screen-ease);
    .screen-focus-ring();

    &:hover {
      border-left-color: var(--screen-accent);
      background: var(--screen-elevate);
    }

    &.is-active {
      border-left-color: var(--screen-accent);
      border-color: var(--screen-border-strong);
      background: rgba(130, 198, 255, 0.1);
    }
  }

  &__stat-label {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-sub);
    .screen-ellipsis();
  }

  &__stat-value {
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    font-size: var(--screen-font-number-sm);
    font-weight: 700;
    line-height: 1.1;
    color: var(--screen-text);
  }

  &__stat.is-ok {
    border-left-color: var(--screen-success);

    .doc-send__stat-value {
      color: var(--screen-success);
    }
  }

  &__stat.is-warn {
    border-left-color: var(--screen-warning);

    .doc-send__stat-value {
      color: var(--screen-warning);
    }
  }

  &__sr-only {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    margin: -1px;
    overflow: hidden;
    clip: rect(0, 0, 0, 0);
    white-space: nowrap;
    border: 0;
  }

  /* ---------------- 归档结果（三段计数） ---------------- */
  &__archive-result {
    display: flex;
    flex-direction: column;
    gap: var(--screen-space-2);
  }

  &__archive-line {
    margin: 0;
    font-size: var(--screen-font-sm);
    line-height: 1.7;
    color: var(--screen-text-sub);

    b {
      color: var(--screen-accent);
    }

    &.is-warn {
      color: var(--screen-warning);
    }
  }

  /* 带图标的告警行：图标与文字同一行居中，不与正文抢行高 */
  &__alert {
    display: flex;
    align-items: center;
    gap: 6px;
  }

  /* ---------------- 检索条件 ---------------- */
  &__search {
    flex: 0 0 auto;
  }

  &__grid {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: var(--screen-space-3) var(--screen-space-4);
  }

  &__foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--screen-space-3);
    margin-top: var(--screen-space-3);
    padding-top: var(--screen-space-2);
    border-top: 1px solid var(--screen-border-soft);
  }

  &__toggle {
    display: inline-flex;
    align-items: center;
    gap: 5px;
    padding: 0;
    font-family: inherit;
    font-size: var(--screen-font-xs);
    color: var(--screen-accent);
    background: none;
    border: 0;
    cursor: pointer;
    transition: color var(--screen-duration) var(--screen-ease);
    .screen-focus-ring();

    &:hover {
      color: var(--screen-accent-bright);
    }
  }

  &__actions {
    display: inline-flex;
    align-items: center;
    gap: var(--screen-space-2);
    margin-left: auto;
  }

  /* ---------------- 列表 ---------------- */
  &__list {
    flex: 1 1 0;
    min-height: 0;
  }

  &__total {
    margin-right: var(--screen-space-3);
    font-size: var(--screen-font-xs);
    color: var(--screen-text-sub);
    white-space: nowrap;

    b {
      margin: 0 2px;
      font-family: var(--screen-font-number-family);
      font-variant-numeric: tabular-nums;
      font-size: var(--screen-font-sm);
      color: var(--screen-text);
    }

    b.is-accent {
      color: var(--screen-accent);
    }
  }

  &__title {
    display: block;
    color: var(--screen-text);
    .screen-ellipsis();
  }

  &__muted {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  &__row-actions {
    display: inline-flex;
    align-items: center;
    gap: var(--screen-space-3);
    flex-wrap: wrap;
    justify-content: center;
  }

  &__link {
    .screen-link-action();

    &.is-danger {
      color: var(--screen-danger);

      &:hover {
        color: #ffab9f;
      }
    }
  }
}

.doc-send__list /deep/ .screen-panel__extra {
  flex-wrap: wrap;
  justify-content: flex-end;
}

@media (max-width: 1760px) {
  .doc-send__grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 1400px) {
  .doc-send__grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (prefers-reduced-motion: reduce) {
  .doc-send__stat {
    transition: none;
  }
}
</style>
