/** 空间查询元数据两阶段读取、图层切换与错误响应回归。 */
/* eslint-disable no-new-func */
const assert = require('assert')
const fs = require('fs')
const path = require('path')
const source = fs.readFileSync(path.resolve(__dirname, '../src/views/screen/map/spatialQuery.js'), 'utf8')
const install = new Function(source.replace('export function ', 'function ') + '\nreturn installSpatialQueryGuards')()
const gas = { oldid: 'gas', name: '燃气管线' }
const county = { oldid: 'county', name: '行政区' }
const deferred = () => {
  let complete, fail
  const promise = new Promise((resolve, reject) => { complete = resolve; fail = reject })
  return { promise, resolve: complete, reject: fail }
}
const metadata = id => ({ result: { table: id, DBConectionString: {}, Datasets: [{ FeatureClasses: [{ FeatureFields: [{ name: id + '_OID' }] }] }] } })

function setup (getAction, name = 'QuerySpatialPop', methods = {}) {
  global.window = { getAction }
  const searches = []
  const handled = []
  const messages = []
  const vm = {
    $options: { name, methods },
    currentType: 'Datasource',
    selectedLayerItems: null,
    allParams: { featureclass: '旧表' },
    currentShape: {},
    drawtype: '1',
    searchListData: [{ OID: 1 }],
    tableCurrRow: { OID: 1 },
    ipagination: { current: 4, total: 100 },
    getLayerAttributes () {},
    getDataSource (meta) { this.allParams = { featureclass: meta.table, fields: meta.fields } },
    searchData () { searches.push(this.allParams && this.allParams.featureclass) },
    handleSearchData (response) { handled.push(response) }
  }
  Object.keys(methods).forEach(key => { vm[key] = methods[key].bind(vm) })
  const state = { vm, owner: { $screenToast: { info: message => messages.push(message) } }, disposed: false }
  install(state, (key, make) => { if (typeof vm[key] === 'function') vm[key] = make(vm[key].bind(vm)) })
  const select = layer => { vm.selectedLayerItems = layer; return vm.getLayerAttributes(layer) }
  return { vm, state, searches, handled, messages, select }
}

let count = 0
async function test (name, run) { await run(); count++; console.log('通过 ' + name) }

async function main () {
  await test('前一个图层的连接元数据慢返回，不覆盖当前燃气表', async () => {
    const slow = deferred()
    const f = setup(async (url, params) => params.id === 'county' && !params.flag ? slow.promise : metadata(params.id))
    const old = f.select(county)
    await f.select(gas)
    slow.resolve(metadata('county'))
    await old
    assert.strictEqual(f.vm.allParams.featureclass, 'gas')
    assert.strictEqual(f.vm.selectedLayerItems.name, '燃气管线')
  })
  await test('前一个图层的字段元数据慢返回，不覆盖当前字段', async () => {
    const slow = deferred()
    const f = setup(async (url, params) => params.id === 'county' && params.flag ? slow.promise : metadata(params.id))
    const old = f.select(county)
    await Promise.resolve()
    await Promise.resolve()
    await f.select(gas)
    slow.resolve(metadata('county'))
    await old
    assert.strictEqual(f.vm.allParams.featureclass, 'gas')
    assert.strictEqual(f.vm.allParams.fields[0].name, 'gas_OID')
  })
  await test('选完图层立即查询，等待字段读取完成再提交', async () => {
    const slow = deferred()
    const f = setup(async (url, params) => params.flag ? slow.promise : metadata(params.id))
    const load = f.select(gas)
    const query = f.vm.searchData()
    assert.deepStrictEqual(f.searches, [])
    slow.resolve(metadata('gas'))
    await Promise.all([load, query])
    assert.deepStrictEqual(f.searches, ['gas'])
  })
  await test('加载期间连续点击查询，只提交最后一次', async () => {
    const slow = deferred()
    const f = setup(async () => slow.promise)
    const load = f.select(gas)
    const first = f.vm.searchData()
    const second = f.vm.searchData()
    slow.resolve(metadata('gas'))
    await Promise.all([load, first, second])
    assert.deepStrictEqual(f.searches, ['gas'])
  })
  await test('等待查询期间切换图层，取消旧图层的待提交查询', async () => {
    const slow = deferred()
    const f = setup(async (url, params) => params.id === 'county' ? slow.promise : metadata(params.id))
    const old = f.select(county)
    const query = f.vm.searchData()
    await f.select(gas)
    slow.resolve(metadata('county'))
    await Promise.all([old, query])
    assert.deepStrictEqual(f.searches, [])
    assert.strictEqual(f.vm.allParams.featureclass, 'gas')
  })
  await test('清除所选图层后，迟到的元数据不恢复旧条件', async () => {
    const slow = deferred()
    const f = setup(async () => slow.promise)
    const load = f.select(gas)
    f.vm.selectedLayerItems = null
    slow.resolve(metadata('gas'))
    await load
    assert.strictEqual(f.vm.allParams, null)
  })
  await test('退出空间查询后，迟到的读取失败不弹提示', async () => {
    const slow = deferred()
    const f = setup(async () => slow.promise)
    const load = f.select(gas)
    f.state.disposed = true
    slow.reject(new Error('模拟连接失败'))
    await load
    assert.deepStrictEqual(f.messages, [])
  })
  await test('字段读取失败不复用旧表，重新选择后可恢复', async () => {
    let fail = true
    const f = setup(async (url, params) => {
      if (params.flag && fail) throw new Error('模拟字段读取失败')
      return metadata(params.id)
    })
    await f.select(gas)
    await f.vm.searchData()
    assert.strictEqual(f.vm.allParams, null)
    assert.deepStrictEqual(f.searches, [])
    assert.strictEqual(f.messages.length, 1)
    fail = false
    await f.select(gas)
    await f.vm.searchData()
    assert.deepStrictEqual(f.searches, ['gas'])
  })
  await test('无字段元数据时拒绝查询，保留所选图层', async () => {
    const f = setup(async (url, params) => params.flag ? { result: {} } : metadata(params.id))
    await f.select(gas)
    await f.vm.searchData()
    assert.deepStrictEqual(f.searches, [])
    assert.strictEqual(f.vm.selectedLayerItems, gas)
  })
  await test('服务错误清空旧结果和计数，不交给插件显示成功空结果', () => {
    const f = setup(async () => metadata('gas'))
    f.vm.handleSearchData({ vrcode: -1, vrmsg: 'null' }, true)
    assert.deepStrictEqual(f.vm.searchListData, [])
    assert.strictEqual(f.vm.ipagination.total, 0)
    assert.strictEqual(f.handled.length, 0)
    assert.strictEqual(f.messages.length, 1)
    assert(f.messages[0].includes('查询服务返回异常'))
  })
  await test('真正的成功空结果仍由插件处理，兼容缺省字段数组', () => {
    const f = setup(async () => metadata('gas'))
    f.vm.handleSearchData({ vrcode: 0, result: { features: [], totalCount: 0 } }, true)
    assert.strictEqual(f.handled.length, 1)
    assert.deepStrictEqual(f.handled[0].result.fields, [])
    assert.deepStrictEqual(f.messages, [])
  })
  await test('有效要素及字段原样保留', () => {
    const f = setup(async () => metadata('gas'))
    const features = [{ properties: { OID: 0 }, geometry: {} }]
    const fields = [{ name: 'OID' }]
    f.vm.handleSearchData({ vrcode: '0', result: { features, fields } })
    assert.strictEqual(f.handled[0].result.features, features)
    assert.strictEqual(f.handled[0].result.fields, fields)
  })
  await test('未绘制范围时给出提示，不调用插件空对象分支', async () => {
    const f = setup(async (url, params) => metadata(params.id))
    await f.select(gas)
    f.vm.currentShape = null
    await f.vm.searchData()
    assert.deepStrictEqual(f.searches, [])
    assert(f.messages[0].includes('绘制查询范围'))
  })
  await test('保留Stargis与ArcGIS服务类型识别', async () => {
    const f = setup(async () => ({ result: {} }))
    await f.select({ oldid: 'star', featurcclassid: '/stargis/rest/Query' })
    assert.strictEqual(f.vm.currentType, 'Stargis')
    await f.select({ oldid: 'arc', featurcclassid: '/arcgis/rest/services/a/FeatureServer' })
    assert.strictEqual(f.vm.currentType, 'Arcgis')
  })
  await test('适配范围仅为空间查询，不改变其它查询插件', async () => {
    const f = setup(async () => metadata('gas'), 'QueryAttributePop')
    await f.select(gas)
    assert.strictEqual(f.vm.allParams.featureclass, '旧表')
  })
  const response = id => ({ vrcode: 0, result: { features: [{ properties: { OID: id } }], fields: [], totalCount: 1 } })
  const submit = async function (pending) {
    this.tableCurrRow = null
    this.ipagination.current = 1
    this.handleSearchData(await pending, true)
  }
  const requests = { handleDatasourceShapePosition: submit, handleDatasourceShapePosition_2d: submit, queryTableInfo: submit }
  const fixture = () => setup(async (url, params) => metadata(params.id), 'QuerySpatialPop', requests)
  await test('燃气查询迟到时已经切行政区，不恢复燃气结果', async () => {
    const f = fixture()
    const slow = deferred()
    await f.select(gas)
    const query = f.vm.handleDatasourceShapePosition(slow.promise)
    await f.select(county)
    slow.resolve(response(1))
    await query
    assert.deepStrictEqual(f.handled, [])
    assert.strictEqual(f.vm.ipagination.total, 0)
  })
  await test('同图层两次查询乱序，只接收最后提交的结果', async () => {
    const f = fixture()
    const slow = deferred()
    await f.select(gas)
    const old = f.vm.handleDatasourceShapePosition(slow.promise)
    await f.vm.handleDatasourceShapePosition(Promise.resolve(response(2)))
    slow.resolve(response(1))
    await old
    assert.deepStrictEqual(f.handled.map(item => item.result.features[0].properties.OID), [2])
  })
  await test('旧分页结果迟到，不覆盖新绘制查询', async () => {
    const f = fixture()
    const slow = deferred()
    await f.select(gas)
    const old = f.vm.queryTableInfo(slow.promise)
    await f.vm.handleDatasourceShapePosition(Promise.resolve(response(3)))
    slow.resolve(response(1))
    await old
    assert.deepStrictEqual(f.handled.map(item => item.result.features[0].properties.OID), [3])
  })
  await test('清除后旧查询返回，不重开结果表', async () => {
    const f = fixture()
    const slow = deferred()
    await f.select(gas)
    const query = f.vm.handleDatasourceShapePosition(slow.promise)
    f.vm._queryFieldVersion = 1
    f.vm.selectedLayerItems = null
    slow.resolve(response(1))
    await query
    assert.deepStrictEqual(f.handled, [])
  })
  await test('切换查询范围后，旧范围结果失效', async () => {
    const f = fixture()
    const slow = deferred()
    await f.select(gas)
    const query = f.vm.handleDatasourceShapePosition(slow.promise)
    f.vm.drawtype = '3'
    slow.resolve(response(1))
    await query
    assert.deepStrictEqual(f.handled, [])
  })
  await test('关闭插件后旧查询失败不弹提示，当前网络失败有提示', async () => {
    const f = fixture()
    const slow = deferred()
    await f.select(gas)
    const query = f.vm.handleDatasourceShapePosition(slow.promise)
    f.state.disposed = true
    slow.reject(new Error('模拟网络中断'))
    await query
    assert.deepStrictEqual(f.messages, [])
    f.state.disposed = false
    await f.vm.handleDatasourceShapePosition(Promise.reject(new Error('模拟网络中断')))
    assert.strictEqual(f.messages.length, 1)
    assert.strictEqual(f.vm.ipagination.total, 0)
  })
  await test('二维数据源查询正常回调，状态写回原实例', async () => {
    const f = fixture()
    await f.select(gas)
    f.vm.ipagination.current = 4
    f.vm.tableCurrRow = { OID: 7 }
    await f.vm.handleDatasourceShapePosition_2d(Promise.resolve(response(4)))
    assert.strictEqual(f.handled.length, 1)
    assert.strictEqual(f.vm.ipagination.current, 1)
    assert.strictEqual(f.vm.tableCurrRow, null)
  })
  const failed = { vrcode: -1, vrmsg: 'null' }
  const empty = { vrcode: 0, result: { features: [], count: 0 } }
  const regionSubmit = async function (params, result = failed) {
    this.getSubmitParams(params)
    this.handleSearchData(result, true)
  }
  const regionFixture = async postJson => {
    const methods = Object.fromEntries(Object.keys(requests).map(key => [key, regionSubmit]))
    const f = setup(async (url, params) => metadata(params.id), 'QuerySpatialPop', methods)
    await f.select(gas)
    Object.assign(f.vm, {
      serverIp: 'http://query.example',
      serverUrl: '/stargis/rest/tasks/test/queryPaged',
      getSubmitParams: param => JSON.stringify({ task: 'test', param }),
      drawtype: '2',
      countryOrTown: 'county',
      selectedXZQHData: '西青区',
      townSelected: ''
    })
    f.calls = []
    window.postJson = async (url, body) => {
      const param = JSON.parse(body).param
      f.calls.push({ url, param })
      return postJson ? postJson(url, param) : empty
    }
    return f
  }
  const regionParams = () => ({
    featureclass: 'gas',
where: 'status=1',
fields: ['OID'],
    resultOffset: 18,
resultRecordCount: 6,
maxReturnCount: 6,
returnGeometry: true,
    geometry: { service: { dataset: '边界', featureclass: '行政区', parameterValues: [{ field: '名称', value: '西青区' }] } }
  })
  for (const method of Object.keys(requests)) {
    for (const region of ['county', 'town']) {
      await test(method + ' 的' + region + '空结果须普通查询复核成功', async () => {
        const f = await regionFixture()
        f.vm.countryOrTown = region
        f.vm.townSelected = region === 'town' ? '中北镇' : ''
        const params = regionParams()
        const before = JSON.stringify(params)
        await f.vm[method](params)
        assert.strictEqual(f.calls.length, 1)
        assert.strictEqual(f.calls[0].url, 'http://query.example/stargis/rest/tasks/test/query')
        assert.deepStrictEqual(f.calls[0].param, { ...params, resultOffset: 0, resultRecordCount: 1, maxReturnCount: 1, returnGeometry: false })
        assert.strictEqual(JSON.stringify(params), before)
        assert.strictEqual(f.handled[0].result.totalCount, 0)
        assert.deepStrictEqual(f.messages, [])
      })
    }
  }
  const invalidConfirmations = [
    ['服务错误', { vrcode: -1, vrmsg: 'null' }],
    ['缺少成功码', { result: { features: [], count: 0 } }],
    ['缺少要素数组', { vrcode: 0, result: { count: 0 } }],
    ['缺少数量', { vrcode: 0, result: { features: [] } }],
    ['存在要素', { vrcode: 0, result: { features: [{}], count: 1 } }],
    ['总数大于零', { vrcode: 0, result: { features: [], count: 1 } }],
    ['数量字段矛盾', { vrcode: 0, result: { features: [], count: 0, totalCount: 1 } }],
    ['数量无效', { vrcode: 0, result: { features: [], count: 'invalid' } }],
    ['网络失败', new Error('模拟网络中断')]
  ]
  for (const [name, result] of invalidConfirmations) {
    await test('空结果复核' + name + '时保留原错误', async () => {
      const f = await regionFixture(async () => { if (result instanceof Error) throw result; return result })
      await f.vm.handleDatasourceShapePosition(regionParams())
      assert.strictEqual(f.calls.length, 1)
      assert.strictEqual(f.handled.length, 0)
      assert.strictEqual(f.messages.length, 1)
      assert(f.messages[0].includes('查询服务返回异常'))
    })
  }
  await test('普通成功、非区域条件与明确错误均不额外复核', async () => {
    const f = await regionFixture()
    await f.vm.handleDatasourceShapePosition(regionParams(), response(9))
    await f.vm.handleDatasourceShapePosition({ ...regionParams(), geometry: { rings: [] } })
    await f.vm.handleDatasourceShapePosition(regionParams(), { vrcode: -1, vrmsg: '连接错误' })
    f.vm.serverUrl = '/stargis/rest/tasks/test/query'
    await f.vm.handleDatasourceShapePosition(regionParams())
    assert.strictEqual(f.calls.length, 0)
    assert.strictEqual(f.handled.length, 1)
    assert.strictEqual(f.messages.length, 3)
  })
  const changes = [
    ['切换行政区', f => { f.vm.selectedXZQHData = '南开区' }],
    ['切换街道', f => { f.vm.townSelected = '西营门街' }],
    ['切换区域类型', f => { f.vm.countryOrTown = 'town' }],
    ['切换范围类型', f => { f.vm.drawtype = '3' }],
    ['切换图层', f => f.select(county)],
    ['清除', f => { f.vm._queryFieldVersion = 1 }],
    ['关闭', f => { f.state.disposed = true }],
    ['提交新查询', f => f.vm.queryTableInfo(regionParams(), response(10))]
  ]
  for (const [name, change] of changes) {
    await test('普通查询复核等待时' + name + '，丢弃旧结果', async () => {
      const slow = deferred()
      const started = deferred()
      const f = await regionFixture(() => { started.resolve(); return slow.promise })
      const params = regionParams()
      const query = f.vm.handleDatasourceShapePosition(params)
      await started.promise
      // 原始条件后续被插件复用时，复核仍使用本次提交的独立快照。
      params.geometry.service.featureclass = '已改变'
      await change(f)
      slow.resolve(empty)
      await query
      assert.strictEqual(f.calls[0].param.geometry.service.featureclass, '行政区')
      assert.strictEqual(f.handled.length, name === '提交新查询' ? 1 : 0)
      assert.deepStrictEqual(f.messages, [])
    })
  }
  console.log('空间查询回归 ' + count + ' 项通过')
}
main().catch(error => { console.error(error); process.exitCode = 1 })
