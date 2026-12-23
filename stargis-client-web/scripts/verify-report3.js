/** 报告3回归，直接运行页面方法，以隔离边界覆盖异常、清理与异步竞态。 */
/* eslint-disable no-new-func */
const assert = require('assert')
const fs = require('fs')
const path = require('path')
const compiler = require('vue-template-compiler')
const root = path.resolve(__dirname, '../src/views/screen')
function helpers (file, names) {
  const source = fs.readFileSync(path.join(root, file), 'utf8')
    .replace(/^import .*$/gm, '').replace(/^export const /gm, 'const ').replace(/export (async )?function /g, '$1function ').replace('export default', 'const directive =')
  return new Function(source + '\nreturn {' + names.join(',') + '}')()
}
const labels = helpers('analysis/labels.js', ['clearPluginLabels', 'normalizePipeProperties', 'readDepth'])
const statistics = helpers('analysis/statistics.js', ['installStatisticsLegend', 'captureStatisticsListeners'])
const query = helpers('map/queryAdapter.js', ['resetQueryState', 'distinctOptions', 'drawQueryHighlight', 'installQueryModelHighlight', 'preserveModelHighlightColor', 'clearHighlight'])
const estimate = helpers('analysis/estimate.js', ['estimateLandCode', 'readEstimateLand'])
const source = compiler.parseComponent(fs.readFileSync(path.join(root, 'analysis/index.vue'), 'utf8')).script.content
  .replace(/^import[\s\S]*?from ['"][^'"]+['"]\r?$/gm, '').replace('export default', 'return')
const deps = { AnalysisToolPanel: {}, ScreenResizeBar: {}, ScreenSideRail: {}, ScreenBottomDock: {}, ...labels, ...statistics, ...estimate }
const analysis = new Function(...Object.keys(deps), source)(...Object.values(deps))
let passed = 0
async function test (name, action) { await action(); passed++; console.log('通过 ' + name) }
function depthVm () {
  const added = []
  const messages = []
  return Object.assign({}, analysis.methods, { activeLabelTool: 'depthLabel',
added,
messages,
    addDepthLabelEntity: (point, text) => added.push({ point, text }),
    $screenToast: { info: text => messages.push(text) } })
}
async function run () {
  await test('统计插件只解绑本实例监听，保留其它模块回调', () => {
    const original = () => {}
    const owned = () => {}
    const other = () => {}
    const bus = { _events: { gjanalyse: [original] }, $off (key, handler) { this._events[key] = this._events[key].filter(item => item !== handler) } }
    const finish = statistics.captureStatisticsListeners(bus, 'gjanalyse')
    bus._events.gjanalyse.push(owned)
    const remove = finish()
    bus._events.gjanalyse.push(other)
    remove()
    assert.deepStrictEqual(bus._events.gjanalyse, [original, other])
  })
  await test('字段值超过100条，保留0与前导零并去重', () => {
    const values = query.distinctOptions([0, '001', '1.23456', ...Array.from({ length: 150 }, (_, i) => 'v' + i), null, '', 0])
    assert.strictEqual(values.length, 153)
    assert.deepStrictEqual(values.slice(0, 3).map(row => row.value), [0, '001', '1.23456'])
  })
  await test('清除查询类型、条件、结果与区域选择，保留场景源和行政区数据', () => {
    const vm = { dataType: '管线数据',
statisticFieldType: 'Sum',
currentType: 'Datasource',
layerName: '燃气管线',
currentLayerName: '燃气管线',
allCondition: 'a=1',
currentShape: {},
allParams: {},
searchListData: [1],
selectedXZQHData: ['和平区'],
townSelected: ['街道'],
      jiezhenSelect: { 和平区: ['街道'] },
layerDataOrigin: [1],
countyData: [2],
layerParams: { id: 1 },
ipagination: { current: 2, total: 697, pageSize: 6 } }
    query.resetQueryState(vm)
    assert.strictEqual(vm.dataType, undefined)
    assert.strictEqual(vm.statisticFieldType, undefined)
    assert.strictEqual(vm.currentType, '')
    assert.strictEqual(vm.layerName, '')
    assert.strictEqual(vm.currentLayerName, '')
    assert.strictEqual(vm.allCondition, '')
    assert.strictEqual(vm.currentShape, null)
    assert.deepStrictEqual(vm.searchListData, [])
    assert.deepStrictEqual(vm.jiezhenSelect, { 和平区: [] })
    assert.deepStrictEqual(vm.layerDataOrigin, [1])
    assert.deepStrictEqual(vm.countyData, [2])
    assert.strictEqual(vm.ipagination.current, 1)
    assert.strictEqual(vm.ipagination.total, 0)
    assert.strictEqual(vm.ipagination.pageSize, 6)
  })
  await test('管线定位与二维拾取同为青色，保留高度并支持遮挡材质', async () => {
    const source = { entities: { values: [{ polyline: {} }] } }
    const removed = []
    const messages = []
    let options
    let loaded
    const color = { withAlpha: alpha => ({ color, alpha }) }
    global.window = { Cesium: { GeoJsonDataSource: { load: async (geometry, style) => { options = style; return source } }, Color: { AQUA: color } },
      viewer: { dataSources: { add: async () => {}, remove: value => removed.push(value) }, flyTo: () => ({ then: resolve => resolve(true) }) } }
    const state = { sequence: 0, owner: { $screenToast: { info: message => messages.push(message) } } }
    await query.drawQueryHighlight(state, { type: 'Feature' })
    assert.strictEqual(options.stroke, color)
    assert.deepStrictEqual(options.fill, { color, alpha: 0.2 })
    assert.strictEqual(options.clampToGround, false)
    assert.strictEqual(options.strokeWidth, 6)
    assert.strictEqual(source.entities.values[0].polyline.width, 6)
    assert.strictEqual(source.entities.values[0].polyline.clampToGround, false)
    assert.strictEqual(source.entities.values[0].polyline.material, color)
    assert.strictEqual(source.entities.values[0].polyline.depthFailMaterial, color)
    const pickScript = compiler.parseComponent(fs.readFileSync(path.join(root, 'map/index.vue'), 'utf8')).script.content
    const pick = pickScript.slice(pickScript.indexOf('    drawPickHighlight ('), pickScript.indexOf('    clearPickHighlight ('))
    assert(pick.includes('material: Cesium.Color.AQUA,'))
    const coordinates = [[[117.1, 39.1, 0], [117.2, 39.2, 0]]]
    global.window.Cesium.GeoJsonDataSource.load = async (geojson, style) => { loaded = geojson; options = style; return source }
    await query.drawQueryHighlight(state, { type: 'MultiLineString', coordinates })
    assert.strictEqual(loaded.type, 'Feature')
    assert.strictEqual(loaded.geometry.type, 'MultiLineString')
    assert.strictEqual(loaded.geometry.coordinates, coordinates)
    assert.deepStrictEqual(loaded.properties, {})
    assert.deepStrictEqual(messages, [])
    assert.deepStrictEqual(removed, [source])
  })
  await test('退出工具时在途高亮不会重新留在地图', async () => {
    const source = { entities: { values: [] } }
    let finish
    const removed = []
    const state = { sequence: 0 }
    window.Cesium.GeoJsonDataSource.load = async () => source
    window.viewer.dataSources.add = () => new Promise(resolve => { finish = resolve })
    window.viewer.dataSources.remove = value => removed.push(value)
    const pending = query.drawQueryHighlight(state, {})
    await Promise.resolve()
    state.disposed = true
    finish()
    await pending
    assert(removed.includes(source))
  })
  await test('三维管线模型定位覆盖插件红色，切换与清除只还原本工具对象', () => {
    const colors = new Map([['other', 'other-tool-color']])
    const layer = { tiletype: '0', selectColorType: 0, setObjsColor: (id, color) => colors.set(id, color), removeObjsColor: id => colors.delete(id) }
    const vm = { currentLayerName: 'gas', tableCurrRow: { OID: 6 } }
    const state = { vm, sequence: 0 }
    const aqua = window.Cesium.Color.AQUA
    window.Cesium.SelectColorType = { MIX: 0, REPLACE: 1 }
    window.viewer.scene = { layers: { find: () => layer } }
    for (const key of ['RsterStarisGeometry', 'RsterDataSourceGeometry']) {
      vm[key] = () => {
        colors.set(vm.tableCurrRow.OID, 'red')
        return 'camera-preserved'
      }
    }
    query.installQueryModelHighlight(state, (key, make) => { vm[key] = make(vm[key]) })
    for (const type of ['0', '1', '3']) {
      layer.tiletype = type
      vm.tableCurrRow.OID = 6
      assert.strictEqual(vm.RsterDataSourceGeometry({}), 'camera-preserved')
      assert.strictEqual(colors.get(6), aqua)
      assert.strictEqual(layer.selectColorType, 1)
      vm.tableCurrRow.OID = 7
      vm.RsterStarisGeometry({})
      assert.strictEqual(colors.has(6), false)
      assert.strictEqual(colors.get(7), aqua)
      query.clearHighlight(state)
      assert.strictEqual(colors.has(7), false)
      assert.strictEqual(layer.selectColorType, 0)
      assert.strictEqual(colors.get('other'), 'other-tool-color')
    }
    layer.tiletype = 'other'
    vm.RsterDataSourceGeometry({})
    assert.strictEqual(colors.get(7), 'red')
    assert.strictEqual(state.modelHighlight, null)
  })
  await test('旧版管线光照只修正选中片元，新瓦片不重复修改且退出恢复程序', () => {
    const makeFragment = (name, text) => ({ name, sources: [text], clone () { return { ...this, sources: [...this.sources] } } })
    const original = {
      vertexShaderSource: { defines: ['REPLACE_SELECT_TYPE'] },
      fragmentShaderSource: makeFragment('S3MTilesNormalFP_3', 'void main(){gl_FragColor=vColor;}'),
      _attributeLocations: { aColor: 0 },
      isDestroyed: () => false
    }
    const commands = [{ shaderProgram: original }]
    const created = []
    const Cesium = {
      ShaderSource: { replaceMain: (text, name) => text.replace('void main()', 'void ' + name + '()') },
      ShaderProgram: { fromCache: options => {
        const program = { ...original, fragmentShaderSource: options.fragmentShaderSource, dead: false, isDestroyed () { return this.dead }, destroy () { this.dead = true } }
        created.push(program)
        return program
      } }
    }
    let frame
    let removed = false
    const scene = { context: {}, preRender: { addEventListener: callback => { frame = callback; return () => { removed = true } } } }
    const layer = { traverseRenderEntity: (params, visit) => commands.forEach(command => visit({ _colorCommand: command })) }
    const restore = query.preserveModelHighlightColor(scene, layer, Cesium)
    assert.strictEqual(created.length, 1)
    assert.strictEqual(commands[0].shaderProgram, created[0])
    const shader = created[0].fragmentShaderSource.sources.join('\n')
    assert(shader.includes('queryHighlightOriginalMain();if(fSelected > 0.9)'))
    assert(shader.includes('vec4(0.0,1.0,1.0,1.0)'))
    frame()
    assert.strictEqual(created.length, 1)
    commands.push({ shaderProgram: original })
    frame()
    assert.strictEqual(created.length, 2)
    restore()
    assert(removed)
    assert(commands.every(command => command.shaderProgram === original))
    assert(created.every(program => program.dead))
  })
  await test('新版材质已有选中输出时保留引擎着色器', () => {
    const original = { vertexShaderSource: { defines: ['REPLACE_SELECT_TYPE'] },
    fragmentShaderSource: {
      name: 'S3MTilesNormalFP_3', sources: ['varying float fSelected; void main(){}']
    } }
    const command = { shaderProgram: original }
    query.preserveModelHighlightColor({}, { traverseRenderEntity: (params, visit) => visit({ _colorCommand: command }) }, {
      ShaderProgram: { fromCache: () => { throw new Error('不应修改已有选中输出的程序') } }, ShaderSource: {}
    })()
    assert.strictEqual(command.shaderProgram, original)
  })
  await test('插件关闭标注两轮可重入，失败对象仍可重试', () => {
    let closed = 0
    const scope = { labelCus: [{ obj: { windowClose: () => closed++ } }], labelCoo: [{ obj: { windowClose: () => closed++ } }] }
    assert.strictEqual(labels.clearPluginLabels(scope), 2)
    scope.labelCoo.push({ obj: { windowClose: () => closed++ } })
    assert.strictEqual(labels.clearPluginLabels(scope), 1)
    assert.strictEqual(closed, 3)
    const failed = { obj: { windowClose: () => { throw new Error('失败') } } }
    scope.labelCus.push(failed)
    assert.strictEqual(labels.clearPluginLabels(scope), 0)
    assert.strictEqual(scope.labelCus[0], failed)
  })
  await test('埋深属性兼容S3M数组、大小写、0、米单位和空值', () => {
    assert.deepStrictEqual(labels.readDepth({ result: [{ name: 'QSMS', value: 0 }, { name: 'ZZMS', value: '2.35米' }] }), { start: 0, end: 2.35, single: null })
    assert.deepStrictEqual(labels.readDepth({ attributes: { qsms: '1.2m', zzms: '未知' } }), { start: 1.2, end: null, single: null })
    assert.deepStrictEqual(labels.readDepth({ values: [{ name: 'QSMS', value: 0.8 }, { name: 'ZZMS', value: 1.3 }] }), { start: 0.8, end: 1.3, single: null })
    assert.deepStrictEqual(labels.readDepth({ QSMS: '', ZZMS: Infinity }), { start: null, end: null, single: null })
    // 管点表只有一个埋深字段（MS / 埋深）时由 single 带出，埋深标注据此退化成「埋深：X」
    assert.deepStrictEqual(labels.readDepth({ MS: '3米' }), { start: null, end: null, single: 3 })
  })
  global.window = { Cesium: { JulianDate: { now: () => 1 } },
viewer: { scene: {
    pick: () => ({ id: { properties: { QSMS: 0, ZZMS: 2 }, polyline: { positions: { getValue: () => ['起点', '终点'] } } } }),
    pickPosition: () => '拾取点',
globe: { ellipsoid: {} }
  },
camera: { pickEllipsoid: () => null } } }
  await test('普通实体起终点埋深分别落在端点', async () => {
    const vm = depthVm()
    await vm.handleDepthPick({})
    assert.deepStrictEqual(vm.added.map(row => row.point), ['起点', '终点'])
    assert(vm.added[0].text.includes('0米'))
  })
  await test('S3M异步读取属性，无顶点时合并标注避免重叠', async () => {
    window.viewer.scene.pick = () => undefined
    // S3M 图层的 getAttributesById 返回 { values: [{ name, value }] }（与插件读法一致）
    window.viewer.scene.layers = { getSelectedLayer: () => ({ getSelection: () => ['7'],
getAttributesById: async ids => {
      assert.deepStrictEqual(ids, [7]); return { values: [{ name: 'QSMS', value: 1 }, { name: 'ZZMS', value: 2 }] }
    } }) }
    const vm = depthVm()
    await vm.handleDepthPick({})
    assert.strictEqual(vm.added.length, 1)
    assert(vm.added[0].text.includes('起点埋深：1米\n终点埋深：2米'))
  })
  await test('退出埋深工具后在途属性不会创建标注', async () => {
    let finish
    window.viewer.scene.layers.getSelectedLayer = () => ({ getSelection: () => [1], getAttributesById: () => new Promise(resolve => { finish = resolve }) })
    const vm = depthVm()
    const pending = vm.handleDepthPick({})
    vm.activeLabelTool = ''
    finish({ values: [{ name: 'QSMS', value: 9 }] })
    await pending
    assert.strictEqual(vm.added.length, 0)
  })
  await test('普通统计图例与中文系列一致，调用后归还全局与原方法', () => {
    for (const [key, method] of [['xzanalyse', 'StartPropertyAnalyse'], ['gjanalyse', 'StartDiameterAnalyse'], ['czanalyse', 'StartMaterialAnalyse']]) {
      const scope = { result: { JS: {}, WS: {} }, gxlist: ['JS', 'WS'] }
      const list = scope.gxlist
      const original = () => { assert.deepStrictEqual(scope.gxlist, ['给水', '污水']); return '图表' }
      const plugin = { GetPipeType: code => ({ JS: '给水', WS: '污水' })[code], [method]: original }
      const restore = statistics.installStatisticsLegend(plugin, key, scope)
      assert.strictEqual(plugin[method](), '图表')
      assert.strictEqual(scope.gxlist, list)
      restore()
      assert.strictEqual(plugin[method], original)
    }
  })
  await test('分段统计保留区间图例，图表异常也归还原列表', () => {
    const scope = { gxlist: ['0-100'], result: { JS: {} } }
    const original = scope.gxlist
    statistics.installStatisticsLegend({}, 'msfdanalyse', scope)()
    assert.strictEqual(scope.gxlist, original)
    const plugin = { GetPipeType: () => '给水', StartMaterialAnalyse: () => { throw new Error('图表失败') } }
    statistics.installStatisticsLegend(plugin, 'czanalyse', scope)
    assert.throws(() => plugin.StartMaterialAnalyse(), /图表失败/)
    assert.strictEqual(scope.gxlist, original)
  })
  await test('街道界旧行政区划代码兼容：国标优先，查不到才用旧代码表', () => {
    // districtCodeName 用到 china-area-data，单独带着真实依赖加载
    const adapter = fs.readFileSync(path.join(root, 'map/queryAdapter.js'), 'utf8')
      .replace(/^import .*$/gm, '').replace(/^export const /gm, 'const ')
      .replace(/export (async )?function /g, '$1function ').replace('export default', 'const queryDirective =')
    const { districtCodeName, groupTownsByDistrict } = new Function('Vue', 'ScreenSelect', 'areaData', adapter + '\nreturn { districtCodeName, groupTownsByDistrict }')({}, {}, require('china-area-data'))
    // 现行代码走国标
    assert.strictEqual(districtCodeName('120111'), '西青区')
    assert.strictEqual(districtCodeName('120116'), '滨海新区')
    // 图层里仍在用的旧代码由兼容表兜底
    for (const code of ['120107', '120108', '120109']) assert.strictEqual(districtCodeName(code), '滨海新区')
    assert.strictEqual(districtCodeName('120221'), '宁河区')
    assert.strictEqual(districtCodeName('120223'), '静海区')
    assert.strictEqual(districtCodeName('120225'), '蓟州区')
    // 数据更新成现行代码后同样能识别，且不依赖兼容表
    assert.strictEqual(districtCodeName('120117'), '宁河区')
    assert.strictEqual(districtCodeName('120118'), '静海区')
    assert.strictEqual(districtCodeName('120119'), '蓟州区')
    assert.strictEqual(districtCodeName('unknown'), '')
    // 街道按行政区分组：旧塘沽的 10 个同名面只列一条，其余街道照常，空名要素不进分组
    const town = (qdm, mc) => ({ properties: { QDM: qdm, MC: mc, OID: 1 } })
    const features = [
      ...['120107007', '120107010', '120107011'].map(dm => ({ properties: { QDM: '120107', DM: dm, MC: '塘沽区' } })),
      town('120107', '城市居住区'), town('120108', '茶淀镇'), town('120111', '杨柳青镇'),
      town('120111', null), town('', '没有区的街道'), town('120221', '丰台镇'), town('999999', '未知区街道')
    ]
    const grouped = groupTownsByDistrict(features, 'MC', 'QDM')
    assert.deepStrictEqual(grouped['滨海新区'], [{ name: '塘沽区' }, { name: '城市居住区' }, { name: '茶淀镇' }])
    assert.deepStrictEqual(grouped['西青区'], [{ name: '杨柳青镇' }])
    assert.deepStrictEqual(grouped['宁河区'], [{ name: '丰台镇' }])
    // 代码翻译不出区名时按原代码分组，不让街道凭空消失
    assert.deepStrictEqual(grouped['999999'], [{ name: '未知区街道' }])
    assert.strictEqual(grouped[''], undefined)
    assert.deepStrictEqual(groupTownsByDistrict([], 'MC', 'QDM'), {})
  })
  console.log('报告3自动回归 ' + passed + ' 项通过')
}
run().catch(error => { console.error(error); process.exitCode = 1 })
