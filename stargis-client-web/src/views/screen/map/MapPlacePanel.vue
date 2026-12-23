<template>
  <!--
    MapPlacePanel 地图管理页右面板「地名定位」
    ==================================================================
    逻辑提取自老三维工作台顶栏搜索框 HomeHeader.vue（本仓库可读源码，
    与 stargis-function 插件 QueryPlaceName/QueryPlaceNamePop 同一套实现）：
      配置  登录后中台功能配置 sysConfig.ShortCut 里 componentname =
            'QueryPlaceName' 的项 → dataurl（{dbData1: 数据源id, fields1: 字段}）
            → jeecg 后端 /app/basicinfo/metaJson 取数据源元信息 → allParams
      查询  数据库型(DatasourceID)：组装 fuzzyValues 模糊查询 → POST 中台
            数据服务 VUE_DATA_SERVER_URL + serverUrl（/stargis/rest/tasks/test/query）
            要素服务型(Featurcclassid)：星图 FeatureServer 走 Cesium.SpatialFilter，
            ArcGIS 服务走 Cesium.QueryTask（where 字段 like '%关键词%'）
      定位  GeoJsonDataSource 画青色图形（贴地）+ DynamicDivLabel 气泡标签，
            相机 setView 到要素包围盒（外扩 0.005°）

    与原实现的两处刻意差异（本组件内注释标明）：
      1. 搜索结果只列在面板里，点击某条才画图定位（原版搜索完成即全量画图，
         点结果时清掉重画选中项；这里保持「点结果才画」的一致体验）；
      2. 原版把名称写在搜索下拉里，这里直接用结果列表呈现，选中要素的
         全部属性落到下方「字段名/字段值」表（复用拾取查询面板的表格切图）。

    没有配置（sysConfig 里没有 QueryPlaceName 项）时给出提示，不报错；
    ?map=0 预览（无 Cesium）时查询和列表照常，画图与飞行自动跳过。
  -->
  <div class="map-place">
    <img class="map-place__title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
    <h2 class="map-place__title">地名定位</h2>

    <section class="map-place__panel stage-hit">
      <!-- 搜索框（与首页图层面板检索框同款切图） -->
      <div class="map-place__search">
        <img class="map-place__search-bg" :src="hf.fieldSearch" alt="" aria-hidden="true" />
        <input
          v-model="keyword"
          class="map-place__search-input"
          type="text"
          placeholder="请输入地点名称"
          aria-label="地名搜索"
          @keyup.enter="onSearch"
        />
        <img
          class="map-place__search-icon"
          :src="hf.fieldSearchIcon"
          alt="搜索"
          role="button"
          tabindex="0"
          @click="onSearch"
          @keydown.enter.prevent="onSearch"
        />
      </div>

      <!-- 结果列表（选中要素的属性不在这里展示，经 select 事件交给页面放进底部属性表） -->
      <div class="map-place__list">
        <p v-if="hint" class="map-place__hint">{{ hint }}</p>
        <div
          v-for="(item, index) in results"
          :key="item.id"
          class="map-place__row"
          :class="{ 'is-selected': index === selectedIndex }"
          @click="selectResult(index)"
        >
          <span class="map-place__row-index">{{ index + 1 }}</span>
          <span class="map-place__row-name" :title="item.name">{{ item.name }}</span>
        </div>
      </div>
    </section>
  </div>
</template>

<script>
import { hf } from '@/assets/screen-blue'
import * as turf from '@turf/turf'
import { flashAt } from '../data/locateHighlight'
import { getAction } from '@/api/manage'

/** 实体分组 id（老工作台用的是 placeLocate123，这里换一个避免互相清理） */
const ENTITY_GROUP_ID = 'placeLocateMap123'

function toRows (properties) {
  // 要素属性 → {name, value} 行数组（数值统一转字符串，模板直接渲染）
  const rows = []
  for (const key in properties) {
    if (key === 'name') continue
    const value = properties[key]
    rows.push({ name: key, value: value === null || value === undefined ? '' : String(value) })
  }
  return rows
}

/** 按名称字段取要素标题；★ 切片表的列名大小写不固定（如 PTXMMC / ptxmmc），不区分大小写取 */
function pickName (properties, keys) {
  const lower = {}
  for (const key in properties) lower[String(key).toLowerCase()] = properties[key]
  for (const key of keys) {
    const value = lower[String(key).toLowerCase()]
    if (value !== undefined && value !== null && String(value).trim()) return String(value).trim()
  }
  return ''
}

/** ArcGIS 要素 → GeoJSON（要素服务型数据源用；与老工作台 getArcgisGeomtry 同逻辑） */
function arcgisToGeoJson (item, geometryType) {
  if (geometryType === 'esriGeometryPoint') {
    return turf.point([item.geometry.x, item.geometry.y]).geometry
  }
  if (geometryType === 'esriGeometryPolyline') {
    const depth = item.geometry.paths[0] && item.geometry.paths[0][0] && Array.isArray(item.geometry.paths[0][0][0])
    return (depth ? turf.multiLineString(item.geometry.paths) : turf.lineString(item.geometry.paths)).geometry
  }
  if (geometryType === 'esriGeometryPolygon') {
    const depth = Array.isArray(item.geometry.rings[0][0][0])
    return (depth ? turf.multiPolygon(item.geometry.rings) : turf.polygon(item.geometry.rings)).geometry
  }
  return null
}

export default {
  name: 'MapPlacePanel',
  data () {
    return {
      hf,
      keyword: '',
      searching: false,
      /** 地名数据源是否就绪（中台配置解析完成，至少一个数据源可用） */
      sourceReady: false,
      /** 中台「地名定位」没有配置数据源 */
      noConfig: false,
      /** 数据源就绪前用户输入的关键字，就绪后自动补搜 */
      pendingKeyword: '',
      /**
       * 地名数据源：中台 sysConfig.ShortCut → componentname 'QueryPlaceName' →
       * dataurl（{dbDataN: 数据源id, fieldsN: 名称字段}）经 metaJson 解析而来。
       * db 型：{type:'db', field, param}（VRTaskServer 模糊查询参数）；
       * 要素服务型：{type:'feature', field, url, param}
       */
      sources: [],
      /** 搜索结果：{id, name, rows, geometry:{GeoJson}} */
      results: [],
      selectedIndex: -1,
      /** 动态气泡标签（DynamicDivLabel 实例），离开页面 / 重新搜索时统一关闭 */
      labels: [],
      locateSymbol: 0
    }
  },
  computed: {
    hint () {
      if (this.searching) return '搜索中…'
      if (this.noConfig) return '地名定位未配置数据源，请在中台「快捷功能 → 地名定位」里配置后使用'
      if (!this.sourceReady) return '地名数据源尚未就绪，请稍后再试'
      if (!this.results.length) return this.keyword ? '未找到匹配结果' : '输入名称后回车搜索'
      return ''
    }
  },
  created () {
    this.initDataSource()
  },
  beforeDestroy () {
    this.$emit('select', [])
    this.clearMapObjects()
  },
  methods: {
    /**
     * 解析中台「地名定位」配置得到数据源（与老工作台 / 插件 QueryPlaceName 同一套）：
     * sysConfig.ShortCut.children 里 componentname = 'QueryPlaceName' 的项 →
     * dataurl（{dbDataN: 数据源id, fieldsN: 名称字段}）→ 逐个经
     * /app/basicinfo/metaJsonByClassId 取元信息：
     *   Featurcclassid → 要素服务型；
     *   DBConectionString → 库型，组装 VRTaskServer 模糊查询参数
     *   （与道路定位插件 getDataSource 的参数结构一致）。
     * ★ 之前这里搜的是「地块数据 / 配套数据」切片表，没按中台配置走，
     *   所以图上能拾取到的地名查不出来。
     */
    initDataSource () {
      const config = this.$store.getters.sysConfig || {}
      const module = config.ShortCut
      const item = module && module.children
        ? module.children.find((child) => child.componentname === 'QueryPlaceName')
        : null
      let dataParam = null
      try {
        dataParam = item && item.dataurl ? JSON.parse(item.dataurl) : null
      } catch (error) {
        dataParam = null
      }
      if (!dataParam) {
        this.noConfig = true
        return
      }
      Object.keys(dataParam)
        .filter((key) => key.indexOf('dbData') === 0)
        .forEach((key) => {
          const field = dataParam['fields' + key.replace('dbData', '')]
          if (field) this.resolveSource(dataParam[key], field)
        })
    },

    /** 数据源 id → 元信息 → sources 里加一项 */
    resolveSource (id, field) {
      Promise.resolve()
        .then(() => getAction('/app/basicinfo/metaJsonByClassId', { id: id, flag: true }))
        .then((res) => {
          const meta = res && res.result
          if (!meta) return
          if (meta.Featurcclassid) {
            this.sources.push({
              type: 'feature',
              field: field,
              url: meta.Featurcclassid,
              param: {
                f: 'json',
                spatialReference: { wkid: '4326' },
                returnGeometry: true,
                layerOption: 'all',
                Featurcclassid: meta.Featurcclassid,
                fieldName: field
              }
            })
          } else if (meta.DBConectionString) {
            const conn = meta.DBConectionString
            const firstClass = meta.Datasets && meta.Datasets[0] && meta.Datasets[0].FeatureClasses
              ? meta.Datasets[0].FeatureClasses[0]
              : null
            this.sources.push({
              type: 'db',
              field: field,
              param: {
                subtask: 'query',
                datasource: {
                  type: this.getDataBaseType(conn.DatasourceType),
                  database: conn.Database,
                  instance: conn.Instance,
                  host: conn.Server,
                  port: parseInt(conn.Port),
                  user: conn.User,
                  pwd: conn.Pwd
                },
                dataset: meta.Datasets && meta.Datasets[0] ? meta.Datasets[0].DatasetName : '',
                featureclass: firstClass ? firstClass.TableName : '',
                resultOffset: 0,
                maxReturnCount: 50,
                returnGeometry: true,
                outFields: field,
                spatialRel: '',
                geometry: {}
              }
            })
          }
          this.sourceReady = this.sources.length > 0
          // 解析完成前用户已经搜过：自动补搜（见 onSearch）
          if (this.sourceReady && this.pendingKeyword) {
            this.pendingKeyword = ''
            this.onSearch()
          }
        })
        .catch((error) => {
          console.error('[地名定位] 解析数据源失败', id, error)
        })
    },

    /**
     * 单个数据源按关键字查询，返回 GeoJSON Feature 数组（properties + geometry）。
     * db 型：POST VRTaskServer（VUE_DATA_SERVER_URL + /stargis/rest/tasks/test/query），
     *        请求体与道路定位插件完全一致，返回 result.features（WGS84 GeoJSON）；
     * feature 型：Cesium.QueryTask 查 ArcGIS 要素服务（where 字段 like '%关键字%'）。
     */
    querySource (source, keyword) {
      if (source.type === 'db') {
        const body = {
          task: 'test',
          synchronize: true,
          inprocess: false,
          param: Object.assign({}, source.param, {
            fuzzyValues: [{ field: source.field, value: keyword }]
          })
        }
        return fetch(window._CONFIG.VUE_DATA_SERVER_URL + '/stargis/rest/tasks/test/query', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(body)
        })
          .then((res) => res.json())
          .then((res) => {
            // 数据服务出错（如「打开数据源异常」）时抛出来，别显示成「未找到匹配结果」
            if (!res || res.vrcode !== 0) throw new Error((res && res.vrmsg) || '数据服务无响应')
            return res.result && Array.isArray(res.result.features) ? res.result.features : []
          })
      }
      const Cesium = window.Cesium
      if (!Cesium) return Promise.resolve([])
      const param = Object.assign({}, source.param, {
        where: encodeURI(source.field + " like '%" + keyword + "%'")
      })
      let url = source.url + '/0/query'
      if (window.secretkey) url += '?secretkey=' + window.secretkey
      return new Cesium.QueryTask(url).execute(new Cesium.Query(param)).then((data) => {
        const features = []
        if (data && data.features) {
          data.features.forEach((raw, index) => {
            if (index >= 100) return
            const name = raw.attributes[source.field]
            const geometry = arcgisToGeoJson(raw, data.geometryType)
            if (name && geometry) features.push({ properties: { [source.field]: name }, geometry: geometry })
          })
        }
        return features
      })
    },

    /* ---------------- 搜索 ---------------- */
    onSearch () {
      const keyword = (this.keyword || '').trim()
      if (!keyword) return
      // 数据源还在解析（中台 metaJson 较慢）：先记下关键字，解析完成后自动补搜，
      // 否则刚打开面板就搜索会被静默忽略，还会误显示「未找到匹配结果」
      if (!this.sourceReady) {
        if (this.noConfig) return
        this.pendingKeyword = keyword
        this.searching = true
        return
      }
      this.clearMapObjects()
      this.results = []
      this.selectedIndex = -1
      this.$emit('select', [])
      this.searching = true
      let pending = this.sources.length
      this.sources.forEach((source, sourceIndex) => {
        // 用 Promise 包一层：查询同步抛错时也能走到 finally，
        // 否则 searching 永远为 true、面板一直显示「搜索中…」
        Promise.resolve()
          .then(() => this.querySource(source, keyword))
          .then((features) => {
            features.forEach((feature, index) => {
              const props = feature.properties || {}
              const geojson = feature.geometry
              if (!geojson) return
              this.results.push({
                id: sourceIndex + '-' + index,
                name: pickName(props, [source.field]) || ('要素 ' + (index + 1)),
                rows: toRows(props),
                geometry: { GeoJson: geojson }
              })
            })
          })
          .catch((error) => {
            console.error('[地名定位] 搜索失败', error)
            this.$screenToast && this.$screenToast.info('地名搜索失败：' + ((error && error.message) || '请稍后重试'))
          })
          .finally(() => { if (--pending === 0) this.searching = false })
      })
    },

    /* ---------------- 定位（对应 drawSelectedOne / drawSelected） ---------------- */
    selectResult (index) {
      this.selectedIndex = index
      const item = this.results[index]
      // 选中要素的属性交给页面（放进底部属性表展示）
      this.$emit('select', item ? item.rows : [])
      if (!item) return
      this.clearMapObjects()
      this.drawSelected(item, item.id)
      // 定位闪烁（与数据管理定位同款视觉反馈）：拾中地块高亮 3 秒
      if (item.geometry && item.geometry.GeoJson) {
        flashAt({ geometries: [JSON.stringify(item.geometry.GeoJson)] })
      }
    },

    /** 画图形 + 气泡标签 + 相机飞到包围盒；无 Cesium（?map=0）时只跳过画图 */
    drawSelected (item, Aid) {
      const Cesium = window.Cesium
      const viewer = window.viewer
      if (!Cesium || !viewer || !item.geometry.GeoJson) return
      const geoJson = item.geometry.GeoJson
      const bbox = turf.bbox(geoJson)
      let lonLat = null
      if (geoJson.type === 'MultiPolygon' || geoJson.type === 'Polygon') {
        const center = turf.center(geoJson)
        if (center && center.geometry) lonLat = center.geometry.coordinates
      } else if (geoJson.type === 'MultiLineString' || geoJson.type === 'LineString') {
        const coords = geoJson.coordinates.flat()
        lonLat = coords.length === 2 ? coords : coords[Math.floor(coords.length / 2 - 1)]
      } else if (geoJson.type === 'Point') {
        // 点要素：标签贴在点上（缺这一支时点要素只画点、不显示名称）
        lonLat = geoJson.coordinates
      }

      Cesium.GeoJsonDataSource.load(geoJson).then((dataSource) => {
        let group = viewer.entities.getById(ENTITY_GROUP_ID)
        if (!group) {
          group = viewer.entities.add(new Cesium.Entity({ id: ENTITY_GROUP_ID }))
        }
        dataSource.entities.values.forEach((entity) => {
          if (entity.polygon) {
            viewer.entities.add({
              parent: group,
              polygon: {
                hierarchy: entity.polygon.hierarchy,
                material: Cesium.Color.AQUA,
                clampToGround: true,
                perPositionHeight: false
              },
              depthTestEnabled: false,
              clampToS3M: true
            })
          } else if (entity.polyline) {
            viewer.entities.add({
              parent: group,
              polyline: {
                positions: entity.polyline.positions,
                material: Cesium.Color.AQUA,
                clampToGround: true,
                width: 5
              },
              depthTestEnabled: false,
              clampToS3M: true
            })
          } else if (entity.point || entity.billboard) {
            // 点要素（中台配置的地名层多为点）：青色圆点 + 白边，贴地、不被遮挡。
            // ★ SuperMap 版 Cesium 把 GeoJSON 点加载成 billboard（图标）而不是 point，两种都要认
            viewer.entities.add({
              parent: group,
              position: entity.position,
              point: {
                pixelSize: 16,
                color: Cesium.Color.AQUA,
                outlineColor: Cesium.Color.WHITE,
                outlineWidth: 2,
                heightReference: Cesium.HeightReference.CLAMP_TO_GROUND,
                disableDepthTestDistance: Number.POSITIVE_INFINITY
              }
            })
          }
        })
        if (lonLat) {
          viewer.entities.add({
            parent: group,
            position: Cesium.Cartesian3.fromDegrees(lonLat[0], lonLat[1], 1),
            label: {
              text: item.name,
              font: '20px sans-serif',
              showBackground: true,
              horizontalOrigin: Cesium.HorizontalOrigin.CENTER,
              verticalOrigin: Cesium.VerticalOrigin.BOTTOM,
              // 标签抬到点标记上方，否则背景框正好盖住点
              pixelOffset: new Cesium.Cartesian2(0, -14),
              disableDepthTestDistance: 700000.0
            }
          })
        }
        if (Aid !== undefined && bbox) {
          // 选中定位：相机落到要素包围盒（与原版一致外扩 0.005°）
          viewer.camera.setView({
            destination: Cesium.Rectangle.fromDegrees(bbox[0] - 0.005, bbox[1] - 0.005, bbox[2] + 0.005, bbox[3] + 0.005)
          })
        }
      })
    },

    /** 清掉本组件画的全部图形与气泡（换工具 / 离开页面 / 重新搜索） */
    clearMapObjects () {
      this.labels.forEach((label) => {
        try { label.obj.windowClose() } catch (error) { /* 已关闭则忽略 */ }
      })
      this.labels = []
      const viewer = window.viewer
      if (viewer && viewer.entities) {
        const group = viewer.entities.getById(ENTITY_GROUP_ID)
        if (group) {
          group._children.slice().forEach((child) => viewer.entities.remove(child))
          viewer.entities.remove(group)
        }
      }
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

.map-place {
  /*
   * 表头 / 单元格的横向偏移与列宽改用**百分比**（以设计稿内容宽 360 换算）：
   *   30 → 8.3333%、161 → 44.7222%、120 → 33.3333%、190 → 52.7778%。
   * 右面板可拖宽（400 → 340~720）后固定 px 会让字段值列贴在左边。
   */

  &__title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__title {
    position: absolute;
    // 与「拾取查询」标题同一位置：文字右缘距右边界 83px
    right: 83px;
    top: 102px;
    margin: 0;
    font-size: var(--screen-font-lg);
    font-weight: 500;
    line-height: 24px;
    color: #ffffff;
    text-align: right;
    white-space: nowrap;
  }

  &__panel {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;
  }

  /* ---------------- 搜索框（同首页图层树检索框） ---------------- */
  &__search {
    position: absolute;
    left: 20px;
    right: 20px;
    top: 20px;
    height: 28px;
  }

  &__search-bg {
    position: absolute;
    left: 0;
    top: 0;
    width: 100%;
    height: 28px;
    display: block;
    pointer-events: none;
  }

  &__search-input {
    position: absolute;
    left: 20px;
    // 左锚 20 + 右锚 50（给搜索图标留 36px）：输入区随面板变宽 / 变窄
    right: 50px;
    top: 0;
    height: 28px;
    padding: 0;
    font-family: inherit;
    font-size: var(--screen-font-sm);
    line-height: 28px;
    color: #ffffff;
    background: transparent;
    border: 0;
    outline: none;

    &::placeholder {
      color: #4a7396;
    }
  }

  &__search-icon {
    position: absolute;
    // 图标贴搜索框右缘（设计稿 360 框里 x=326，即距右 20）
    right: 20px;
    top: 7px;
    width: 14px;
    height: 14px;
    display: block;
    cursor: pointer;
    .screen-focus-ring();
  }

  /* ---------------- 结果列表 ---------------- */
  &__list {
    position: absolute;
    left: 20px;
    right: 20px;
    top: 60px;
    bottom: 30px;
    overflow-y: auto;
    overflow-x: hidden;
  }

  &__hint {
    margin: 100px 0 0;
    font-size: var(--screen-font-sm);
    line-height: 22px;
    color: #4a7396;
    text-align: center;
  }

  &__row {
    position: relative;
    display: flex;
    align-items: center;
    height: 36px;
    padding: 0 10px;
    cursor: pointer;

    &:hover,
    &.is-selected {
      background: rgba(24, 68, 112, 0.55);
    }
  }

  &__row-index {
    width: 26px;
    flex: none;
    font-size: var(--screen-font-sm);
    color: #66afd4;
    font-variant-numeric: tabular-nums;
  }

  &__row-name {
    flex: 1;
    font-size: var(--screen-font-sm);
    line-height: 20px;
    color: #82c6ff;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
}
</style>
