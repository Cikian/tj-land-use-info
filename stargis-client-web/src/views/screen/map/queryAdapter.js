import Vue from 'vue'
import ScreenSelect from '@/components/screen/ScreenSelect.vue'
import areaData from 'china-area-data'
import { installSpatialQueryGuards } from './spatialQuery'

const bindings = new WeakMap()

/**
 * 街道界图层所属行政区代码（QDM）的兼容表 —— 只兜底，不覆盖国标。
 *
 * 图层里有 6 个天津旧行政区划代码（滨海新区合并前的塘沽 / 汉沽 / 大港，以及宁河 /
 * 静海 / 蓟州撤县设区前的代码），现行国标 china-area-data 里已经没有，不兼容就会在
 * 空间查询「所属行政区」里直接显示成数字。
 *
 * ★ 取名顺序永远是「国标优先」：数据以后更新成现行代码（滨海新区 120116、
 *   宁河 120117、静海 120118、蓟州 120119）后自动走国标，这张表不再参与，
 *   不需要改代码。
 */
const TIANJIN_LEGACY_DISTRICT_CODES = {
  '120107': '滨海新区', // 塘沽
  '120108': '滨海新区', // 汉沽
  '120109': '滨海新区', // 大港
  '120221': '宁河区',
  '120223': '静海区',
  '120225': '蓟州区'
}

/** 行政区划代码 → 区名：国标优先，查不到再用天津旧代码兼容表，都没有返回 ''。 */
export function districtCodeName (code) {
  const key = String(code || '')
  return (areaData['120100'] || {})[key] || TIANJIN_LEGACY_DISTRICT_CODES[key] || ''
}

/**
 * 街道界要素按所属行政区分组：{ 区名: [{ name: 街道名 }, ...] }。
 * 街道是按名称参与查询的，同名选项是同一回事，所以同一区内按名称去重
 * （图层里旧塘沽的 10 个面名称都只填了「塘沽区」，不去重会列出 10 条重名项）。
 * 行政区代码翻译不出区名的要素（名称字段或代码为空）不进分组。
 */
export function groupTownsByDistrict (features, nameField, countyField) {
  const grouped = {}
  ;(Array.isArray(features) ? features : []).forEach(feature => {
    const props = (feature && feature.properties) || {}
    const group = districtCodeName(props[countyField]) || String(props[countyField] || '')
    const town = props[nameField] === undefined || props[nameField] === null ? '' : String(props[nameField])
    if (!group || !town) return
    if (!grouped[group]) grouped[group] = []
    if (!grouped[group].some(item => item.name === town)) grouped[group].push({ name: town })
  })
  return grouped
}

/** 只重置查询状态，保留数据源配置、图层树和行政区基础数据。 */
export function resetQueryState (vm) {
  const defaults = {
    searchSingle: undefined,
    layerName: '',
    selectedLayerItems: null,
    selectedKeys: [],
    checkedKeys: [],
    treeData: [],
    selectOptions: [],
    attributesOptions: [],
    attributeNameV: undefined,
    attributeName: undefined,
    operatorName: undefined,
    attriValue: undefined,
    attrValue: '',
    attrValueOptions: [],
    allCondition: '',
    allConditionPanel: '',
    currentCondition: '',
    searchListData: [],
    tableCurrRow: null,
    currentType: '',
    currentLayerName: '',
    dataType: undefined,
    statisticFieldType: undefined,
    bufferValue: 0,
    drawtype: '1',
    selectedXZQHData: [],
    selectedItems: [],
    townSelected: [],
    currentShape: null,
    allParams: null,
    isDataShow: false,
    showSearchListData: false,
    showChart: false,
    isPick: false
  }
  Object.keys(defaults).forEach(key => {
    if (key in vm) vm[key] = defaults[key]
  })
  vm._queryFieldVersion = (vm._queryFieldVersion || 0) + 1
  if (vm.ipagination) vm.ipagination = { ...vm.ipagination, current: 1, total: 0 }
  if (vm.jiezhenSelect) vm.jiezhenSelect = Object.fromEntries(Object.keys(vm.jiezhenSelect).map(key => [key, []]))
}

/** 保留数据库原始值，数值 0 和编号中的前导零都必须能够参与精确查询。 */
export function distinctOptions (values) {
  const seen = new Set()
  return (values || []).filter(value => {
    if (value === null || value === undefined || value === '') return false
    const key = typeof value + ':' + String(value)
    if (seen.has(key)) return false
    seen.add(key)
    return true
  }).map(value => ({ value, label: String(value) }))
}

/** 定位沿用二维拾取的青色，地下折线被地形遮挡时也保持相同颜色。 */
export async function drawQueryHighlight (state, geojson) {
  const sequence = ++state.sequence
  const Cesium = window.Cesium
  const viewer = window.viewer
  if (!Cesium || !viewer || !geojson) return
  let source
  try {
    const data = typeof geojson === 'string' ? JSON.parse(geojson) : geojson
    const geometryTypes = ['Point', 'MultiPoint', 'LineString', 'MultiLineString', 'Polygon', 'MultiPolygon', 'GeometryCollection']
    const input = data && geometryTypes.includes(data.type)
      ? { type: 'Feature', properties: {}, geometry: data }
      : data
    source = await Cesium.GeoJsonDataSource.load(input, {
      stroke: Cesium.Color.AQUA, strokeWidth: 6, fill: Cesium.Color.AQUA.withAlpha(0.2), clampToGround: false
    })
    if (state.disposed || sequence !== state.sequence) return
    if (state.source) viewer.dataSources.remove(state.source, true)
    state.source = source
    source.entities.values.forEach(entity => {
      if (entity.polyline) {
        entity.polyline.width = 6
        entity.polyline.material = Cesium.Color.AQUA
        entity.polyline.depthFailMaterial = Cesium.Color.AQUA
        entity.polyline.clampToGround = false
      }
      if (entity.billboard) entity.billboard.disableDepthTestDistance = Number.POSITIVE_INFINITY
    })
    await viewer.dataSources.add(source)
    if (state.disposed || sequence !== state.sequence) viewer.dataSources.remove(source, true)
    else Promise.resolve(viewer.flyTo(source)).catch(() => {})
  } catch (error) {
    if (!state.disposed) state.owner.$screenToast.info('定位高亮失败，请检查要素几何数据')
  }
}

/** 插件的模型定位分支直接把对象染红，不经过 drawSelected，需单独统一配色。 */
export function installQueryModelHighlight (state, wrap) {
  ;['RsterStarisGeometry', 'RsterDataSourceGeometry'].forEach(key => wrap(key, original => function (...args) {
    clearModelHighlight(state)
    const result = original(...args)
    const viewer = window.viewer
    const Cesium = window.Cesium
    const layer = viewer && viewer.scene && viewer.scene.layers && viewer.scene.layers.find(state.vm.currentLayerName)
    const oid = state.vm.tableCurrRow && state.vm.tableCurrRow.OID
    if (!state.disposed && Cesium && layer && oid && ['0', '1', '3'].includes(layer.tiletype) && typeof layer.setObjsColor === 'function') {
      const previousSelect = layer.selectColorType
      const replace = Cesium.SelectColorType && Cesium.SelectColorType.REPLACE
      const changedSelect = previousSelect !== undefined && replace !== undefined
      if (changedSelect) layer.selectColorType = replace
      layer.setObjsColor(oid, Cesium.Color.AQUA)
      const restoreMaterial = preserveModelHighlightColor(viewer.scene, layer, Cesium)
      state.modelHighlight = { layer, oid, previousSelect, replace, changedSelect, restoreMaterial }
    }
    return result
  }))
}

/** 当前引擎的普通 S3M 光照着色仍乘材质色，紫色材质会吞掉青色中的绿色。
 * 仅在查询定位期间补齐 REPLACE 的输出，未选中片元继续执行原着色器。
 * 不修改厂商文件，退出时归还程序与监听，新加载瓦片也沿用同一处理。
 */
export function preserveModelHighlightColor (scene, layer, Cesium) {
  const programs = new Map()
  const apply = () => {
    if (typeof layer.isDestroyed === 'function' && layer.isDestroyed()) return
    layer.traverseRenderEntity({}, entity => {
      const command = entity._colorCommand
      const original = command && command.shaderProgram
      if (!original || (programs.has(command) && programs.get(command).replacement === original)) return
      const fragment = original.fragmentShaderSource
      const vertex = original.vertexShaderSource
      // 只兼容这个缺少选中输出的旧版普通光照程序，其它材质沿用引擎实现。
      if (!fragment || !/^S3MTilesNormalFP/.test(fragment.name || '') || !vertex.defines.includes('REPLACE_SELECT_TYPE')) return
      if (fragment.sources.some(source => /varying\s+float\s+fSelected\b/.test(source))) return
      const patched = fragment.clone()
      patched.sources = patched.sources.map(source => Cesium.ShaderSource.replaceMain(source, 'queryHighlightOriginalMain'))
      patched.sources.push('varying float fSelected;\nvoid main(){queryHighlightOriginalMain();if(fSelected > 0.9){gl_FragColor=vec4(0.0,1.0,1.0,1.0);}}')
      const replacement = Cesium.ShaderProgram.fromCache({
        context: scene.context,
        vertexShaderSource: vertex,
        fragmentShaderSource: patched,
        attributeLocations: original._attributeLocations
      })
      const previous = programs.get(command)
      if (previous && !previous.replacement.isDestroyed()) previous.replacement.destroy()
      programs.set(command, { original, replacement })
      command.shaderProgram = replacement
    })
  }
  if (typeof layer.traverseRenderEntity !== 'function' || !Cesium.ShaderProgram || !Cesium.ShaderSource) return () => {}
  apply()
  const remove = scene.preRender && scene.preRender.addEventListener(apply)
  return () => {
    if (remove) remove()
    programs.forEach(({ original, replacement }, command) => {
      if (command.shaderProgram === replacement && !original.isDestroyed()) command.shaderProgram = original
      if (!replacement.isDestroyed()) replacement.destroy()
    })
    programs.clear()
  }
}

function clearModelHighlight (state) {
  const highlight = state.modelHighlight
  if (highlight && typeof highlight.layer.removeObjsColor === 'function') highlight.layer.removeObjsColor(highlight.oid)
  if (highlight && highlight.restoreMaterial) highlight.restoreMaterial()
  if (highlight && highlight.changedSelect && highlight.layer.selectColorType === highlight.replace) highlight.layer.selectColorType = highlight.previousSelect
  state.modelHighlight = null
}

function clearHighlight (state) {
  state.sequence++
  clearModelHighlight(state)
  if (state.source && window.viewer) window.viewer.dataSources.remove(state.source, true)
  state.source = null
}

function connect (el, binding, vnode) {
  const vm = vnode.componentInstance
  const owner = vnode.context
  if (!vm || bindings.has(el)) return
  const state = { vm, owner, sequence: 0, disposed: false, restores: [], stops: [], pagers: [], grids: new Map() }
  bindings.set(el, state)
  const wrap = (key, make) => {
    if (typeof vm[key] !== 'function') return
    const previous = vm[key]
    vm[key] = make(previous)
    state.restores.push(() => { vm[key] = previous })
  }
  installSpatialQueryGuards(state, wrap)
  installQueryModelHighlight(state, wrap)
  // 多次查询使用同一结果表节点，数据变化也要重新展开，不能只监听 display。
  const open = () => {
    if (!state.disposed && vm.searchListData && vm.searchListData.length) owner.layout.setCollapsed('bottom', false)
  }
  state.stops.push(vm.$watch('searchListData', open, { deep: true }))
  if ('isDataShow' in vm) state.stops.push(vm.$watch('isDataShow', shown => { if (shown) open() }))
  if ('showSearchListData' in vm) state.stops.push(vm.$watch('showSearchListData', shown => { if (shown) open() }))
  ;['currentType', 'currentLayerName', 'selectedLayerItems', 'searchSingle'].forEach(key => {
    if (key in vm) state.stops.push(vm.$watch(key, () => { state.fieldSequence = (state.fieldSequence || 0) + 1 }))
  })
  // 空间查询插件把所有数据库源固定写成 kingbasees，但默认场景的元数据
  // 标记为 MySQL。沿用平台已有的类型映射，否则元数据读取成功、区域列表
  // 查询却会在查询服务打开数据源时失败。
  wrap('getDataSourceParams', original => function (meta, ...args) {
    const params = original(meta, ...args)
    const connection = meta && meta.DBConectionString
    if (!params || !params.datasource || !connection || connection.DatasourceType == null || typeof vm.getDataBaseType !== 'function') return params
    return {
      ...params,
      datasource: {
        ...params.datasource,
        type: vm.getDataBaseType(String(connection.DatasourceType))
      }
    }
  })
  wrap('drawSelected', () => geometry => drawQueryHighlight(state, geometry))
  ;['clearAll', 'resetAll', 'clearAllAll'].forEach(key => wrap(key, original => function (...args) {
    clearHighlight(state)
    return original(...args)
  }))
  // 原清图形方法还被绘制和切换范围复用，完整复位只由用户点击清除触发。
  state.click = event => {
    let button = event.target
    while (button && button !== el && !/^(清除|清空|全部清除|清除全部)$/.test(button.textContent.trim())) button = button.parentElement
    if (!button || button === el) return
    vm.$nextTick(() => {
      clearHighlight(state)
      resetQueryState(vm)
      owner.layout.setCollapsed('bottom', true)
    })
  }
  el.addEventListener('click', state.click, true)
  ;['county', 'town'].forEach(kind => wrap(kind === 'county' ? 'loadCountyData' : 'loadTownData', original => async function (...args) {
    if (vm.layerParams && vm.layerParams[kind + 'Data']) {
      try { return await original(...args) } finally { vm.allSpin[kind + 'Spin'] = false }
    }
    vm.allSpin[kind + 'Spin'] = true
    try {
      const nodes = []
      const walk = rows => (rows || []).forEach(row => { nodes.push(row); walk(row.children) })
      walk(vm.layerDataOrigin)
      const candidate = kind === 'county'
        ? nodes.find(node => /^(管理区界|行政区界|行政区)$/.test(node.name) && node.feaclass) || nodes.find(node => /行政区/.test(node.name) && node.feaclass)
        : nodes.find(node => /乡镇街界|街道界|乡镇界/.test(node.name) && node.feaclass)
      if (!candidate) throw new Error('场景图层树中没有可用的' + (kind === 'county' ? '行政区界' : '街道界') + '数据源')
      const response = await window.getAction('/app/basicinfo/metaJsonByClassId', { id: candidate.feaclass, flag: true })
      const meta = response && response.result
      const fields = meta && meta.Datasets && meta.Datasets[0] && meta.Datasets[0].FeatureClasses[0].FeatureFields
      if (!fields) throw new Error('区域图层元数据读取失败')
      const find = names => fields.find(field => names.includes(String(field.name).toUpperCase()))
      const name = find(kind === 'county' ? ['QHMC', 'XZQH', 'NAME', 'MC'] : ['NAME', 'MC', 'JDMC', 'XZJMC'])
      const county = kind === 'town' && find(['QHMC', 'QDM', 'XZQH', 'COUNTY'])
      if (!name || (kind === 'town' && !county)) throw new Error('区域图层缺少名称或行政区字段')
      const params = vm.getDataSourceParams(meta)
      const raw = await window.postJson(vm.serverIp + '/stargis/rest/tasks/test/query', vm.getSubmitParams(params))
      const features = raw && raw.result && raw.result.features
      if (!Array.isArray(features)) throw new Error((raw && (raw.vrmsg || raw.message)) || '区域数据服务返回异常')
      if (state.disposed) return
      vm.originParams[kind + 'Params'] = params
      vm.layerParams[kind + 'NameField'] = name.name
      if (kind === 'county') vm.countyData = distinctOptions(features.map(feature => feature.properties[name.name])).map(option => ({ name: option.value }))
      else {
        const grouped = groupTownsByDistrict(features, name.name, county.name)
        vm.townData = grouped
        vm.townCountyData = Object.keys(grouped)
        if ('jiezhenSelect' in vm) vm.jiezhenSelect = Object.fromEntries(Object.keys(grouped).map(key => [key, []]))
      }
    } catch (error) {
      if (!state.disposed) owner.$screenToast.info('区域范围暂不可用，' + error.message)
    } finally {
      if (!state.disposed) vm.allSpin[kind + 'Spin'] = false
    }
  }))
  wrap('changeAttributesName', original => async function (value, option) {
    const request = state.fieldSequence = (state.fieldSequence || 0) + 1
    const version = vm._queryFieldVersion
    // 原方法会截断并格式化数字，通过本次调用的局部请求结果补齐完整原始值。
    if (vm.currentType !== 'Datasource' && vm.currentType !== 'Stargis') return original(value, option)
    const field = option && option.data && option.data.props
    if (!field) return original(value, option)
    vm.attrValueOptions = []
    vm.attriValue = undefined
    vm.operatorName = undefined
    vm.attributeName = field
    vm.operatorOptions = ['6', 'esriFieldTypeString'].includes(String(field.type)) ? vm.stringOperator : vm.numberOperator
    try {
      let response
      if (vm.currentType === 'Datasource') {
        const params = vm.allParams || {}
        response = await window.postJson(vm.serverIp + '/stargis/rest/tasks/test/distinctValues', vm.getSubmitParams({
          datasource: params.datasource, dataset: params.dataset, featureclass: params.featureclass, field: field.value
        }))
      } else {
        const base = String(vm.selecturl || '').replace(/\/(Identify|Query).*$/i, '/')
        // 服务按正整数限制条数，使用 int 上限，避免不同服务把 0 解释为空结果。
        response = await window.postStringAction(base + 'DistinctField', 'maxReturnCount=2147483647&field=' + encodeURIComponent(field.value))
      }
      if (state.disposed || request !== state.fieldSequence || version !== vm._queryFieldVersion) return
      const result = response && (response.result || response)
      if (!result || !Array.isArray(result.values)) throw new Error('字段值服务返回异常')
      vm.attrValueOptions = distinctOptions(result && result.values)
      vm.totolcount = Number(result && (result.count || result.totalcount)) || vm.attrValueOptions.length
    } catch (error) {
      if (!state.disposed && request === state.fieldSequence) owner.$screenToast.info('字段值读取失败，请检查图层服务后重试')
    }
  })
  // 分页下拉挂入 body 会受到缩放画布的坐标影响，使用大屏共用选择器。
  const attachPagers = () => {
    // 在宿主搬动结果表之前保存节点，两个独立轮询的执行顺序不应影响归属。
    el.querySelectorAll('.info-table').forEach(grid => {
      grid.__queryOwner = vm
      if (!state.grids.has(grid)) state.grids.set(grid, { parent: grid.parentNode, next: grid.nextSibling })
    })
    state.grids.forEach((origin, grid) => {
      if (!grid.isConnected) return
      const legacy = grid.querySelector('.ant-pagination-options-size-changer')
      if (!legacy || legacy.__screenPager) return
      const host = document.createElement('span')
      host.className = 'map-query-page-size'
      legacy.parentNode.insertBefore(host, legacy)
      legacy.style.display = 'none'
      const select = new Vue({
        parent: vm,
        render (h) {
          return h(ScreenSelect, {
            class: 'map-query-page-size',
            props: {
              value: vm.ipagination.pageSize,
              options: (vm.ipagination.pageSizeOptions || [6, 10, 20, 50, 100]).map(size => ({ value: Number(size), label: size + ' 条/页' })),
              placement: 'top-start',
              clearable: false,
              searchable: false,
              size: 'sm',
              ariaLabel: '查询结果每页条数'
            },
            on: { change: size => {
              vm.ipagination = { ...vm.ipagination, current: 1, pageSize: Number(size) }
              if (typeof vm.tableChange === 'function') vm.tableChange(vm.ipagination, {}, {})
            } }
          })
        }
      })
      select.$mount(host)
      legacy.__screenPager = select
      state.pagers.push(select)
    })
  }
  attachPagers()
  state.observer = new MutationObserver(attachPagers)
  state.observer.observe(el, { childList: true, subtree: true })
  state.timer = setInterval(attachPagers, 300)
}

export default {
  inserted: connect,
  unbind (el) {
    const state = bindings.get(el)
    if (!state) return
    state.disposed = true
    state.fieldSequence++
    clearInterval(state.timer)
    state.observer.disconnect()
    clearHighlight(state)
    state.stops.forEach(stop => stop())
    state.restores.forEach(restore => restore())
    state.pagers.forEach(pager => { const node = pager.$el; pager.$destroy(); node.remove() })
    state.grids.forEach(({ parent, next }, grid) => {
      grid.classList.remove('is-docked', 'is-open')
      parent.insertBefore(grid, next && next.parentNode === parent ? next : null)
      delete grid.__queryOwner
    })
    el.removeEventListener('click', state.click, true)
    bindings.delete(el)
  }
}
