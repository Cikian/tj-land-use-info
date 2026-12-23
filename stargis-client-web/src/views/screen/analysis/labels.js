/** 插件提供 windowClose 负责同时注销渲染监听与浮层，不能直接移除共享 DOM。 */
export function clearPluginLabels (scope) {
  let cleared = 0
  ;['labelCus', 'labelCoo'].forEach(key => {
    const labels = scope[key]
    if (!Array.isArray(labels)) return
    const remaining = []
    labels.slice().forEach(entry => {
      const label = entry && entry.obj
      if (!label || typeof label.windowClose !== 'function') {
        remaining.push(entry)
        return
      }
      try {
        label.windowClose()
        cleared++
      } catch (error) {
        // 失败项保留引用，以便重试，避免留下无法再清除的标注。
        remaining.push(entry)
      }
    })
    labels.splice(0, labels.length, ...remaining)
  })
  return cleared
}

/** S3M 属性既可能是对象，也可能为服务返回的 name/value 数组。 */
export function normalizePipeProperties (value) {
  if (!value) return {}
  const wrapped = value.result || value.attributes || (Array.isArray(value.values) ? value.values : null)
  if (wrapped && wrapped !== value) return normalizePipeProperties(wrapped)
  const source = value
  if (Array.isArray(source)) {
    if (source.some(item => item && item.name !== undefined && item.value !== undefined)) {
      return source.reduce((props, item) => {
        if (item && item.name !== undefined) props[String(item.name).toLowerCase()] = item.value
        return props
      }, {})
    }
    return normalizePipeProperties(source[0])
  }
  return Object.keys(source).reduce((props, key) => {
    props[key.toLowerCase()] = source[key]
    return props
  }, {})
}

export function readDepth (props) {
  const values = normalizePipeProperties(props)
  const read = names => {
    for (const name of names) {
      const raw = values[name]
      if (raw === undefined || raw === null || String(raw).trim() === '') continue
      const value = Number(String(raw).trim().replace(/\s*(米|m)$/i, ''))
      if (Number.isFinite(value)) return value
    }
    return null
  }
  // 管点表通常只有一个埋深字段（MS / 埋深），single 供调用方退化成「埋深：X」
  return {
    start: read(['qsms', '起点埋深']),
    end: read(['zzms', '终点埋深']),
    single: read(['ms', '埋深'])
  }
}
