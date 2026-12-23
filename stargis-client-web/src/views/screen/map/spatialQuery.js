function layerKey (layer) {
  return layer && String(layer.oldid || '')
}

/** 旧版分页服务在区域无命中时可能返回 -1/null，普通查询仍能明确返回成功空集。
 * 只用相同过滤条件复核首条，不能把服务异常直接解释成没有数据。
 */
async function confirmEmptyRegionQuery (vm, submitted) {
  if (!submitted || !submitted.geometry || !submitted.geometry.service || !/\/queryPaged$/.test(vm.serverUrl || '')) return null
  const params = { ...submitted, resultOffset: 0, resultRecordCount: 1, maxReturnCount: 1, returnGeometry: false }
  const response = await window.postJson(vm.serverIp + vm.serverUrl.replace(/\/queryPaged$/, '/query'), vm.getSubmitParams(params))
  const result = response && response.result
  if (!response || response.vrcode == null || Number(response.vrcode) !== 0 || !result || !Array.isArray(result.features)) return null
  const counts = [result.count, result.totalCount].filter(value => value != null)
  if (result.features.length || !counts.length || counts.some(value => Number(value) !== 0)) return null
  return { ...response, result: { ...result, totalCount: 0 } }
}

/** 元数据分两次返回，必须在当前图层的两次读取都完成后一起应用。 */
export function installSpatialQueryGuards (state, wrap) {
  const { vm, owner } = state
  if (!vm.$options || vm.$options.name !== 'QuerySpatialPop') return
  let layerVersion = 0
  let searchVersion = 0
  let resultVersion = 0
  let pendingLayer
  let readyLayer = ''
  const active = (version, key) => !state.disposed && version === layerVersion && key === layerKey(vm.selectedLayerItems)
  const clearResults = () => {
    vm.searchListData = []
    vm.tableCurrRow = null
    if (vm.ipagination) vm.ipagination = { ...vm.ipagination, current: 1, total: 0 }
  }

  wrap('getLayerAttributes', () => function (layer) {
    const version = ++layerVersion
    const key = layerKey(layer)
    readyLayer = ''
    vm.allParams = null
    vm.currentType = ''
    clearResults()
    pendingLayer = (async () => {
      if (!key) return
      try {
        const response = await window.getAction('/app/basicinfo/metaJson', { id: key })
        if (!active(version, key)) return
        const meta = response && response.result
        if (!meta) throw new Error('图层元数据为空')
        if (meta.DBConectionString) {
          const detail = await window.getAction('/app/basicinfo/metaJson', { id: key, flag: true })
          if (!active(version, key)) return
          const dataset = detail && detail.result && detail.result.Datasets && detail.result.Datasets[0]
          const featureClass = dataset && dataset.FeatureClasses && dataset.FeatureClasses[0]
          const fields = featureClass && featureClass.FeatureFields
          if (!Array.isArray(fields)) throw new Error('图层字段元数据不可用')
          // 仍使用插件原有的连接、字段与数据库类型映射，不改源配置和坐标转换。
          vm.getDataSource({ ...meta, fields })
          vm.currentType = 'Datasource'
        } else {
          const url = String(layer.featurcclassid || '')
          if (/stargis\/rest/i.test(url)) vm.currentType = 'Stargis'
          else if (/(arcgis|geoscene)\/rest/i.test(url) && /(MapServer|FeatureServer)/i.test(url)) vm.currentType = 'Arcgis'
        }
        readyLayer = key
      } catch (error) {
        if (active(version, key)) {
          vm.allParams = null
          owner.$screenToast.info('图层信息读取失败，请重新选择图层后重试')
        }
      }
    })()
    return pendingLayer
  })

  wrap('searchData', original => async function (...args) {
    if (!vm.selectedLayerItems) return original(...args)
    const version = layerVersion
    const key = layerKey(vm.selectedLayerItems)
    const search = ++searchVersion
    // 用户可以选完图层立即绘制并查询，无需猜测两次元数据请求何时完成。
    await pendingLayer
    if (!active(version, key) || search !== searchVersion || readyLayer !== key) return
    if (vm.drawtype === '1' && !vm.currentShape) {
      owner.$screenToast.info('请先绘制查询范围')
      return
    }
    return original(...args)
  })

  // 插件将请求与回调写在同一个异步方法内。每次调用独立保留回调上下文，
  // 其余状态读写仍转发到原 Vue 实例，避免旧请求覆盖新图层或新分页。
  ;['handleDatasourceShapePosition', 'handleDatasourceShapePosition_2d', 'queryTableInfo'].forEach(method => {
    const raw = vm.$options.methods && vm.$options.methods[method]
    if (typeof raw !== 'function') return
    wrap(method, () => async function (...args) {
      const version = layerVersion
      const key = layerKey(vm.selectedLayerItems)
      const request = ++resultVersion
      const reset = vm._queryFieldVersion
      const drawtype = vm.drawtype
      const regionKey = () => drawtype === '2' ? JSON.stringify([vm.countryOrTown, vm.selectedXZQHData, vm.townSelected]) : ''
      const region = regionKey()
      const current = () => active(version, key) && request === resultVersion && reset === vm._queryFieldVersion && drawtype === vm.drawtype && region === regionKey()
      let submitted
      let completion
      const handleResponse = async (response, ...rest) => {
        if (!current()) return
        if (response && Number(response.vrcode) === -1 && (!response.vrmsg || response.vrmsg === 'null')) {
          try {
            const empty = await confirmEmptyRegionQuery(vm, submitted)
            if (empty) response = empty
          } catch (error) {
            // 复核失败时继续显示原错误，禁止把网络或连接失败包装成空结果。
          }
        }
        if (current()) return vm.handleSearchData(response, ...rest)
      }
      const context = new Proxy(vm, {
        get (target, property) {
          if (property === 'getSubmitParams') {
            return (...params) => {
              submitted = JSON.parse(JSON.stringify(params[0]))
              return target.getSubmitParams(...params)
            }
          }
          if (property === 'handleSearchData') {
            return (...response) => {
              completion = handleResponse(...response)
              return completion
            }
          }
          return Reflect.get(target, property, target)
        },
        set (target, property, value) { return Reflect.set(target, property, value, target) }
      })
      try {
        const result = await raw.apply(context, args)
        await completion
        return result
      } catch (error) {
        if (current()) {
          clearResults()
          owner.$screenToast.info('空间查询失败，请检查查询服务后重试')
        }
      }
    })
  })

  wrap('handleSearchData', original => function (response, ...args) {
    if (state.disposed) return
    const result = response && response.result
    const failed = !response || (response.vrcode != null && Number(response.vrcode) !== 0)
    if (failed || !result || !Array.isArray(result.features)) {
      clearResults()
      // 服务错误不能显示为成功的“暂无数据”，也不能在错误提示中输出连接凭据。
      owner.$screenToast.info('空间查询失败，查询服务返回异常，请重试')
      return
    }
    return original({ ...response, result: { ...result, fields: Array.isArray(result.fields) ? result.fields : [] } }, ...args)
  })
}
