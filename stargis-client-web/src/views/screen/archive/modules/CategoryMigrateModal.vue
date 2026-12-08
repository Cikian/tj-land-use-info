<template>
  <!--
    CategoryMigrateModal 类别「迁移并移除 / 合并」弹窗（大屏端）
    ------------------------------------------------------------------
    与管理端 admin-client/…/modules/CategoryMigrateModal.vue 同一口径、同一后端接口：
      · 子树内有卷内文件 → 必须选目标类别，文件批量改挂过去，再删整棵子树；
      · 子树内没有文件 → 不需要目标类别，整棵空子树一次删掉。
    「移除」和「合并到…」共用一个弹窗，文案按 mode 切换。
  -->
  <screen-modal
    :visible.sync="visible"
    :title="title"
    :width="620"
    :confirm-loading="submitting"
    :ok-text="okText"
    cancel-text="取消"
    @ok="handleOk"
    @cancel="close"
  >
    <screen-loading :loading="impactLoading" text="正在统计影响范围…" :overlay="false">
      <p class="category-migrate__summary">{{ summary }}</p>

      <screen-field
        v-if="needTarget"
        label="文件迁到"
        required
        :label-width="'84px'"
        :error="error"
      >
        <screen-tree-select
          :value="targetId"
          :nodes="targetNodes"
          placeholder="选择最末一级类别"
          :leaf-only="true"
          :clearable="false"
          :invalid="!!error"
          @input="handleTargetChange"
        />
      </screen-field>

      <p v-if="impactError" class="category-migrate__error">{{ impactError }}</p>
    </screen-loading>
  </screen-modal>
</template>

<script>
import {
  ScreenModal,
  ScreenLoading,
  ScreenField,
  ScreenTreeSelect
} from '@/components/screen'
import { toast } from '@/components/screen/toast'
import {
  queryArchiveCategoryImpact,
  queryArchiveCategoryTree,
  deleteArchiveCategoryWithMigrate
} from '@/api/land/archiveCategory'

export default {
  name: 'CategoryMigrateModal',
  components: { ScreenModal, ScreenLoading, ScreenField, ScreenTreeSelect },
  data () {
    return {
      visible: false,
      submitting: false,
      impactLoading: false,
      impactError: '',
      error: '',
      /** remove = 移除；merge = 合并到其他类别（后端动作相同，文案不同） */
      mode: 'remove',
      source: null,
      impact: null,
      targetId: '',
      targetNodes: []
    }
  },
  computed: {
    isMerge () {
      return this.mode === 'merge'
    },
    title () {
      return this.isMerge ? '合并类别' : '移除类别'
    },
    okText () {
      if (!this.needTarget) return '确认移除'
      return this.isMerge ? '合并' : '迁移并移除'
    },
    /** 子树内有文件 → 必须选目标类别 */
    needTarget () {
      return !!(this.impact && this.impact.fileCount > 0)
    },
    sourceName () {
      const impact = this.impact || {}
      return impact.fullPathName || impact.categoryName || (this.source && this.source.name) || ''
    },
    childText () {
      const count = (this.impact && this.impact.descendantCategoryCount) || 0
      return count > 0 ? `及其 ${count} 个子类别` : ''
    },
    summary () {
      if (this.impactError) {
        return '无法确认该类别的影响范围，暂时不能移除。'
      }
      if (!this.impact) {
        return '正在统计该类别下的文件与子类别…'
      }
      const action = this.isMerge ? '合并后' : '移除后'
      if (this.needTarget) {
        return `${action}「${this.sourceName}」${this.childText}会从类别树消失；` +
          `其下 ${this.impact.fileCount} 个卷内文件（涉及 ${this.impact.archiveCount} 个档案）会改挂到所选类别。`
      }
      return `${action}「${this.sourceName}」${this.childText}会从类别树消失；该类别下没有卷内文件，不需要迁移。`
    }
  },
  methods: {
    /**
     * @param {object} node 类别树节点（需 id / name / fullPathName）
     * @param {string} mode remove / merge
     */
    open (node, mode) {
      if (!node || !node.id) {
        toast.warning('请先选择类别')
        return
      }
      this.source = node
      this.mode = mode === 'merge' ? 'merge' : 'remove'
      this.impact = null
      this.impactError = ''
      this.error = ''
      this.targetId = ''
      this.targetNodes = []
      this.visible = true
      this.loadImpact()
      this.loadTargetNodes()
    },
    loadImpact () {
      this.impactLoading = true
      return queryArchiveCategoryImpact(this.source.id)
        .then((res) => {
          if (res && res.success) {
            this.impact = res.result || null
          } else {
            this.impactError = (res && res.message) || '影响范围查询失败'
            toast.error(this.impactError)
          }
        })
        .finally(() => {
          this.impactLoading = false
        })
    },
    /**
     * 目标类别候选：只取启用类别，并让后端把「本类别这棵子树」整棵剪掉
     * （迁进去马上又要删，等价于白忙一场）。非叶子由 leaf-only 负责不可选。
     */
    loadTargetNodes () {
      return queryArchiveCategoryTree({ status: 1, excludeId: this.source.id })
        .then((res) => {
          this.targetNodes = (res && res.success && res.result) || []
        })
    },
    handleTargetChange (value) {
      this.targetId = value
      this.error = ''
    },
    handleOk () {
      if (this.impactError) {
        toast.warning(this.impactError)
        return
      }
      if (this.needTarget && !this.targetId) {
        this.error = '请选择文件迁移到的类别'
        return
      }
      this.submit()
    },
    submit () {
      const payload = { id: this.source.id }
      if (this.needTarget) {
        payload.targetCategoryId = this.targetId
      }
      this.submitting = true
      deleteArchiveCategoryWithMigrate(payload)
        .then((res) => {
          if (!res || !res.success) {
            toast.error((res && res.message) || '操作失败')
            return
          }
          const data = res.result || {}
          toast.success(this.buildSuccessText(data))
          this.$emit('ok', data)
          this.close()
        })
        .finally(() => {
          this.submitting = false
        })
    },
    /** 回执用后端返回的真实影响行数，不拿入参凑数 */
    buildSuccessText (data) {
      const parts = []
      if (data.migratedFileCount > 0) {
        parts.push(`${data.migratedFileCount} 个卷内文件已迁到「${data.targetCategoryName || ''}」`)
      }
      if (data.removedCategoryCount > 0) {
        parts.push(`移除类别 ${data.removedCategoryCount} 个`)
      }
      return parts.length ? parts.join('，') : '操作成功'
    },
    close () {
      this.visible = false
      this.impact = null
      this.impactError = ''
      this.error = ''
      this.targetId = ''
      this.targetNodes = []
      this.source = null
    }
  }
}
</script>

<style lang="less" scoped>
.category-migrate {
  &__summary {
    margin: 0 0 14px;
    font-size: 13px;
    line-height: 20px;
    color: #f5b74a;
  }

  &__error {
    margin: 10px 0 0;
    font-size: 12px;
    color: #ff6b6b;
  }
}
</style>
