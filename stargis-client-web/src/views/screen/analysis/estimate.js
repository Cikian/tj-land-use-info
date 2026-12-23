/** 只用于读取匹配旧切片编号，不修改业务库的编号。 */
export function estimateLandCode (value) {
  const code = String(value == null ? '' : value)
    .replace(/\(/g, '（').replace(/\)/g, '）')
    .replace(/[_—–―‐‑‒−－﹣～〜]/g, '-')
    .replace(/[\s\u200b-\u200d\ufeff]/g, '')
    .replace(/【[^】]*】/g, '')
  return code && !code.endsWith('号') ? code + '号' : code
}

/** 切片与三维要素的字段可能采用英文编码或中文别名。金额统一成亿元。 */
export function readEstimateLand (props) {
  const fields = Object.keys(props || {}).map(key => ({
    key,
    name: key.toLowerCase().replace(/[_\s（）()]/g, ''),
    value: props[key]
  }))
  const text = names => {
    for (const name of names) {
      const field = fields.find(item => item.name === name && item.value != null && String(item.value).trim())
      if (field) return String(field.value).trim()
    }
    return ''
  }
  let crj = null
  // 只识别金额本身，避免误把“出让金缴纳比例”等字段当作总金额。
  for (const name of ['crj', 'crzj', '出让金', '出让金亿元', '出让金万元', '出让金元', '土地出让金', '土地出让金亿元', '土地出让金万元', '土地出让金元']) {
    const field = fields.find(item => item.name === name && item.value != null && item.value !== '')
    if (!field || (typeof field.value !== 'string' && typeof field.value !== 'number')) continue
    const raw = String(field.value).replace(/[,，\s]/g, '')
    const match = raw.match(/^([+-]?(?:\d+(?:\.\d*)?|\.\d+))(亿元|万元|元)?$/)
    if (!match) continue
    const unit = match[2] || (field.name.endsWith('万元') ? '万元' : field.name.endsWith('亿元') ? '亿元' : field.name.endsWith('元') ? '元' : '亿元')
    const amount = Number(match[1]) / (unit === '万元' ? 10000 : unit === '元' ? 100000000 : 1)
    if (Number.isFinite(amount) && amount > 0 && Number.isFinite(amount * 10000)) {
      crj = amount
      break
    }
  }
  return {
    crzdbh: text(['crzdbh', '出让宗地编号', '宗地编号']),
    dkmc: text(['dkmc', '地块名称']),
    crj
  }
}

/** 按旧版 ptgsManager.js 计算，返回万元区间并保留两位小数。 */
export function estimateRange (crj) {
  const ptf = Number(crj) * 10000
  const num = ptf / 2 * 0.3
  const roundHundredth = value => Math.round((value + 1e-9) * 100) / 100
  return {
    // 以万元为单位保留到分，防止 JavaScript 浮点尾差进入界面。
    low: roundHundredth(ptf / 2 - num),
    high: roundHundredth(ptf / 2 + num)
  }
}

/* ---------------------------------------------------------------------------
 * 道路配套费估算（旧版 ptgsAnalysis.html / spaceQuery.js 的算法）
 *   在地图上沿道路画一个多边形，所画的**每条边当作一条道路**（长度 = 边长，米）
 *   → 每条路按等级取单价（万元 / 米）
 *   → 下限 = Σ(长度 × 等级单价) × 系数 × 1.1，上限 = Σ(长度 × 55) × 系数 × 1.3
 *   等级单价沿用旧代码 getWidth()：主干路 55、次干路 30、支路 15、配套完善道路 0，
 *   上限统一按 55。系数（ptfy）按行政区划取自业务库 land_estimate_ptfy（见 ptfyFor）。
 * ------------------------------------------------------------------------ */
export const ROAD_GRADES = [
  { label: '配套完善道路', unit: 0 },
  { label: '城市主干路', unit: 55 },
  { label: '城市次干路', unit: 30 },
  { label: '城市支路', unit: 15 }
]
export const ROAD_GRADE_DEFAULT = '城市支路'
export const ROAD_UNIT_MAX = 55
export const ESTIMATE_LOW_RATIO = 1.1
export const ESTIMATE_HIGH_RATIO = 1.3

/** 业务库里兜底那一行的行政区划（旧库 default_supporting_fee 的「默认」行） */
export const DISTRICT_PTFY_DEFAULT_KEY = '默认'

/**
 * 某行政区划的配套费系数。取值规则同旧接口 getPtfy：
 * 该区有记录且 ptfy > 0 用该区的；ptfy 为 0 或没有该区的记录，用「默认」行；都没有返回 null。
 * @param {Object} map 行政区划 → 系数（后端 /land/estimate/ptfy/list 按行整理而成）
 */
export function ptfyFor (map, district) {
  const positive = value => {
    const number = Number(value)
    return number > 0 ? number : 0
  }
  return positive(map && map[district]) || positive(map && map[DISTRICT_PTFY_DEFAULT_KEY]) || null
}

/**
 * 空间查询功能配置里行政区界图层的 id。
 * 配置在 GIS 功能配置「空间查询」(QuerySpatial) 的 dataurl，形如
 *   {"行政区界":{"type":"featureclass","value":"<图层 class id>"},"街道界":{...}}，
 * 老版本插件认的是 {"countyData":"<图层 class id>"}，两种写法都认。没配置返回 ''。
 */
export function districtLayerId (dataurl) {
  let config = dataurl
  if (typeof config === 'string') {
    try { config = JSON.parse(config) } catch (error) { return '' }
  }
  if (!config || typeof config !== 'object') return ''
  const layer = config['行政区界'] || config['管理区界'] || config['行政区']
  const id = layer !== undefined && layer !== null ? (layer.value !== undefined ? layer.value : layer) : config.countyData
  return id === undefined || id === null ? '' : String(id)
}

/**
 * 行政区界图层里行政区名称的字段名：与地图管理空间查询同一套识别顺序
 * （QHMC / XZQH / NAME / MC，不区分大小写），配置里指定了 countyNameField 则优先。
 * @param {Array<{name: string}>} fields 图层字段（中台元数据 FeatureFields）
 */
export function districtNameField (fields, configured) {
  const list = (Array.isArray(fields) ? fields : []).map(field => String(field && field.name).toUpperCase())
  const candidates = (configured ? [configured] : []).concat(['QHMC', 'XZQH', 'NAME', 'MC'])
  const hit = candidates.find(name => list.includes(String(name).toUpperCase()))
  return hit || ''
}

function inRing (point, ring) {
  let inside = false
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const xi = ring[i][0]
    const yi = ring[i][1]
    const xj = ring[j][0]
    const yj = ring[j][1]
    if ((yi > point[1]) !== (yj > point[1]) && point[0] < (xj - xi) * (point[1] - yi) / (yj - yi) + xi) inside = !inside
  }
  return inside
}

function outerRings (geometry) {
  if (!geometry) return []
  if (geometry.type === 'Polygon') return [geometry.coordinates[0]]
  if (geometry.type === 'MultiPolygon') return geometry.coordinates.map(polygon => polygon[0])
  return []
}

/**
 * 所画范围所在的行政区。查询服务按「相交」返回行政区，范围压到区界上时会同时命中
 * 相邻的几个区，这里取范围顶点落点最多的那个（旧版直接取返回的第一条）。
 * @param {Array<{properties: Object, geometry: Object}>} features 相交的行政区要素
 * @param {number[][]} ring 所画范围的经纬度顶点
 * @param {string} nameField 行政区名称字段
 * @returns {string} 行政区名称；识别不到返回 ''
 */
export function dominantDistrict (features, ring, nameField) {
  let best = null
  ;(Array.isArray(features) ? features : []).forEach(feature => {
    const rings = outerRings(feature && feature.geometry)
    const count = (Array.isArray(ring) ? ring : []).reduce((sum, point) => sum + (rings.some(item => inRing(point, item)) ? 1 : 0), 0)
    if (!best || count > best.count) best = { name: feature.properties && feature.properties[nameField], count }
  })
  return best && best.name !== undefined && best.name !== null && String(best.name).trim() ? String(best.name).trim() : ''
}

/**
 * 所画多边形的每条边当作一条道路（旧版对所画图形 GetSegment 逐段取长度的做法）。
 * @param {number[][]} ring 经纬度顶点 [[lon, lat], ...]，首尾是否闭合都行
 * @param {(a: number[], b: number[]) => number} distance 两顶点间的地面长度（米）
 * @returns {[{ name: string, lengthM: number, grade: string }]}
 */
export function roadsFromRing (ring, distance) {
  const points = (Array.isArray(ring) ? ring.slice() : [])
    .filter(point => Array.isArray(point) && Number.isFinite(Number(point[0])) && Number.isFinite(Number(point[1])))
  const first = points[0]
  const last = points[points.length - 1]
  // GeoJSON 的环首尾闭合，闭合点不是顶点
  if (points.length > 1 && first[0] === last[0] && first[1] === last[1]) points.pop()
  return points.map((point, index) => {
    const next = points[(index + 1) % points.length]
    return {
      name: '道路 ' + (index + 1),
      lengthM: Math.round(distance(point, next) || 0),
      grade: ROAD_GRADE_DEFAULT
    }
  })
}

/**
 * 按旧版 toGetPtfy() 计算区间。
 * @param roads [{ lengthM, grade }] 所画范围的各条边（grade 为 ROAD_GRADES 的 label）
 * @param ptfy 配套费系数
 */
export function estimateRoadRange (roads, ptfy) {
  const list = Array.isArray(roads) ? roads : []
  const factor = Number(ptfy) > 0 ? Number(ptfy) : 0
  const unitOf = (grade) => {
    const hit = ROAD_GRADES.find(item => item.label === grade)
    return hit ? hit.unit : 0
  }
  const lengthOf = (road) => {
    const value = Number(road && road.lengthM)
    return Number.isFinite(value) && value > 0 ? value : 0
  }
  const totalLength = list.reduce((sum, road) => sum + lengthOf(road), 0)
  const minCost = list.reduce((sum, road) => sum + lengthOf(road) * unitOf(road.grade), 0)
  const maxCost = list.reduce((sum, road) => sum + lengthOf(road) * ROAD_UNIT_MAX, 0)
  return {
    totalLength: Math.round(totalLength),
    minCost: Math.round(minCost),
    maxCost: Math.round(maxCost),
    factor,
    low: Math.round(minCost * factor * ESTIMATE_LOW_RATIO),
    high: Math.round(maxCost * factor * ESTIMATE_HIGH_RATIO)
  }
}
