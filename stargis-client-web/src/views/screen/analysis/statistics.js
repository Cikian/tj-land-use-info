/** 三类普通统计的系列名由 GetPipeType 转为中文，图例必须使用相同名称。 */
export function installStatisticsLegend (plugin, key, scope) {
  const method = { xzanalyse: 'StartPropertyAnalyse', gjanalyse: 'StartDiameterAnalyse', czanalyse: 'StartMaterialAnalyse' }[key]
  if (!method || typeof plugin[method] !== 'function') return () => {}
  const original = plugin[method]
  plugin[method] = function (...args) {
    const previous = scope.gxlist
    const codes = Object.keys(scope.result || {})
    scope.gxlist = Array.from(new Set(codes.map(code => plugin.GetPipeType(code))))
    try {
      return original.apply(this, args)
    } finally {
      // 插件的表格、导出与其它统计共享原始代码列表，图表调用结束即归还。
      scope.gxlist = previous
    }
  }
  return () => { plugin[method] = original }
}

/** 在插件同步创建前后记录新增监听，只移除本实例注册的回调。 */
export function captureStatisticsListeners (bus, event) {
  const before = new Set((bus._events && bus._events[event]) || [])
  return () => {
    const added = ((bus._events && bus._events[event]) || []).filter(handler => !before.has(handler))
    return () => added.forEach(handler => bus.$off(event, handler))
  }
}
