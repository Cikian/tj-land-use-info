<template>
  <a-card :bordered="false" class="facility-entry">
    <!-- ============ 页头 ============ -->
    <div class="page-head">
      <div class="page-head__text">
        <h2 class="page-head__title">配套地块数据录入</h2>
        <p class="page-head__desc">
          方案 2.3.1（三）第 2 项。<b>1 宗地 N 配套项目</b>：先选出让宗地，再维护它下面的配套项目。
          <b>「六大阶段 29 环节进度」已于 2026-12-03 按业务要求停用</b>，本页只做「宗地 → 配套项目」。
          停用原因：现场是按单位统一收表填报，不逐环节上报开始/结束时间，逐环节录入既没人填也填不准；
          环节数据因此不再采信，依赖它的阶段状态汇总、工作日推算与逾期标红一并在本页下线
          （后端接口与历史数据仍留在库里，未删除）。
        </p>
      </div>
      <div class="page-head__actions">
        <a-button
          v-has="'land:data:facility'"
          type="primary"
          icon="plus"
          :disabled="!currentLand"
          @click="handleAddFacility">
          新增配套项目
        </a-button>
        <a-button
          v-has="'land:data:facility'"
          icon="upload"
          @click="handleGeoImport">导入地块图形</a-button>
        <a-button icon="reload" :loading="loading" @click="refresh">刷新</a-button>
      </div>
    </div>

    <!-- ============ 第一步：选宗地 ============ -->
    <div class="land-picker">
      <div class="land-picker__label">
        <span class="land-picker__step">第一步</span>
        选择出让宗地
      </div>
      <a-select
        v-model="selectedCrzdbh"
        class="land-picker__select"
        show-search
        allow-clear
        placeholder="输入出让宗地编号或地块名称搜索（至少 1 个字）"
        :filter-option="false"
        :not-found-content="landSearching ? undefined : '没有匹配的宗地，请先到「经营性用地信息录入」新增'"
        @search="handleLandSearch"
        @change="handleLandChange">
        <a-spin v-if="landSearching" slot="notFoundContent" size="small" />
        <a-select-option v-for="item in landOptions" :key="item.crzdbh" :value="item.crzdbh">
          {{ item.label || (item.crzdbh + '（' + (item.dkmc || '未命名') + '）') }}
        </a-select-option>
      </a-select>

      <div v-if="currentLand" class="land-picker__info">
        <a-tag color="blue">{{ currentLand.crzdbh }}</a-tag>
        <span class="land-picker__name">{{ currentLand.dkmc || '未填写地块名称' }}</span>
        <span class="land-picker__meta">{{ currentLand.xzqh || '未填区划' }}</span>
        <span class="land-picker__meta">{{ currentLand.xmfl || '未填分类' }}</span>
        <span class="land-picker__count">已有 <b>{{ facilities.length }}</b> 个配套项目</span>
      </div>
      <div v-else class="land-picker__empty">
        <a-icon type="info-circle" />
        ★ 配套项目必须挂到已有宗地：后端会做宗地存在性校验。
        旧系统不校验，实测产生了 60 行「孤儿配套」—— 这些配套在按宗地关联的档案、收发文、台账里永远挂不上。
      </div>
    </div>

    <!-- ============ 未选宗地时的引导 ============ -->
    <a-empty v-if="!currentLand" class="facility-empty" description="请先在上方选择一个出让宗地">
      <span slot="description">
        请先在上方选择一个出让宗地，再维护它的配套项目
      </span>
    </a-empty>

    <!-- ============ 第二步：配套项目列表 ============ -->
    <template v-else>
      <div class="facility-section">
        <div class="section-head">
          <span class="section-head__title">第二步 · 配套项目</span>
        </div>

        <a-table
          rowKey="id"
          size="small"
          :columns="facilityColumns"
          :dataSource="facilities"
          :loading="loading"
          :pagination="false"
          :scroll="{ x: 1110 }">
          <template slot="ptxmmc" slot-scope="text, record">
            <a class="cell-link" @click="handleDetail(record)">{{ text }}</a>
          </template>
          <template slot="ptsslb" slot-scope="text">
            <a-tag v-if="text">{{ text }}</a-tag>
            <span v-else>—</span>
          </template>
          <template slot="action" slot-scope="text, record">
            <a-button size="small" type="link" icon="eye" @click="handleDetail(record)">详情</a-button>
            <a-button v-has="'land:data:facility'" size="small" type="link" icon="edit" @click="handleEditFacility(record)">编辑</a-button>
            <a-button
              v-has="'land:data:facility'"
              size="small"
              type="link"
              class="is-danger"
              icon="delete"
              @click="handleRemoveFacility(record)">移除</a-button>
          </template>
        </a-table>
      </div>
    </template>

    <!-- ============ 弹窗 ============ -->
    <facility-form-modal ref="facilityForm" @ok="loadFacilities" />
    <facility-geo-import-modal ref="geoImportModal" @ok="loadFacilities" />
    <facility-detail-modal ref="facilityDetail" />
  </a-card>
</template>

<script>
  import FacilityFormModal from './modules/FacilityFormModal'
  import FacilityGeoImportModal from './modules/FacilityGeoImportModal'
  import FacilityDetailModal from './modules/FacilityDetailModal'
  import { queryFacilityByLand, deleteFacility } from '@/api/land/facilityAdmin'
  import { queryLandOptions } from '@/api/land/landData'
  import resetOnActivate from '../mixins/resetOnActivate'

  /**
   * 配套地块数据录入（方案 2.3.1（三）第 2 项）
   *
   * 两步式页面：选宗地 → 维护配套项目。
   *
   * ★ 为什么坚持「先选宗地」这一层，而不是直接给一张全量配套列表：
   *   配套项目的业务语义是「宗地下的一个配套子项」，脱离宗地看列表，
   *   用户面对 1433 行既不知道从哪里下手，也看不出哪个宗地的配套还没做。
   *   所以入口按「宗地 → 配套」的层级走，与业务的心智模型一致。
   *
   * ★ 29 环节进度为什么整块下线（2026-12-03 业务要求）：
   *   现场是按单位统一收表填报，不逐环节上报开始/结束时间，逐环节录入既没人填也填不准；
   *   环节数据一旦不采信，它的下游（阶段状态汇总、工作日推算、逾期标红）就没有可信输入，
   *   所以入口、列表列与第三步骤区块一起下掉，而不是留个空壳让人以为还能填。
   *   接口、表与历史数据都还在（本页只是不再消费），是为可回滚：业务若要重启此功能，
   *   不需要重做后端与数据，改回来即可。
   */
  export default {
    name: 'FacilityEntry',
    components: { FacilityFormModal, FacilityDetailModal, FacilityGeoImportModal },
    /*
     * 普通离开再进入时复位（清单 P2-01）。
     * 本页没有分页、也没有传统检索表单，但「选择出让宗地」实质就是这一页的检索条件 ——
     * 它决定右侧配套列表是哪个宗地的。缓存的实例会记住上次选的宗地，
     * 回来时看到的是一个宗的配套，很容易被当成本模块的全部内容。
     * 契约见 mixins/resetOnActivate.js。
     */
    mixins: [resetOnActivate],
    data () {
      return {
        loading: false,
        // ---- 宗地 ----
        selectedCrzdbh: undefined,
        currentLand: null,
        landOptions: [],
        landSearching: false,
        // ---- 配套 ----
        facilities: [],
        facilityColumns: [
          { title: '配套项目名称', dataIndex: 'ptxmmc', width: 220, fixed: 'left', scopedSlots: { customRender: 'ptxmmc' } },
          { title: '配套设施类别', dataIndex: 'ptsslb', width: 110, scopedSlots: { customRender: 'ptsslb' } },
          { title: '建设性质', dataIndex: 'jsxx', width: 90, customRender: text => text || '—' },
          { title: '道路等级', dataIndex: 'dldj', width: 110, customRender: text => text || '—' },
          { title: '长度(米)', dataIndex: 'cd', width: 100, customRender: text => (text === null || text === undefined ? '—' : text) },
          { title: '投资估算(万元)', dataIndex: 'tzgs', width: 120, customRender: text => (text === null || text === undefined ? '—' : text) },
          { title: '建设单位', dataIndex: 'jsdw', width: 160, customRender: text => text || '—' },
          { title: '操作', dataIndex: 'action', width: 200, fixed: 'right', scopedSlots: { customRender: 'action' } }
        ]
      }
    },
    methods: {
      refresh () {
        if (this.currentLand) {
          this.loadFacilities()
        }
      },
      /**
       * keep-alive 重新进入时的复位入口（由 mixins/resetOnActivate.js 调用）。
       *
       * 回到「还没选宗地」的初始状态：清掉宗地选择、已选宗地、配套列表与远程搜索候选。
       * 这里**不重新取数**：本页没有「无条件列表」可查，未选宗地时后端也没有对应接口，
       * 初进页面本来就是空的（data() 里 facilities 为空数组）。
       */
      resetSearch () {
        this.selectedCrzdbh = undefined
        this.currentLand = null
        this.landOptions = []
        this.facilities = []
      },

      // ---------------- 宗地搜索 ----------------

      /**
       * 宗地远程搜索。
       *
       * ★ 用远程搜索而不是一次性拉全表：宗地有 848 条，全拉下来
       *   既慢又让用户在下拉里翻不到底。远程搜索按关键字查，返回最多 50 条。
       */
      handleLandSearch (keyword) {
        const value = (keyword || '').trim()
        if (!value) {
          this.landOptions = []
          return
        }
        this.landSearching = true
        queryLandOptions({ keyword: value, limit: 50 }).then(res => {
          this.landOptions = res.success && res.result ? res.result : []
        }).catch(() => {
          this.landOptions = []
        }).finally(() => {
          this.landSearching = false
        })
      },
      handleLandChange (crzdbh) {
        if (!crzdbh) {
          this.currentLand = null
          this.facilities = []
          return
        }
        // 从已加载的选项里带出宗地信息（避免再查一次详情接口）
        const hit = this.landOptions.filter(item => item.crzdbh === crzdbh)[0]
        this.currentLand = hit || { crzdbh }
        this.loadFacilities()
      },

      // ---------------- 配套项目 ----------------

      loadFacilities () {
        if (!this.currentLand) {
          return
        }
        this.loading = true
        queryFacilityByLand(this.currentLand.crzdbh).then(res => {
          this.facilities = res.success && res.result ? res.result : []
        }).catch(() => {
          this.facilities = []
        }).finally(() => {
          this.loading = false
        })
      },
      handleAddFacility () {
        if (!this.currentLand) {
          this.$message.warning('请先选择出让宗地')
          return
        }
        this.$refs.facilityForm.open(null, this.currentLand)
      },
      /** 打开「导入配套地块图形（GeoJSON）」弹窗（导入不需要先选宗地，按名称匹配） */
      handleGeoImport () {
        this.$refs.geoImportModal.open()
      },
      handleEditFacility (record) {
        this.$refs.facilityForm.open(record.id, this.currentLand)
      },
      handleDetail (record) {
        this.$refs.facilityDetail.open(record.id)
      },
      handleRemoveFacility (record) {
        const self = this
        this.$confirm({
          title: `确认移除配套项目「${record.ptxmmc}」吗？`,
          content: '移除是软删，之后可在「数据更新与移除」里恢复。',
          okText: '移除',
          okType: 'danger',
          cancelText: '取消',
          onOk () {
            return deleteFacility(record.id).then(res => {
              if (!res.success) {
                self.$message.error(res.message)
                return
              }
              self.$message.success('已移除')
              self.loadFacilities()
            })
          }
        })
      }
    }
  }
</script>

<style lang="less" scoped>
  @border-color: #e2e8f0;
  @text-muted: #475569;
  @text-weak: #94a3b8;

  .facility-entry {
    /deep/ .ant-card-body {
      padding: 16px;
    }

    .page-head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 16px;
      padding-bottom: 14px;
      margin-bottom: 14px;
      border-bottom: 1px solid @border-color;

      &__title {
        margin: 0 0 6px;
        font-size: 18px;
        font-weight: 600;
        color: #0f172a;
      }

      &__desc {
        max-width: 980px;
        margin: 0;
        font-size: 12px;
        line-height: 20px;
        color: @text-muted;

        b {
          color: #0f172a;
        }
      }

      &__actions {
        display: flex;
        flex: 0 0 auto;
        gap: 8px;
      }
    }

    /* ---------- 第一步：选宗地 ---------- */
    .land-picker {
      padding: 12px 16px;
      margin-bottom: 14px;
      background: #f8fafc;
      border: 1px solid @border-color;
      border-radius: 8px;

      &__label {
        display: flex;
        align-items: center;
        gap: 8px;
        margin-bottom: 8px;
        font-size: 13px;
        font-weight: 600;
        color: #0f172a;
      }

      &__step {
        padding: 0 8px;
        font-size: 12px;
        font-weight: 400;
        line-height: 20px;
        color: #fff;
        background: #2e7cf6;
        border-radius: 10px;
      }

      &__select {
        min-width: 420px;
        max-width: 640px;
      }

      &__info {
        display: flex;
        flex-wrap: wrap;
        gap: 10px;
        align-items: center;
        margin-top: 10px;
        font-size: 13px;
      }

      &__name {
        font-weight: 600;
        color: #0f172a;
      }

      &__meta {
        color: @text-muted;
      }

      &__count {
        color: @text-weak;

        b {
          color: #2e7cf6;
        }
      }

      &__empty {
        display: flex;
        gap: 8px;
        margin-top: 10px;
        font-size: 12px;
        line-height: 20px;
        color: @text-weak;
      }
    }

    .facility-empty {
      padding: 40px 0;
    }

    /* ---------- 区块标题 ---------- */
    /* 环节进度下线后这里只剩一个标题，去掉 flex 与两端对齐（没有第二个子项可对齐） */
    .section-head {
      margin-bottom: 10px;

      &__title {
        font-size: 14px;
        font-weight: 600;
        color: #0f172a;
      }
    }

    .facility-section {
      margin-bottom: 16px;
    }

    .cell-link {
      color: #2e7cf6;
    }

    .is-danger {
      color: #ff4d4f;
    }
  }
</style>
