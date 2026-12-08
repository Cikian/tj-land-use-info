<template>
  <!--
    CompletionDetailModal 竣工验收历史档案 · 详情
    ---------------------------------------------------------------
    三块内容：
      1. 历史项目与参建单位 —— 这份档案是哪个项目、谁建设谁施工、三个关键日期
      2. 数字化信息 —— 状态、加工单位与完成日期、DPI、页数/文件数、关联扫描件份数
      3. 关联扫描件 —— 1:N：一份历史档案可挂多份扫描件档案
         · 上半：已关联（可设为主扫描件、可逐份取消）
         · 下半：本项目候选 / 全局搜索（勾选后一次关联多份）

    ★ 扫描件本体不在本模块：「档案维护」负责上传与卷内文件管理，本模块只记关联关系
      （t_completion_archive_link）。因此这里的「关联」只调本模块接口，绝不改档案表。

    ★ 为什么从「一份」改成「多份」：原设计只有 archive_id 一个指针，关联第二份就覆盖第一份，
      而一个竣工验收项目的工程资料本来就分多卷（施工 / 监理 / 竣工图…）。

    公开方法：open(record)
    事件：edit(detail) 点「编辑」；changed 关联/取消关联成功后（父组件据此刷新列表与统计）
  -->
  <screen-modal
    :visible.sync="visible"
    :title="title"
    :width="1120"
    :show-footer="false"
    :body-max-height="'calc(100vh - 180px)'"
    @cancel="handleClose"
  >
    <template #head-extra>
      <div class="completion-detail__tags">
        <screen-tag v-if="detail" :tone="digitizeTone(detail.digitizeStatus)" size="sm">
          {{ detail.digitizeStatus || '未数字化' }}
        </screen-tag>
        <screen-tag v-if="detail && detail.projectType" tone="info" size="sm">
          {{ detail.projectType }}
        </screen-tag>
        <screen-tag v-if="detail && detail.retention" tone="muted" size="sm">
          保管期限：{{ detail.retention }}
        </screen-tag>
        <screen-tag v-if="detail" tone="muted" size="sm">
          扫描件 {{ linkedArchives.length }} 份
        </screen-tag>
      </div>

      <screen-button size="sm" icon="edit" :disabled="!detail" @click="handleEdit">编辑</screen-button>

      <screen-button size="sm" icon="link" :disabled="!detail" @click="togglePicker">
        关联档案
      </screen-button>

      <screen-button size="sm" icon="reload" :loading="loading" @click="loadDetail">刷新</screen-button>
    </template>

    <div class="completion-detail">
      <!-- 标题行：档案编号 + 历史项目名称 -->
      <header class="completion-detail__head">
        <span class="completion-detail__no">{{ (detail && detail.archiveNo) || '—' }}</span>
        <h3 class="completion-detail__name">{{ (detail && detail.projectName) || '加载中…' }}</h3>
        <span v-if="detail && detail.projectCode" class="completion-detail__code">
          原编号 {{ detail.projectCode }}
        </span>
      </header>

      <!--
        ★ 三段内容改成标签页（2026-11-30，用户反馈「布局太奇怪、滚动条很长」）。
        原来 18 个参建字段 + 数字化 + 两张扫描件表纵向堆叠，一屏放不下，
        滚动条要拉很长，而「关联扫描件」的操作条正好被挤到可视区外。
        现在：一屏一页，页内不再滚动（两张表各自 max-height 内部滚动）。
      -->
      <screen-tabs
        v-model="activeTab"
        class="completion-detail__tabs"
        type="underline"
        :tabs="tabs"
      />

      <screen-loading :loading="loading" text="正在加载历史档案详情…">
        <!-- ================= 1. 基本信息（18 项 · 三列） ================= -->
        <div v-if="activeTab === 'basic'" class="completion-detail__pane">
          <screen-descriptions
            variant="flat"
            allow-wrap
            :items="projectItems"
            :columns="3"
            label-width="96px"
          />
        </div>

        <!-- ================= 2. 数字化信息 ================= -->
        <div v-else-if="activeTab === 'digitize'" class="completion-detail__pane">
          <div class="completion-detail__progress">
            <span class="completion-detail__progress-track" aria-hidden="true">
              <i class="completion-detail__progress-fill" :style="{ width: progressPercent + '%' }" />
            </span>
            <span class="completion-detail__progress-text">{{ progressPercent }}%</span>
          </div>

          <screen-descriptions
            variant="flat"
            allow-wrap
            :items="digitizeItems"
            :columns="3"
            label-width="96px"
          />

          <p v-if="isDigitizedWithoutFile" class="completion-detail__warning" role="status">
            <screen-icon name="alert-triangle" :size="14" />
            <span>状态为「已数字化」，但还没有关联任何扫描件档案 —— 请先到「档案维护」确认上传，再回到「关联扫描件」页挂上。</span>
          </p>
        </div>

        <!-- ================= 3. 关联扫描件（1:N） ================= -->
        <div v-else class="completion-detail__pane">
          <!-- 3.1 已关联：逐份可取消，可指定主扫描件 -->
          <screen-data-table
            v-if="linkedArchives.length"
            :columns="linkedColumns"
            :data="linkedArchives"
            row-key="id"
            :min-width="860"
            :max-height="210"
            :animated="false"
          >
            <template #archiveStatus="{ row }">
              <screen-tag :tone="archiveStatusTone(row.status)" size="sm">{{ row.status || '—' }}</screen-tag>
            </template>

            <template #fileTotal="{ row }">
              <span class="completion-detail__files">
                <em>{{ row.fileCount || 0 }}</em>
                <span class="completion-detail__files-size">{{ formatSize(row.totalSize) }}</span>
              </span>
            </template>

            <template #primaryFlag="{ row }">
              <screen-tag v-if="row.isPrimary === 1" tone="success" size="sm">主扫描件</screen-tag>
              <span v-else class="completion-detail__muted">—</span>
            </template>

            <template #linkedAction="{ row }">
              <span class="completion-detail__row-actions">
                <button
                  v-if="row.isPrimary !== 1"
                  type="button"
                  class="completion-detail__link"
                  :disabled="busy"
                  @click="handleSetPrimary(row)"
                >
                  设为主扫描件
                </button>
                <button
                  type="button"
                  class="completion-detail__link is-danger"
                  :disabled="busy"
                  @click="handleUnlink(row)"
                >
                  取消关联
                </button>
              </span>
            </template>
          </screen-data-table>

          <screen-empty
            v-else
            size="sm"
            text="还没有关联扫描件"
            description="在下方「本项目候选」或「全局搜索」里勾选后点「关联选中」，可一次挂多份"
          />

          <!-- 3.2 本项目候选：勾选后批量关联 -->
          <div class="completion-detail__block-bar">
            <span class="completion-detail__kicker">本项目候选 {{ relatedArchives.length }} 份</span>
            <screen-button
              type="primary"
              size="sm"
              :loading="busy"
              :disabled="!relatedSelected.length"
              @click="handleLinkSelected(relatedSelected, 'related')"
            >
              关联选中{{ relatedSelected.length ? '（' + relatedSelected.length + '）' : '' }}
            </screen-button>
            <screen-button size="sm" icon="search" @click="togglePicker">全局搜索</screen-button>
          </div>

          <screen-data-table
            :columns="candidateColumns"
            :data="relatedArchives"
            row-key="id"
            :min-width="860"
            :max-height="210"
            :animated="false"
            selectable
            :selected-keys="relatedSelected"
            empty-text="本项目下还没有归档记录；可点「全局搜索」跨项目查找"
            @select-change="handleRelatedSelect"
          >
            <template #archiveStatus="{ row }">
              <screen-tag :tone="archiveStatusTone(row.status)" size="sm">{{ row.status || '—' }}</screen-tag>
            </template>

            <template #fileTotal="{ row }">
              <span class="completion-detail__files">
                <em>{{ row.fileCount || 0 }}</em>
                <span class="completion-detail__files-size">{{ formatSize(row.totalSize) }}</span>
              </span>
            </template>

            <template #linkedFlag="{ row }">
              <screen-tag v-if="isLinked(row)" :tone="row.id === (detail && detail.archiveId) ? 'success' : 'info'" size="sm">
                {{ row.id === (detail && detail.archiveId) ? '主扫描件' : '已关联' }}
              </screen-tag>
              <span v-else class="completion-detail__muted">—</span>
            </template>
          </screen-data-table>

          <!-- 3.3 全局搜索：同样勾选后批量关联 -->
          <div v-if="pickerVisible" class="completion-detail__picker">
            <div class="completion-detail__picker-bar">
              <screen-input
                id="cd-picker-keyword"
                v-model="pickerKeyword"
                clearable
                placeholder="按档案号 / 档案名称 / 配套项目名称搜索（留空则只看本项目）"
                @enter="searchCandidates"
              />
              <screen-button type="primary" icon="search" :loading="pickerLoading" @click="searchCandidates">
                搜索
              </screen-button>
              <screen-button
                type="primary"
                size="sm"
                :loading="busy"
                :disabled="!candidateSelected.length"
                @click="handleLinkSelected(candidateSelected, 'picker')"
              >
                关联选中{{ candidateSelected.length ? '（' + candidateSelected.length + '）' : '' }}
              </screen-button>
              <screen-button icon="x" @click="pickerVisible = false">收起</screen-button>
            </div>

            <screen-data-table
              :columns="candidateColumns"
              :data="candidateRows"
              row-key="id"
              :loading="pickerLoading"
              :min-width="860"
              :max-height="210"
              :animated="false"
              selectable
              :selected-keys="candidateSelected"
              empty-text="没有找到可关联的档案"
              @select-change="handleCandidateSelect"
            >
              <template #archiveStatus="{ row }">
                <screen-tag :tone="archiveStatusTone(row.status)" size="sm">{{ row.status || '—' }}</screen-tag>
              </template>

              <template #fileTotal="{ row }">
                <span class="completion-detail__files">
                  <em>{{ row.fileCount || 0 }}</em>
                  <span class="completion-detail__files-size">{{ formatSize(row.totalSize) }}</span>
                </span>
              </template>

              <template #linkedFlag="{ row }">
                <screen-tag v-if="isLinked(row)" tone="info" size="sm">已关联</screen-tag>
                <span v-else class="completion-detail__muted">—</span>
              </template>
            </screen-data-table>
          </div>
        </div>
      </screen-loading>
    </div>
  </screen-modal>
</template>

<script>
import {
  ScreenModal,
  ScreenButton,
  ScreenLoading,
  ScreenDescriptions,
  ScreenDataTable,
  ScreenTag,
  ScreenEmpty,
  ScreenInput,
  ScreenTabs,
  ScreenIcon
} from '@/components/screen'
import { toast } from '@/components/screen/toast'
import { formatSize, statusTone } from '../../constants'
import {
  queryCompletionById,
  pickArchives,
  linkCompletionArchives,
  unlinkCompletionArchive,
  setPrimaryCompletionArchive
} from '@/api/land/completion'
import { digitizePercent, digitizeTone, formatAmount, formatCount, formatDpi } from './constants'

/** 空值统一显示为「—」，避免把「没填」和「填了 0」看混 */
function textOr (value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

export default {
  name: 'CompletionDetailModal',
  components: {
    ScreenModal,
    ScreenButton,
    ScreenLoading,
    ScreenDescriptions,
    ScreenDataTable,
    ScreenTag,
    ScreenEmpty,
    ScreenInput,
    ScreenTabs,
    ScreenIcon
  },
  data () {
    return {
      visible: false,
      loading: false,
      /** 当前标签页：basic 基本信息 / digitize 数字化 / files 关联扫描件 */
      activeTab: 'basic',
      detail: null,
      /** 本项目候选（挑档案用；不等于已关联） */
      relatedArchives: [],
      /** 已关联的扫描件（1:N，主扫描件在最前） */
      linkedArchives: [],
      /** 勾选状态：本项目候选 / 全局搜索各一份，互不影响 */
      relatedSelected: [],
      candidateSelected: [],
      /** 关联/取消关联进行中（防连点重复提交） */
      busy: false,
      pickerVisible: false,
      pickerLoading: false,
      pickerKeyword: '',
      candidateRows: [],
      candidateColumns: [
        { key: 'archiveNo', title: '档案号', width: 150 },
        { key: 'archiveName', title: '档案名称', width: 240, ellipsis: true },
        { key: 'archiveYear', title: '年度', width: 76, align: 'center' },
        { key: 'archiveDate', title: '归档日期', width: 104 },
        { key: 'fileTotal', title: '卷内文件', width: 120, type: 'slot' },
        { key: 'archiveStatus', title: '状态', width: 92, type: 'slot' },
        { key: 'linkedFlag', title: '关联情况', width: 100, type: 'slot' }
      ],
      linkedColumns: [
        { key: 'archiveNo', title: '档案号', width: 150 },
        { key: 'archiveName', title: '档案名称', width: 230, ellipsis: true },
        { key: 'archiveYear', title: '年度', width: 76, align: 'center' },
        { key: 'fileTotal', title: '卷内文件', width: 120, type: 'slot' },
        { key: 'archiveStatus', title: '状态', width: 92, type: 'slot' },
        { key: 'primaryFlag', title: '主扫描件', width: 100, type: 'slot' },
        { key: 'linkedAction', title: '操作', width: 190, type: 'slot', align: 'center' }
      ]
    }
  },
  computed: {
    title () {
      return this.detail && this.detail.archiveNo
        ? `历史档案 ${this.detail.archiveNo}`
        : '历史档案详情'
    },
    /**
     * 标签页。三个页签各占一屏，避免原来「一长条纵向堆叠 + 长滚动条」。
     * 「关联扫描件」带角标（已关联份数），不用进页面就知道有没有挂件。
     */
    tabs () {
      return [
        { key: 'basic', label: '基本信息' },
        { key: 'digitize', label: '数字化' },
        { key: 'files', label: '关联扫描件', badge: this.linkedArchives.length }
      ]
    },
    /** 「已数字化却一个扫描件都没挂」的矛盾态（本模块最典型的假完成，数字化页给出告警） */
    isDigitizedWithoutFile () {
      const data = this.detail || {}
      return data.digitizeStatus === '已数字化' && !this.linkedArchives.length
    },
    /**
     * 数字化进度。
     * 优先用后端下发的 digitizePercent；若该字段缺失（非表字段，个别返回路径可能不带），
     * 按状态兜底算 0 / 50 / 100，避免一份已数字化的档案显示成 0%。
     */
    progressPercent () {
      const data = this.detail || {}
      if (data.digitizePercent !== null && data.digitizePercent !== undefined) {
        return Number(data.digitizePercent) || 0
      }
      return digitizePercent(data.digitizeStatus)
    },
    /** 历史项目与参建单位 */
    projectItems () {
      const data = this.detail || {}
      return [
        { key: 'projectName', label: '历史项目名称', value: textOr(data.projectName), stack: true },
        { key: 'projectCode', label: '项目原编号', value: textOr(data.projectCode) },
        { key: 'xzqh', label: '行政区划', value: textOr(data.xzqh) },
        { key: 'projectType', label: '项目类型', value: textOr(data.projectType) },
        { key: 'ptsslb', label: '配套设施类别', value: textOr(data.ptsslb) },
        { key: 'retention', label: '保管期限', value: textOr(data.retention) },
        { key: 'buildUnit', label: '建设单位', value: textOr(data.buildUnit) },
        { key: 'constructUnit', label: '施工单位', value: textOr(data.constructUnit) },
        { key: 'designUnit', label: '设计单位', value: textOr(data.designUnit) },
        { key: 'superviseUnit', label: '监理单位', value: textOr(data.superviseUnit) },
        { key: 'startDate', label: '开工日期', value: textOr(data.startDate) },
        { key: 'completeDate', label: '竣工日期', value: textOr(data.completeDate) },
        { key: 'acceptanceDate', label: '验收日期', value: textOr(data.acceptanceDate) },
        { key: 'investAmount', label: '投资额(万元)', value: formatAmount(data.investAmount) },
        { key: 'ptxmmc', label: '关联配套项目', value: textOr(data.ptxmmc) },
        { key: 'crzdbh', label: '出让宗地编号', value: textOr(data.crzdbh) },
        { key: 'dkmc', label: '地块名称', value: textOr(data.dkmc) },
        {
          key: 'updateTime',
          label: '最近更新',
          value: textOr(data.updateTime || data.createTime)
        },
        { key: 'remark', label: '备注', value: textOr(data.remark), stack: true }
      ]
    },
    /** 数字化信息 */
    digitizeItems () {
      const data = this.detail || {}
      return [
        { key: 'digitizeStatus', label: '数字化状态', value: data.digitizeStatus || '未数字化', tone: digitizeTone(data.digitizeStatus) },
        { key: 'digitizeDate', label: '完成日期', value: textOr(data.digitizeDate) },
        { key: 'digitizeOrg', label: '加工单位', value: textOr(data.digitizeOrg) },
        { key: 'scanDpi', label: '扫描分辨率', value: formatDpi(data.scanDpi) },
        { key: 'pageCount', label: '总页数', value: formatCount(data.pageCount) },
        { key: 'fileCount', label: '文件数', value: formatCount(data.fileCount) },
        { key: 'archiveCount', label: '已关联扫描件', value: `${data.archiveCount || 0} 份` },
        { key: 'archiveId', label: '主扫描件ID', value: textOr(data.archiveId) }
      ]
    }
  },
  methods: {
    digitizeTone,
    archiveStatusTone: statusTone,
    formatSize,

    /* ---------------- 对外入口 ---------------- */

    open (record) {
      if (!record || !record.id) {
        toast.warning('缺少档案 ID，无法查看详情')
        return
      }
      this.visible = true
      // 每次打开都回到第一页：用户上一份档案停在「关联扫描件」时，
      // 下一份的「基本信息」不该被藏起来（页签是有状态的）
      this.activeTab = 'basic'
      this.pickerVisible = false
      this.pickerKeyword = ''
      this.candidateRows = []
      this.relatedSelected = []
      this.candidateSelected = []
      // 先用列表行的数据把标题与标签铺上，避免打开瞬间是空的
      this.detail = Object.assign({}, record)
      this.relatedArchives = record.relatedArchives || []
      this.linkedArchives = record.linkedArchives || []
      this.loadDetail(record.id)
    },

    loadDetail (id) {
      const targetId = id || (this.detail && this.detail.id)
      if (!targetId) return
      this.loading = true
      return queryCompletionById(targetId)
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '档案详情加载失败')
            return
          }
          this.detail = res.result || {}
          this.relatedArchives = (this.detail.relatedArchives || []).slice()
          this.linkedArchives = (this.detail.linkedArchives || []).slice()
          // 已关联的从候选里去掉勾选（避免「已挂上还留着勾」导致重复提交）
          this.relatedSelected = []
          this.candidateSelected = []
        })
        .catch(() => {
          // 请求层已提示，保持当前内容即可
        })
        .finally(() => {
          this.loading = false
        })
    },

    /* ---------------- 挑档案 ---------------- */

    /**
     * 打开 / 收起「全局搜索」。
     *
     * ★ 打开时必须先切到「关联扫描件」页签：全局搜索面板在该页里，
     *   否则从列表行点「关联档案」进来会落在「基本信息」页、看不到搜索框（点了像没反应）。
     */
    togglePicker () {
      this.pickerVisible = !this.pickerVisible
      if (this.pickerVisible) {
        this.activeTab = 'files'
        this.searchCandidates()
      }
    },

    /**
     * 拉候选档案。
     * 口径：有关键词时**全局搜**（不叠加项目/宗地条件，否则会一直在项目内打转）；
     * 没关键词时按「配套项目ID 优先、出让宗地编号兜底」列本项目相关归档。
     */
    searchCandidates () {
      const data = this.detail || {}
      const params = { limit: 50 }
      if (this.pickerKeyword) {
        params.keyword = this.pickerKeyword
      } else if (data.facilityId) {
        params.facilityId = data.facilityId
      } else if (data.crzdbh) {
        params.crzdbh = data.crzdbh
      }
      this.pickerLoading = true
      pickArchives(params)
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '档案检索失败')
            return
          }
          this.candidateRows = res.result || []
        })
        .catch(() => {
          this.candidateRows = []
        })
        .finally(() => {
          this.pickerLoading = false
        })
    },

    /** 该档案是否已挂在本历史档案下（候选表的「关联情况」列） */
    isLinked (row) {
      if (!row || !row.id) return false
      return this.linkedArchives.some((item) => item.id === row.id)
    },

    handleRelatedSelect (keys) {
      this.relatedSelected = keys || []
    },

    handleCandidateSelect (keys) {
      this.candidateSelected = keys || []
    },

    /**
     * 一次关联选中的多份（1:N 的主入口）。
     *
     * ★ 已挂过的由后端幂等跳过（返回的是「实际新增份数」），所以提示语用后端返回值，
     *   不能用勾选数 —— 否则「勾了 3 份、其中 1 份早就挂过」会提示 3 份，与结果不符。
     */
    handleLinkSelected (ids, source) {
      if (!this.detail || !ids || !ids.length) return
      const id = this.detail.id
      this.busy = true
      linkCompletionArchives(id, ids)
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '关联失败')
            return
          }
          const added = Number(res.result) || 0
          toast.success(added > 0 ? `已关联 ${added} 份扫描件` : '选中的档案都已关联，无需重复关联')
          if (source === 'picker') {
            this.candidateSelected = []
          } else {
            this.relatedSelected = []
          }
          // 先拿到权威详情再刷新列表，避免成功提示与页面状态短暂相反
          return this.loadDetail(id).then(() => this.$emit('changed'))
        })
        .catch((error) => {
          const response = error && error.response
          toast.error((response && response.data && response.data.message) || (error && error.message) || '关联失败')
        })
        .finally(() => {
          this.busy = false
        })
    },

    /** 取消其中一份（主扫描件被取消时后端自动提升下一份） */
    handleUnlink (row) {
      if (!this.detail || !row || !row.id) return
      const id = this.detail.id
      this.busy = true
      unlinkCompletionArchive(id, row.id)
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '取消关联失败')
            return
          }
          toast.success('已取消该份关联')
          return this.loadDetail(id).then(() => this.$emit('changed'))
        })
        .catch((error) => {
          const response = error && error.response
          toast.error((response && response.data && response.data.message) || (error && error.message) || '取消关联失败')
        })
        .finally(() => {
          this.busy = false
        })
    },

    /** 设为「主扫描件」（列表的「扫描件 = 已挂」筛选与导出读的就是它） */
    handleSetPrimary (row) {
      if (!this.detail || !row || !row.id) return
      const id = this.detail.id
      this.busy = true
      setPrimaryCompletionArchive(id, row.id)
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '设置失败')
            return
          }
          toast.success('已设为主扫描件')
          return this.loadDetail(id).then(() => this.$emit('changed'))
        })
        .catch((error) => {
          const response = error && error.response
          toast.error((response && response.data && response.data.message) || (error && error.message) || '设置失败')
        })
        .finally(() => {
          this.busy = false
        })
    },

    /* ---------------- 其它 ---------------- */

    handleEdit () {
      if (this.detail) this.$emit('edit', this.detail)
    },

    handleClose () {
      this.visible = false
      this.pickerVisible = false
      this.activeTab = 'basic'
      this.detail = null
      this.relatedArchives = []
      this.linkedArchives = []
      this.relatedSelected = []
      this.candidateSelected = []
      this.busy = false
    },

    /** 供父组件关闭（例如点「编辑」后先把详情收起来，不要直接改子组件的 $data） */
    close () {
      this.handleClose()
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.completion-detail {
  /*
    ★ 固定高度，切页签时弹窗高度不变（用户要求）。
    内容少的页（基本信息 / 数字化）留白，内容多的页（关联扫描件 + 全局搜索）在页内滚动 ——
    绝不让弹窗随页签忽高忽低。

    ★ 用 px 而不是 vh：大屏是 1920×1080 的定尺画布再 transform: scale(k)，
      vh 拿到的是**浏览器视口**高度（真实像素），在这里会被当成画布像素用，
      缩放后高度就不对了。宽度已经用 px（:width="1120"），高度同样用画布像素才一致。
  */
  height: 580px;
  max-height: 580px;
  min-height: 380px;
  display: flex;
  flex-direction: column;
  gap: var(--screen-space-2);
  // ScreenLoading 的遮罩是 position: absolute，直接父级必须有定位（README 第 6 节第 9 条）
  position: relative;

  /*
    ScreenLoading 的根节点直接渲染插槽（没有内层包装），所以让它成为纵向 flex 容器，
    页签内容区才能 flex:1 撑满剩余高度、并在超长时自己滚（而不是撑高弹窗）。
  */
  /deep/ .screen-loading {
    flex: 1 1 auto;
    min-height: 0;
    display: flex;
    flex-direction: column;
  }

  &__tags {
    display: inline-flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
  }

  &__head {
    display: flex;
    align-items: baseline;
    flex-wrap: wrap;
    gap: var(--screen-space-3);
    padding-bottom: var(--screen-space-2);
    border-bottom: 1px solid var(--screen-border-soft);
  }

  &__no {
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    font-size: var(--screen-font-md);
    color: var(--screen-accent);
  }

  &__name {
    margin: 0;
    font-size: var(--screen-font-lg);
    font-weight: 600;
    color: var(--screen-text);
  }

  &__code {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  /* 页签：紧贴标题行下方，与内容之间留一条分隔线（代替原来的三个 section 标题） */
  &__tabs {
    flex: 0 0 auto;
    margin-bottom: var(--screen-space-1);
  }

  /*
    页签内容区：撑满弹窗剩余高度；内容超长时**页内滚动**（弹窗高度不变）。
    滚动条留 2px 间隙，避免压住表格右侧的固定列。
  */
  &__pane {
    display: flex;
    flex-direction: column;
    gap: var(--screen-space-3);
    flex: 1 1 auto;
    min-height: 0;
    overflow-y: auto;
    padding-right: 2px;
  }

  /* 数字化进度：一条细轨 + 百分比，替代原来标题里那句「进度 0%」 */
  &__progress {
    display: flex;
    align-items: center;
    gap: var(--screen-space-2);
  }

  &__progress-track {
    flex: 1 1 auto;
    height: 5px;
    overflow: hidden;
    background: var(--screen-bar-track);
    border-radius: var(--screen-radius-pill);
  }

  &__progress-fill {
    display: block;
    height: 100%;
    background: var(--screen-accent);
    border-radius: inherit;
    transition: width 320ms var(--screen-ease);
  }

  &__progress-text {
    flex: 0 0 auto;
    font-family: var(--screen-font-number-family);
    font-variant-numeric: tabular-nums;
    font-size: var(--screen-font-sm);
    color: var(--screen-accent);
  }

  /* 「已数字化但没挂扫描件」的告警：左侧色条 + 一行说明，不用大块 alert */
  &__warning {
    display: flex;
    align-items: flex-start;
    gap: 6px;
    margin: 0;
    padding: var(--screen-space-2) var(--screen-space-3);
    font-size: var(--screen-font-xs);
    line-height: 1.6;
    color: var(--screen-warning);
    background: rgba(245, 165, 36, 0.1);
    border-left: 2px solid var(--screen-warning);
    border-radius: var(--screen-radius-sm);

    /deep/ .screen-icon {
      flex: 0 0 auto;
      margin-top: 2px;
    }
  }

  &__kicker {
    font-size: var(--screen-font-xs);
    font-weight: 400;
    color: var(--screen-text-mute);
  }

  &__picker {
    display: flex;
    flex-direction: column;
    gap: var(--screen-space-2);
    padding: var(--screen-space-2);
    background: var(--screen-row-alt);
    border: 1px solid var(--screen-border);
    border-radius: var(--screen-radius);
  }

  &__picker-bar {
    display: flex;
    align-items: center;
    gap: var(--screen-space-2);
    min-width: 0;

    /deep/ .screen-input {
      flex: 1 1 auto;
      min-width: 0;
    }

    /deep/ .screen-btn {
      flex: 0 0 auto;
    }
  }

  // 候选区标题行：左侧口径说明 + 右侧「关联选中 / 全局搜索」
  &__block-bar {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: var(--screen-space-2);
    margin-top: var(--screen-space-2);

    .completion-detail__kicker {
      margin-right: auto;
    }
  }

  &__row-actions {
    display: inline-flex;
    align-items: center;
    gap: var(--screen-space-2);
    flex-wrap: wrap;
    justify-content: center;
  }

  &__link {
    .screen-link-action();

    &.is-danger {
      color: var(--screen-danger);
    }
  }

  &__muted {
    color: var(--screen-text-mute);
  }

  // 卷内文件列：数量 + 体积（DetailModal 两个数都要给，体积能反映扫描质量）
  &__files {
    display: inline-flex;
    align-items: baseline;
    gap: 5px;
  }

  &__files-size {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }
}

@media (max-width: 1200px) {
  .completion-detail__picker-bar {
    flex-wrap: wrap;
  }
}
</style>
