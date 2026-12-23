/** 配套估算回归（旧版 ptgsAnalysis 的道路配套费算法）：直接运行页面方法，用桩替换地图、查询服务与业务接口。 */
/* eslint-disable no-new-func */
const assert = require('assert')
const fs = require('fs')
const path = require('path')
const compiler = require('vue-template-compiler')
const root = path.resolve(__dirname, '../src/views/screen')
function helpers (file, names) {
  const source = fs.readFileSync(path.join(root, file), 'utf8')
    .replace(/^import .*$/gm, '').replace(/^export const /gm, 'const ')
    .replace(/export (async )?function /g, '$1function ').replace(/export default \{[^}]*\}/g, '')
  return new Function(source + '\nreturn {' + names.join(',') + '}')()
}
const estimate = helpers('analysis/estimate.js', [
  'estimateLandCode', 'readEstimateLand', 'estimateRange', 'ptfyFor', 'districtLayerId', 'districtNameField',
  'dominantDistrict', 'roadsFromRing', 'estimateRoadRange', 'ROAD_GRADES'
])
const { parsePolygons } = helpers('geoPolygons.js', ['parsePolygons'])
const component = compiler.parseComponent(fs.readFileSync(path.join(root, 'analysis/index.vue'), 'utf8'))
const source = component.script.content.replace(/^import[\s\S]*?from ['"][^'"]+['"]\r?$/gm, '').replace('export default', 'return')

// ---------------- 边界桩 ----------------
/** 地图上现存的面 / 线实体 */
const entities = []
/** 绘制引擎 startDraw 的调用记录（真实引擎是 drawPolygon.js，这里只记录并返回句柄桩） */
const drawers = []
/** 业务接口调用记录：系数列表的返回 / 保存的入参 */
const api = { list: [], saved: [] }
/** 查询服务（行政区界图层）收到的请求 */
const queries = []
/** 行政区界图层的要素：西青区盖住整个测试范围，北辰区只盖住南侧两条边 */
const features = [
  { properties: { OID: 1, XZQH: '西青区' }, geometry: { type: 'Polygon', coordinates: [[
    [117.19, 39.099], [117.203, 39.099], [117.203, 39.1015], [117.19, 39.1015], [117.19, 39.099]
  ]] } },
  { properties: { OID: 12, XZQH: '北辰区' }, geometry: { type: 'Polygon', coordinates: [[
    [117.19, 39.0999], [117.203, 39.0999], [117.203, 39.1005], [117.19, 39.1005], [117.19, 39.0999]
  ]] } }
]
let fetchFeatures = () => features
/** 地面长度桩：经纬度差 × 1e5 当作米（不看纬度），便于手算预期值 */
const groundDistance = (a, b) => Math.hypot((b[0] - a[0]) * 100000, (b[1] - a[1]) * 100000)
global.window = {
  _CONFIG: { VUE_DATA_SERVER_URL: 'http://query.test' },
  Cesium: {
    Cartesian3: { fromDegrees: (lon, lat, height) => [lon, lat, height] },
    PolygonHierarchy: function (positions) { this.positions = positions },
    Color: { AQUA: { withAlpha: alpha => ({ alpha }) } },
    Cartographic: { fromDegrees: (lon, lat) => [lon, lat] },
    EllipsoidGeodesic: function (a, b) { this.surfaceDistance = groundDistance(a, b) }
  },
  viewer: {
    scene: {},
    entities: {
      add: entity => { entities.push(entity); return entity },
      remove: entity => { const index = entities.indexOf(entity); if (index >= 0) entities.splice(index, 1) }
    }
  }
}
global.fetch = async (url, options) => {
  const body = JSON.parse(options.body)
  queries.push({ url, param: body.param })
  return { json: async () => ({ vrcode: 0, result: { features: fetchFeatures() } }) }
}
const startDraw = (viewer, options) => {
  const drawer = { options, stopped: false, stop () { this.stopped = true } }
  drawers.push(drawer)
  return drawer
}
/** 中台：行政区界图层的库表元数据（与线上 GLQJ 表一致） */
const meta = {
  DBConectionString: { DatasourceType: 1, Database: 'base', Instance: '', Server: '127.0.0.1', Port: '3306', User: 'u', Pwd: 'p' },
  Datasets: [{ DatasetName: '二维基础数据', FeatureClasses: [{ TableName: 'GLQJ', FeatureFields: [{ name: 'OID' }, { name: 'XZQH' }, { name: 'SHAPE' }] }] }]
}
const getAction = async (url, params) => {
  assert.strictEqual(url, '/app/basicinfo/metaJsonByClassId')
  assert.strictEqual(params.id, 'class-1')
  return { result: meta }
}
const deps = {
  AnalysisToolPanel: {}, ScreenResizeBar: {}, ScreenSideRail: {}, ScreenBottomDock: {}, hf: {},
  usePanelLayout: () => ({}),
  startDraw, parsePolygons, getAction,
  ROAD_GRADES: estimate.ROAD_GRADES,
  ptfyFor: estimate.ptfyFor, districtLayerId: estimate.districtLayerId, districtNameField: estimate.districtNameField,
  dominantDistrict: estimate.dominantDistrict, roadsFromRing: estimate.roadsFromRing, estimateRoadRange: estimate.estimateRoadRange,
  loadEstimatePtfyList: async () => ({ success: true, result: api.list }),
  saveEstimatePtfyValue: async params => { api.saved.push(params); return { success: true, result: params } }
}
const options = new Function(...Object.keys(deps), source)(...Object.values(deps))
const messages = []
const makeVm = () => {
  const vm = Object.assign(options.data(), options.methods, {
    $refs: {},
    $set: (object, key, value) => { object[key] = value },
    $screenToast: { info: text => messages.push(text) },
    getDataBaseType: type => ({ 1: 'mysql', 4: 'sqlserver' })[String(type)] || 'mysql',
    pipePopConfig: { QuerySpatial: { componentname: 'QuerySpatial', dataurl: '{"行政区界":{"type":"featureclass","value":"class-1"}}' } }
  })
  Object.keys(options.computed).forEach(key => Object.defineProperty(vm, key, { get: () => options.computed[key].call(vm) }))
  return vm
}
/** 等异步的系数读取 / 行政区识别跑完（桩都是立即返回的 Promise） */
const settle = () => new Promise(resolve => setImmediate(() => setImmediate(resolve)))
/** 长方形范围：东西 0.002°、南北 0.001°，按 groundDistance 桩即四条边 200 / 100 / 200 / 100 米 */
const ring = [[117.2, 39.1], [117.202, 39.1], [117.202, 39.101], [117.2, 39.101]]
const polygon = points => JSON.stringify({ type: 'Polygon', coordinates: [points.concat([points[0]])] })
/** 进入工具并画完 ring */
const drawRange = async () => {
  const vm = makeVm()
  vm.resetEngineStates = () => {}
  vm.toggleEstimate()
  await settle()
  const drawer = drawers[drawers.length - 1]
  drawer.getGeoJSON = () => ({ geojson: polygon(ring), vertexCount: 4 })
  drawer.options.onFinish()
  await settle()
  return vm
}

async function run () {
  let passed = 0
  const test = async (name, action) => { await action(); passed++; console.log('通过：' + name) }

  await test('页面模板可编译', () => {
    const result = compiler.compile(component.template.content)
    assert.deepStrictEqual(result.errors, [])
  })

  await test('编码、中文金额、金额单位及无效金额（readEstimateLand，其它模块仍在用）', () => {
    assert.strictEqual(estimate.estimateLandCode(' 津西(挂)2025—01【城更】 '), '津西（挂）2025-01号')
    assert.strictEqual(estimate.readEstimateLand({ CRJ: '1,200.5' }).crj, 1200.5)
    assert.strictEqual(estimate.readEstimateLand({ '出让金（万元）': '20000' }).crj, 2)
    for (const value of ['', null, '未知', Infinity, -1, 0, true, '2%']) {
      assert.strictEqual(estimate.readEstimateLand({ crj: value }).crj, null)
    }
  })

  await test('行政区界图层取自「空间查询」的功能配置，新旧两种写法都认', () => {
    assert.strictEqual(estimate.districtLayerId('{"行政区界":{"type":"featureclass","value":"a_1"},"街道界":{"value":"b_2"}}'), 'a_1')
    assert.strictEqual(estimate.districtLayerId({ 行政区界: { value: 'a_1' } }), 'a_1')
    assert.strictEqual(estimate.districtLayerId('{"countyData":"old_1"}'), 'old_1')
    assert.strictEqual(estimate.districtLayerId('{}'), '')
    assert.strictEqual(estimate.districtLayerId('不是 JSON'), '')
    assert.strictEqual(estimate.districtLayerId(undefined), '')
    const vm = makeVm()
    assert.strictEqual(vm.estimateDistrictLayerId, 'class-1')
    vm.pipePopConfig = {}
    assert.strictEqual(vm.estimateDistrictLayerId, '')
  })

  await test('行政区名称字段按空间查询同一顺序识别', () => {
    assert.strictEqual(estimate.districtNameField([{ name: 'OID' }, { name: 'xzqh' }]), 'XZQH')
    assert.strictEqual(estimate.districtNameField([{ name: 'QHMC' }, { name: 'XZQH' }]), 'QHMC')
    // 配置指定的字段在图层里不存在时，退回标准字段名识别
    assert.strictEqual(estimate.districtNameField([{ name: 'NAME' }], 'QHMC'), 'NAME')
    assert.strictEqual(estimate.districtNameField([{ name: 'MC' }], 'MC'), 'MC')
  })

  await test('范围压到区界上时，取顶点落点最多的行政区', () => {
    const closed = ring.concat([ring[0]])
    assert.strictEqual(estimate.dominantDistrict(features, closed, 'XZQH'), '西青区')
    assert.strictEqual(estimate.dominantDistrict([features[1]], closed, 'XZQH'), '北辰区')
    assert.strictEqual(estimate.dominantDistrict([], closed, 'XZQH'), '')
  })

  await test('配套费系数取值规则同旧接口 getPtfy', () => {
    const map = { 和平区: '1.8187586', 东丽区: 0, 默认: 0.5002032 }
    assert.strictEqual(estimate.ptfyFor(map, '和平区'), 1.8187586)
    // 该区记为 0 或没有记录 → 「默认」行
    assert.strictEqual(estimate.ptfyFor(map, '东丽区'), 0.5002032)
    assert.strictEqual(estimate.ptfyFor(map, '滨海新区'), 0.5002032)
    assert.strictEqual(estimate.ptfyFor({}, '和平区'), null)
  })

  await test('所画图形的每条边当作一条道路，默认城市支路', () => {
    const closed = estimate.roadsFromRing(ring.concat([ring[0]]), groundDistance)
    assert.deepStrictEqual(closed.map(road => road.name), ['道路 1', '道路 2', '道路 3', '道路 4'])
    assert.deepStrictEqual(closed.map(road => road.lengthM), [200, 100, 200, 100])
    assert(closed.every(road => road.grade === '城市支路'))
    assert.deepStrictEqual(estimate.roadsFromRing([], groundDistance), [])
    assert.deepStrictEqual(estimate.roadsFromRing([[117.2, 'x'], null], groundDistance), [])
  })

  await test('区间公式与旧版 toGetPtfy 一致', () => {
    const roads = [
      { lengthM: 100, grade: '城市支路' },
      { lengthM: 200, grade: '城市次干路' },
      { lengthM: 300, grade: '城市主干路' },
      { lengthM: 50, grade: '配套完善道路' }
    ]
    const ptfy = 1.8187586
    const result = estimate.estimateRoadRange(roads, ptfy)
    const minArea = 100 * 15 + 200 * 30 + 300 * 55
    const maxArea = (100 + 200 + 300 + 50) * 55
    assert.strictEqual(result.totalLength, 650)
    assert.strictEqual(result.low, Math.round(minArea * ptfy + minArea * ptfy * 0.1))
    assert.strictEqual(result.high, Math.round(maxArea * ptfy + maxArea * ptfy * 0.3))
    assert.deepStrictEqual([estimate.estimateRoadRange(roads, 0).low, estimate.estimateRoadRange(roads, '').high], [0, 0])
  })

  await test('进入工具即开始绘制，并读取各区的配套费系数', async () => {
    api.list = [{ xzqh: '和平区', ptfy: 1.8187586 }, { xzqh: '默认', ptfy: 0.5002032 }]
    const vm = makeVm()
    vm.resetEngineStates = () => {}
    vm.toggleEstimate()
    await settle()
    assert.strictEqual(vm.activeTool, 'estimate')
    assert.strictEqual(vm.estimateDrawing, true)
    assert.strictEqual(vm.estimatePtfyMap.和平区, 1.8187586)
  })

  await test('画完后按范围向查询服务识别行政区，并带出该区系数', async () => {
    const vm = await drawRange()
    assert.deepStrictEqual(vm.estimateRoads.map(road => road.lengthM), [200, 100, 200, 100])
    assert.strictEqual(vm.estimateDistrict, '西青区')
    // 西青区在系数表里没有记录 →「默认」行
    assert.strictEqual(vm.estimatePtfy, 0.5002032)
    // 请求与空间查询插件同款：同一查询服务、同一数据源、按范围做空间过滤
    const query = queries[queries.length - 1]
    assert.strictEqual(query.url, 'http://query.test/stargis/rest/tasks/test/query')
    assert.strictEqual(query.param.featureclass, 'GLQJ')
    assert.deepStrictEqual(query.param.datasource, {
      type: 'mysql', database: 'base', instance: '', host: '127.0.0.1', port: 3306, user: 'u', pwd: 'p'
    })
    assert.deepStrictEqual(query.param.geometry.rings, [ring.concat([ring[0]])])
    // 下限 = 600 × 15 × 0.5002032 × 1.1，上限 = 600 × 55 × 0.5002032 × 1.3
    assert.strictEqual(vm.estimateRange.low, 4952)
    assert.strictEqual(vm.estimateRange.high, 21459)
  })

  await test('「保存」把当前行政区划的系数存进业务库并立即生效', async () => {
    const vm = await drawRange()
    vm.estimatePtfy = 0.8
    await vm.saveEstimatePtfy()
    assert.deepStrictEqual(api.saved[api.saved.length - 1], { xzqh: '西青区', ptfy: 0.8 })
    assert.strictEqual(vm.estimatePtfyMap.西青区, 0.8)
    assert.strictEqual(vm.estimateSaving, false)
    // 没识别出行政区划、或系数为空 / 负数时不发请求
    const before = api.saved.length
    vm.estimatePtfy = -1
    await vm.saveEstimatePtfy()
    vm.estimatePtfy = ''
    await vm.saveEstimatePtfy()
    vm.estimateDistrict = ''
    await vm.saveEstimatePtfy()
    assert.strictEqual(api.saved.length, before)
  })

  await test('未配置行政区界时给出配置指引，不发查询', async () => {
    const before = queries.length
    const vm = makeVm()
    vm.resetEngineStates = () => {}
    vm.pipePopConfig = {}
    vm.toggleEstimate()
    await settle()
    assert(messages.some(text => text.includes('未配置行政区界')))
    const drawer = drawers[drawers.length - 1]
    drawer.getGeoJSON = () => ({ geojson: polygon(ring), vertexCount: 4 })
    drawer.options.onFinish()
    await settle()
    assert.strictEqual(vm.estimateRoads.length, 4)
    assert(vm.estimateMessage.includes('未配置行政区界'))
    assert.strictEqual(queries.length, before)
  })

  await test('查询服务出错时提示原因，道路列表照常保留', async () => {
    fetchFeatures = () => { throw new Error('打开数据源异常') }
    try {
      const vm = await drawRange()
      assert.strictEqual(vm.estimateRoads.length, 4)
      assert(vm.estimateMessage.includes('打开数据源异常'))
      assert.strictEqual(vm.estimateDistrict, '')
    } finally {
      fetchFeatures = () => features
    }
  })

  await test('改道路等级即时重算下限，上限不受等级影响', async () => {
    const vm = await drawRange()
    vm.estimateRoads[1].grade = '城市主干路'
    // 下限 = ((200 + 200 + 100) × 15 + 100 × 55) × 0.5002032 × 1.1
    assert.strictEqual(vm.estimateRange.low, 7153)
    assert.strictEqual(vm.estimateRange.high, 21459)
  })

  await test('清除与退出工具都清掉图形、结果和行政区', async () => {
    entities.splice(0) // 前几项用例留下的图形属于别的页面实例，不计入本项
    const vm = await drawRange()
    assert.strictEqual(entities.length, 2)
    vm.cancelEstimateDraw()
    assert.strictEqual(vm.estimateRoads.length, 0)
    assert.strictEqual(vm.estimateDistrict, '')
    assert.strictEqual(entities.length, 0)
    vm.startEstimateDraw()
    assert.strictEqual(vm.estimateDrawing, true)
    vm.toggleEstimate()
    assert.strictEqual(vm.activeTool, '')
    assert.strictEqual(vm.estimateDrawing, false)
    assert.strictEqual(vm._estimateDrawer, null)
  })

  await test('地图未就绪时进入工具只提示，不报错', () => {
    const vm = makeVm()
    vm.resetEngineStates = () => {}
    const viewer = window.viewer
    window.viewer = null
    try {
      vm.toggleEstimate()
    } finally {
      window.viewer = viewer
    }
    assert.strictEqual(vm.estimateDrawing, false)
    assert(messages.includes('地图未就绪，暂不可用'))
  })

  console.log(`配套估算回归：${passed} 项全部通过`)
}
run().catch(error => { console.error(error); process.exitCode = 1 })
