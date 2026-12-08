/*
 * 档案类别「迁移并移除 / 合并」弹窗
 * ------------------------------------------------------------------
 * 解决的问题（2026-12-01 用户反馈）：
 *   类别下只要有卷内文件就删不掉，以前只能「档案维护 → 编辑 → 逐个文件改类别」，
 *   文件一多就是纯体力活。这里把「迁移」和「删除」合成一次操作：
 *   · 子树内有文件 → 必须选一个目标类别，文件批量改挂过去，再删整棵子树；
 *   · 子树内没有文件 → 不需要目标类别，整棵空子树一次删掉（不用再一个个删子类别）。
 *
 * 「移除」和「合并到…」共用本组件：两者后端动作完全相同，只是说法不同
 * （合并 = 把本类别并进目标类别），所以文案按 mode 切换，操作入口仍是两个，
 * 让用户按自己的心智模型点。
 */
<template>
  <a-modal
    :title="title"
    :width="600"
    :visible="visible"
    :confirmLoading="confirmLoading"
    :okText="okText"
    :okType="okType"
    :destroyOnClose="true"
    cancelText="取消"
    @ok="handleOk"
    @cancel="close">
    <a-spin :spinning="impactLoading">
      <a-alert type="warning" show-icon :message="summary" class="migrate__summary" />

      <a-form-model
        v-if="needTarget"
        ref="form"
        :model="model"
        :rules="rules"
        :label-col="{ span: 5 }"
        :wrapper-col="{ span: 19 }"
        class="migrate__form">
        <a-form-model-item label="文件迁到" prop="targetCategoryId">
          <category-picker
            ref="picker"
            v-model="model.targetCategoryId"
            :excludeId="sourceId"
            :allowClear="false"
            placeholder="选择最末一级类别" />
        </a-form-model-item>
      </a-form-model>

      <p v-if="impactError" class="migrate__error">{{ impactError }}</p>
    </a-spin>
  </a-modal>
</template>

<script>
  import CategoryPicker from './CategoryPicker'
  import { queryArchiveCategoryImpact, deleteArchiveCategoryWithMigrate } from '@/api/land/archiveCategory'

  export default {
    name: 'CategoryMigrateModal',
    components: { CategoryPicker },
    data () {
      return {
        visible: false,
        confirmLoading: false,
        impactLoading: false,
        impactError: '',
        /** remove = 移除；merge = 合并到其他类别（后端动作相同，文案不同） */
        mode: 'remove',
        sourceId: '',
        impact: null,
        model: { targetCategoryId: undefined },
        rules: {
          targetCategoryId: [{ required: true, message: '请选择文件迁移到的类别', trigger: 'change' }]
        }
      }
    },
    computed: {
      isMerge () {
        return this.mode === 'merge'
      },
      title () {
        return this.isMerge ? '合并类别' : '移除类别'
      },
      okType () {
        // 合并是把内容并进另一个类别，不是纯破坏性操作，用默认按钮色区分风险
        return this.isMerge ? 'primary' : 'danger'
      },
      okText () {
        if (!this.needTarget) {
          return '确认移除'
        }
        return this.isMerge ? '合并' : '迁移并移除'
      },
      /** 子树内有文件 → 必须选目标；没有文件则直接删 */
      needTarget () {
        return !!(this.impact && this.impact.fileCount > 0)
      },
      sourceName () {
        const impact = this.impact || {}
        return impact.fullPathName || impact.categoryName || ''
      },
      /** 子类别数量说法：0 个时不提 */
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
        return `${action}「${this.sourceName}」${this.childText}会从类别树消失；` +
          '该类别下没有卷内文件，不需要迁移。'
      }
    },
    methods: {
      /**
       * @param {object} node 类别树节点（需 id / name / fullPathName）
       * @param {string} mode remove / merge
       */
      open (node, mode) {
        if (!node || !node.id) {
          this.$message.warning('请先选择类别')
          return
        }
        this.sourceId = node.id
        this.mode = mode === 'merge' ? 'merge' : 'remove'
        this.impact = null
        this.impactError = ''
        this.model = { targetCategoryId: undefined }
        this.visible = true
        this.$nextTick(() => {
          this.$refs.form && this.$refs.form.clearValidate()
        })
        this.loadImpact()
      },
      loadImpact () {
        this.impactLoading = true
        return queryArchiveCategoryImpact(this.sourceId).then(res => {
          if (res.success) {
            this.impact = res.result || null
          } else {
            // 后端 fail-closed（校验不可用）时不要假装「0 个文件」，直接把原因给它
            this.impactError = res.message || '影响范围查询失败'
            this.$message.warning(this.impactError)
          }
        }).finally(() => {
          this.impactLoading = false
        })
      },
      handleOk () {
        if (this.impactError) {
          this.$message.warning(this.impactError)
          return
        }
        if (this.needTarget) {
          this.$refs.form.validate(valid => {
            if (valid) {
              this.submit()
            }
          })
          return
        }
        this.submit()
      },
      submit () {
        this.confirmLoading = true
        const payload = { id: this.sourceId }
        if (this.needTarget) {
          payload.targetCategoryId = this.model.targetCategoryId
        }
        deleteArchiveCategoryWithMigrate(payload).then(res => {
          if (res.success) {
            const data = res.result || {}
            this.$message.success(this.buildSuccessText(data))
            this.$emit('ok', data)
            this.close()
          } else {
            this.$message.warning(res.message)
          }
        }).finally(() => {
          this.confirmLoading = false
        })
      },
      /** 回执用真实计数（后端返回库内影响行数），不拿入参凑数 */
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
        this.sourceId = ''
        this.model = { targetCategoryId: undefined }
      }
    }
  }
</script>

<style lang="less" scoped>
  .migrate {
    &__summary {
      margin-bottom: 16px;
    }

    &__form {
      padding-top: 4px;
    }

    &__error {
      margin: 0;
      font-size: 13px;
      color: #cf1322;
    }
  }
</style>
