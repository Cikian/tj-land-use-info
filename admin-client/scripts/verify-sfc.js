/**
 * 校验新增的 .vue 单文件组件：
 *  ① template 能否被 vue-template-compiler 编译（捕获模板语法/指令错误）
 *  ② style 中 lang="less" 的块能否被 less 编译（捕获样式语法错误）
 *  ③ 每个组件是否都有 name 选项（jeecg 的 keep-alive 与调试依赖 name）
 *  ④ ★ a-descriptions 的 column/span 用法体检（见下方 checkDescriptions）
 *
 * 用法：node scripts/verify-sfc.js
 * 注意：本脚本只在开发期用于自检，不参与打包。
 */
const fs = require('fs')
const path = require('path')
const compiler = require('vue-template-compiler')
const less = require('less')

const files = [
  // 地图管理 · MVT 瓦片服务清单（2026-11 新增）+ 空间数据（SHP）导入弹窗
  'src/views/land/map/MvtServiceList.vue',
  'src/views/land/map/ShpImportModal.vue',
  // 数据管理 · 宗地 / 配套地块图形（GeoJSON）导入弹窗（2026-11 新增）
  'src/views/land/data/modules/LandGeoImportModal.vue',
  'src/views/land/data/modules/FacilityGeoImportModal.vue',
  // 数据管理 · 附件上传弹窗（2026-12-03 登记：加了「解压压缩包」开关，
  // 之前不在清单里，等于改完自检绿灯但其实没检查过它的模板 / less）
  'src/views/land/data/modules/AttachmentUploadModal.vue',
  'src/views/land/data/modules/AttachmentPreviewModal.vue',
  // 数据管理 · 总览三页（2026-11-16 登记：P2-01「重新进入复位」动了这三页，
  // 之前不在清单里，等于自检绿灯但其实没检查过它们的模板 / less）
  'src/views/land/data/LandEntry.vue',
  'src/views/land/data/FacilityEntry.vue',
  'src/views/land/data/DataRecycle.vue',
  // 档案管理 · 档案类别维护（同上，2026-11-16 登记）
  'src/views/land/archive/ArchiveCategoryList.vue',
  'src/views/land/archive/ArchiveList.vue',
  'src/views/land/archive/ArchiveQuery.vue',
  'src/views/land/archive/ArchiveStatistics.vue',
  // 道路设施验收及移交资料台账（方案 2.3.2 第 7 项；api/land/ledger.js 不是 SFC，无需列在这里）
  'src/views/land/archive/RoadAcceptanceLedger.vue',
  'src/views/land/archive/modules/LedgerSearchForm.vue',
  'src/views/land/archive/modules/LedgerTable.vue',
  'src/views/land/archive/modules/LedgerModal.vue',
  'src/views/land/archive/modules/LedgerDetailModal.vue',
  'src/views/land/archive/modules/LedgerImportModal.vue',
  // 道路交付及养护协议移交事项（方案 2.3.2 第 6 项；api/land/handover.js 不是 SFC）
  'src/views/land/archive/RoadHandoverList.vue',
  'src/views/land/archive/modules/HandoverSearchForm.vue',
  'src/views/land/archive/modules/HandoverTable.vue',
  'src/views/land/archive/modules/HandoverModal.vue',
  'src/views/land/archive/modules/HandoverDetailModal.vue',
  // 竣工验收项目历史工程资料数字化档案（方案 2.3.2 第 8 项；api/land/completion.js 不是 SFC）
  'src/views/land/archive/CompletionArchiveList.vue',
  'src/views/land/archive/modules/CompletionSearchForm.vue',
  'src/views/land/archive/modules/CompletionTable.vue',
  'src/views/land/archive/modules/CompletionModal.vue',
  'src/views/land/archive/modules/CompletionDetailModal.vue',
  // 1118 P2-06 竣工验收历史档案「批量关联档案」（多选 + 事务提交，2026-11-19 新增）
  'src/views/land/archive/modules/CompletionBatchLinkModal.vue',
  'src/views/land/archive/modules/ArchiveDetailModal.vue',
  'src/views/land/archive/modules/ArchiveFileTable.vue',
  // 档案卷内文件在线预览（Office/WPS 走 kkFileView）
  'src/views/land/archive/modules/ArchiveFilePreviewModal.vue',
  'src/views/land/archive/modules/ArchiveModal.vue',
  'src/views/land/archive/modules/ArchiveSearchForm.vue',
  'src/views/land/archive/modules/ArchiveTable.vue',
  // P2-07 档案维护「项目视图」（项目 → 案卷 → 材料类别 → 文件的聚合树，2026-11-16 新增）
  'src/views/land/archive/modules/ArchiveProjectTree.vue',
  'src/views/land/archive/modules/CategoryPicker.vue',
  'src/views/land/archive/modules/ProjectPicker.vue',
  // 2026-12-01 新增：类别「迁移并移除 / 合并」弹窗（有文件的类别不再只能逐个改文件）
  'src/views/land/archive/modules/CategoryMigrateModal.vue',
  'src/views/land/document/DocReceiveList.vue',
  'src/views/land/document/DocSendList.vue',
  'src/views/land/document/modules/DocArchiveModal.vue',
  'src/views/land/document/modules/DocAttachmentTable.vue',
  // 配套附件管理（附件目录树按材料类型分组）
  'src/views/land/data/AttachmentList.vue',
  'src/views/land/data/modules/AttachmentTreeList.vue',
  'src/views/land/data/modules/AttachmentTypeGroups.vue',
  // 数据管理附件预览（Office/WPS 走 kkFileView）
  'src/views/land/data/modules/AttachmentPreviewModal.vue',
  'src/views/land/document/modules/DocDetailModal.vue',
  'src/views/land/document/modules/DocFlowModal.vue',
  'src/views/land/document/modules/DocReceiveModal.vue',
  'src/views/land/document/modules/DocSendModal.vue',
  'src/views/land/document/modules/UserSelect.vue',
  // 提级论证管理（api/land/escalation.js 不是 SFC，无需列在这里）
  'src/views/land/escalation/EscalationEntryList.vue',
  'src/views/land/escalation/EscalationQuery.vue',
  'src/views/land/escalation/EscalationLedger.vue',
  'src/views/land/escalation/EscalationAudit.vue',
  'src/views/land/escalation/modules/EscalationFormModal.vue',
  'src/views/land/escalation/modules/EscalationSearchForm.vue',
  'src/views/land/escalation/modules/EscalationTable.vue',
  'src/views/land/escalation/modules/EscalationMaterialTable.vue',
  'src/views/land/escalation/modules/EscalationRecordPanel.vue',
  'src/views/land/escalation/modules/EscalationDetailModal.vue',
  'src/views/land/escalation/modules/EscalationStatCharts.vue',
  // 统计预警 · 分级预警维护页（2026-11-02 新增；api/land/statWarning.js 不是 SFC，无需列在这里）
  // ★ 必须登记：不登记 = 自检绿灯但其实没检查过新增页（本清单是硬编码的，不会自动发现新文件）
  'src/views/land/stat/WarningLevelList.vue',
  'src/views/land/stat/modules/WarningLevelModal.vue',
  'src/views/land/stat/DecisionOpinionList.vue',
  'src/views/land/stat/modules/DecisionOpinionModal.vue'
]

let failed = 0
const tasks = []

/**
 * ④ a-descriptions 的 column / span 体检。
 *
 * antd（ant-design-vue/lib/descriptions/index.js）按「本行 span 之和 == column」来切行，
 * 一旦某个 span 超过它所在行的剩余列数，就会 console.error：
 *   [antdv: Descriptions] Sum of column `span` in a line exceeds `column` of Descriptions.
 *
 * 两个容易踩的坑：
 *   坑1 —— column 写成响应式对象（{ xxl: 2, ..., xs: 1 }）时，screens 在**首次渲染**还是空的，
 *          getColumn() 会兜底返回 3。于是「配置里最大只有 2」也可能按 3 列去切而溢出。
 *          结论：**只要用了 >1 的 span，column 就应该写成数字**（除非该 span 恰好是最后一项）。
 *   坑2 —— 最后一项的 span 其实会被 antd 强制改写成「本行剩余列数」
 *          （cloneElement(itemNode, { props: { span: leftSpans } })），
 *          所以最后一项写 :span 对渲染毫无影响，却会让记账溢出。**最后一项不要写 span**。
 *
 * 这里做静态近似：取 a-descriptions 块，看它的 column 写法 + 各 item 的 span。
 */
function checkDescriptions (file, template) {
  const descRe = /<a-descriptions\b([^>]*)>([\s\S]*?)<\/a-descriptions>/g
  let m
  while ((m = descRe.exec(template)) !== null) {
    const attrs = m[1]
    const inner = m[2]
    const columnAttr = /\s:column\s*=\s*"([^"]*)"/.exec(attrs) || /\scolumn\s*=\s*"([^"]*)"/.exec(attrs)
    const columnIsObject = columnAttr && columnAttr[1].trim().startsWith('{')

    // 逐个 item 取 span（只关心显式写了 :span 的）
    const itemRe = /<a-descriptions-item\b([^>]*?)\/?>/g
    const items = []
    let im
    while ((im = itemRe.exec(inner)) !== null) {
      const spanMatch = /\s:span\s*=\s*"(\d+)"/.exec(im[1])
      items.push({ span: spanMatch ? parseInt(spanMatch[1], 10) : 1, hasSpan: !!spanMatch, raw: im[1].trim() })
    }
    if (!items.length) {
      continue
    }

    // 坑2：最后一项不该写 :span
    const last = items[items.length - 1]
    if (last.hasSpan) {
      console.error(`✗ ${file}：a-descriptions 的**最后一项**写了 :span="${last.span}"。` +
        'antd 会把最后一项的 span 强制改写成本行剩余列数，写它不影响渲染，却会导致' +
        '「span 之和超过 column」误报告警。请去掉。')
      failed++
    }

    // 坑1：存在非末项的 span>1，却把 column 写成响应式对象
    const nonLastBigSpan = items.slice(0, -1).some(it => it.span > 1)
    if (nonLastBigSpan && columnIsObject) {
      console.error(`✗ ${file}：a-descriptions 里有一项非末项的 span>1，但 column 写成了响应式对象 ` +
        `${columnAttr[1]}。首次渲染时 antd 的 getColumn() 会兜底成 3，容易与实际列数不一致而告警；` +
        '请把 column 改成数字。')
      failed++
    }
    // 非末项 span 必须 <= 所有断点的最小列数（这里只能对对象写法做粗略检查）
    if (nonLastBigSpan && columnIsObject) {
      const nums = (columnAttr[1].match(/:\s*(\d+)/g) || []).map(s => parseInt(s.replace(/[^\d]/g, ''), 10))
      const min = nums.length ? Math.min(...nums) : 3
      const biggest = Math.max(...items.slice(0, -1).map(it => it.span))
      if (biggest > min) {
        console.error(`✗ ${file}：a-descriptions 非末项的 span=${biggest} 大于断点最小列数 ${min}，` +
          '在窄屏断点下必然告警。')
        failed++
      }
    }
  }
}

files.forEach(file => {
  const full = path.resolve(process.cwd(), file)
  if (!fs.existsSync(full)) {
    console.error(`✗ 文件不存在：${file}`)
    failed++
    return
  }
  const source = fs.readFileSync(full, 'utf8')
  const parsed = compiler.parseComponent(source)

  // ① 模板编译
  if (!parsed.template) {
    console.error(`✗ ${file}：缺少 <template>`)
    failed++
  } else {
    const result = compiler.compile(parsed.template.content)
    if (result.errors && result.errors.length) {
      console.error(`✗ ${file}：模板编译错误`)
      result.errors.forEach(msg => console.error(`    ${msg}`))
      failed++
    }
    if (result.tips && result.tips.length) {
      result.tips.forEach(msg => console.warn(`! ${file}：${msg}`))
    }
    // ④ a-descriptions 的 column/span 体检
    checkDescriptions(file, parsed.template.content)
  }

  // ② 脚本里是否有 name
  const script = parsed.script ? parsed.script.content : ''
  if (!/name\s*:\s*['"]/.test(script)) {
    console.error(`✗ ${file}：缺少 name 选项`)
    failed++
  }

  // ③ less 编译（可能有多个 style 块，其中一个是非 scoped 的全局块）
  ;(parsed.styles || []).forEach((style, index) => {
    if (style.lang !== 'less') {
      return
    }
    tasks.push(
      less.render(style.content, { filename: full })
        .catch(err => {
          console.error(`✗ ${file}：style[${index}] less 编译失败 —— ${err.message}`)
          failed++
        })
    )
  })
})

Promise.all(tasks).then(() => {
  if (failed) {
    console.error(`\n共有 ${failed} 个问题。`)
    process.exit(1)
  }
  console.log(`✓ ${files.length} 个 .vue 文件：模板编译、less 编译、name 检查全部通过。`)
})
