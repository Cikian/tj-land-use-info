/** 地图管理右面板显隐与工具切换回归。 */
/* eslint-disable no-new-func */
const assert = require('assert')
const fs = require('fs')
const path = require('path')
const compiler = require('vue-template-compiler')

const file = path.resolve(__dirname, '../src/views/screen/map/index.vue')
const sfc = compiler.parseComponent(fs.readFileSync(file, 'utf8'))
const template = sfc.template.content
const styles = sfc.styles.map(style => style.content).join('\n')
const script = sfc.script.content
  .replace(/^import[\s\S]*?\bfrom\s+['"][^'"]+['"];?\s*$/gm, '')
  .replace('export default {', 'const component = {')

const dependencies = {
  MapToolPanel: {},
  queryAdapter: {},
  MapPickPanel: {},
  MapPlacePanel: {},
  MapAttrTable: {},
  queryLandAdminPage: () => {},
  queryFacilityAdminPage: () => {},
  SLICE_UNIQUE_FIELDS: {},
  ScreenResizeBar: {},
  ScreenSideRail: {},
  ScreenBottomDock: {},
  usePanelLayout: () => ({}),
  panelInset: () => 30,
  panelSlideDistance: () => 430,
  hf: {},
  mvtLayerTree: {}
}
const component = new Function(...Object.keys(dependencies), script + '\nreturn component')(...Object.values(dependencies))

assert.ok(/<div v-if="hasRightPanel" class="map-screen__right"/.test(template))
assert.ok(/<map-pick-panel v-else-if="activeTool === 'pick'"/.test(template))
assert.ok(/\.comprehensive-pop\s*\{[^}]*display:\s*flex\s*!important;[^}]*overflow-y:\s*hidden\s*!important;/s.test(styles), '综合查询外层限制滚动，由内部内容区处理实际溢出')
assert.ok(/\.comprehensive-pop\s+\.pop-body\s*\{[^}]*flex:\s*1 1 auto\s*!important;[^}]*overflow-y:\s*auto\s*!important;/s.test(styles), '综合查询表单区填满面板并仅在内容超出时滚动')
assert.ok(/\.ant-pagination-options-quick-jumper\s*\{[^}]*white-space:\s*nowrap\s*!important;/s.test(styles), '属性表快速跳页控件保持在同一行')

function activePopTool (activeTool) {
  return component.computed.activePopTool.call({ activeTool })
}

function hasRightPanel (activeTool) {
  return component.computed.hasRightPanel.call({ activeTool, activePopTool: activePopTool(activeTool) })
}

assert.strictEqual(hasRightPanel(''), false, '初始无活动功能时右面板隐藏')
assert.strictEqual(hasRightPanel('measureLine'), false, '直线量测不显示右面板')
assert.strictEqual(hasRightPanel('measureArea'), false, '面积量测不显示右面板')
assert.strictEqual(hasRightPanel('underground'), false, '地下模式不显示右面板')
assert.strictEqual(hasRightPanel('terrainHeight'), false, '高程开关不显示右面板')
for (const key of ['pick', 'place', 'road', 'spatial', 'attr', 'comp', 'stat', 'bookmark', 'tour', 'layers', 'terrainAlpha', 'hdExport']) {
  assert.strictEqual(hasRightPanel(key), true, key + ' 打开时显示右面板')
}

const layoutCalls = []
const vm = {
  activeTool: '',
  get hasRightPanel () { return hasRightPanel(this.activeTool) },
  layout: {
    right: { collapsed: true },
    bottom: { collapsed: true },
    setCollapsed (side, collapsed) {
      layoutCalls.push([side, collapsed])
      this[side].collapsed = collapsed
    }
  },
  placeRows: [],
  resetPickResult () {}
}

vm.activeTool = 'measureLine'
component.watch.activeTool.call(vm, 'measureLine')
vm.activeTool = ''
component.watch.activeTool.call(vm, '')
assert.deepStrictEqual(layoutCalls, [], '结束量测后不展开右侧面板')
assert.strictEqual(vm.hasRightPanel, false, '结束量测后不会回退到拾取面板')

vm.activeTool = 'pick'
component.watch.activeTool.call(vm, 'pick')
assert.deepStrictEqual(layoutCalls, [['right', false]], '打开拾取工具时确保右面板展开')
assert.strictEqual(vm.hasRightPanel, true)

console.log('地图管理右面板回归 26 项通过')
