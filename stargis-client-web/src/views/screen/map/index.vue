<template>
  <!--
    地图管理页（高保真 地图管理.html 还原 + 接入原拾取查询功能）
    ==================================================================
    与首页同一版式：真实地图保持可见、可交互，画布上叠三块 UI：
      ├─ 左面板  MapToolPanel（工具箱：18 个工具卡片，按宽度 flex 换行）
      ├─ 右面板  MapPickPanel（拾取查询：当前图层 + 字段名/字段值表）
      └─ 底部    ScreenBottomDock（属性表：可拖高 + 可折叠，默认 47px 收起条）

    ★ 2026-11 三块面板都支持「拖宽 / 拖高 + 折叠」（状态见 panelLayout.js）：
      · 左 / 右面板：整块包一层铺满画布的定位根（.map-screen__left / __right），
        折叠时整体 translateX 滑出屏幕；宽度拖动条贴在面板内侧竖边，
        宽度以 CSS 变量 --panel-left-w / --panel-right-w 下发给子面板；
      · 折叠把手由屏边 ScreenSideRail 提供（★ 挂在屏幕上、不挂进面板，
        否则面板滑走后把手一起滑走，折叠就再也点不回来）；
      · 底部属性表宽度随左右面板的展开 / 折叠自动内缩（bottomInsets）。

    拾取查询接的是 stargis-function 插件里原有的一套（老三维工作台
    HomeHeader 用的同一个组件，全局注册见 main.js 的 Vue.use(StargisFunction)）：
      · <query-pick>   工具按钮组件：btnClick() 进入 / 退出拾取模式，
        内部挂 Cesium LEFT_CLICK 拾中要素 → 查字段别名 → 组装 {name,value} 行
      · 结果通过全局总线抛出：$bus.$emit('showPickQueryPop', rows|false)
        （false = 退出拾取 / 未拾中）。原弹窗 <query-pick-pop> 不渲染，
        由右侧 MapPickPanel 代替它展示结果，版式与高保真一致。
      · 图层名：插件的 payload 里不带图层名，这里追加一个自己的 LEFT_CLICK，
        从 scene.pick 结果里尽力取图层名；取不到就保持原值，由「未拾中 /
        退出拾取 / 切走工具」时的统一清空兜底（见 resetPickResult）。
        ★ 右面板**没有演示数据**（测试问题 P2-02）：未拾取时只有空态。

    地名定位接的是 HomeHeader.vue 里那份可读源码（与插件 QueryPlaceName
    同一套实现），提取成 MapPlacePanel：右面板切到搜索界面，搜到结果列表，
    点结果画图定位 + 属性落字段表；配置来自中台功能配置
    sysConfig.ShortCut → QueryPlaceName（没配置时面板显示提示）。

    道路定位走插件路线（弹窗含道路/路口双页签，逻辑在混淆包里无法可读
    重建）：隐藏 <query-road> 按钮引擎 + 右面板容器内渲染 <query-road-pop>，
    configMin 来自 sysConfig.QueryStatistics → QueryRoad（老工作台
    HomeQueryBody/Footer 同款传法）。没配置时点卡片只弹提示不进模式。
    弹窗原样式是老工作台浮层，靠 .map-screen__road-host 下的深度覆盖
    塞进右面板框里（尺寸铺满、去定位、可滚动）。

    三个工具互斥：激活一个会收起其它两个（插件引擎经 cancelAll 契约
    回调父组件；地名定位由各 toggle 显式关闭）。弹窗若被插件内部关闭
    （showQueryRoadPop false），经总线监听同步回卡片状态。
    注意：容器本身不开启 pointer-events（不加 stage-hit），
    地图的缩放 / 拖动不能被整页模块挡住，由各面板自行 stage-hit。
  -->
  <div class="map-screen" :style="panelStyle">
    <!--
      左面板整块包一层「铺满画布的定位根」：内部保持设计稿绝对坐标不变，
      折叠时整块 translateX 滑出屏幕（位移 = 面板宽 + 屏边 30，见 leftWrapStyle）。
      ★ 定位根铺满画布，必须 pointer-events: none（AGENTS §3.6 第 4 条），
        交互由面板与拖动条自己的 .stage-hit 打开。
    -->
    <div class="map-screen__left" :style="leftWrapStyle">
      <map-tool-panel
        :active-tool="activeTool"
        :height-on="heightOn"
        :underground-on="undergroundOn"
        @toggle-tool="toggleToolByKey"
        @toggle-hd="handleHdExport"
      />

      <!-- 左面板宽度拖动条：贴面板内侧竖边；折叠时藏掉（滑出屏幕的条没有意义） -->
      <screen-resize-bar
        v-show="!layout.left.collapsed"
        class="map-screen__left-resizer stage-hit"
        orientation="vertical"
        :value="layout.left.size"
        :min="layout.left.min"
        :max="layout.left.max"
        aria-label="拖动调整左侧工具面板宽度"
        @input="layout.setSize('left', $event)"
      />
    </div>

    <!--
      右面板只在对应功能激活时挂载：地名定位 / 道路定位（插件弹窗）/
      空间查询 / 属性查询 / 综合查询 / 综合统计 / 拾取查询，以及注册表中的
      弹窗型插件。默认无右面板，量测等地图工具也不显示右面板。
      拾取面板仅属于拾取工具，未拾取时只显示空态，不展示演示数据（P2-02）。
      v-if / v-else-if 让面板互斥挂载：切换时地名面板的
      beforeDestroy 会自动清掉它画的图形和气泡标签。

      ⚠ 分支顺序与插件宿主类名一律保持原样，只整体多包了这一层定位根
        （折叠时整块滑出屏幕）；hidden 的插件引擎留在包装外。
    -->
    <div v-if="hasRightPanel" class="map-screen__right" :style="rightWrapStyle">
      <template v-if="activeTool === 'place'">
        <!-- 选中要素的属性经 select 事件上抛，放进底部属性表展示（见 placeRows） -->
        <map-place-panel @select="placeRows = $event" />
      </template>
      <template v-else-if="activeTool === 'road' && roadConfig">
        <!-- 面板标题（画布坐标层，与其它右面板同位） -->
        <img class="map-screen__road-title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 class="map-screen__road-title">道路定位</h2>
        <!-- 插件弹窗容器：铺满右面板框，内部样式深度覆盖见样式区 -->
        <div class="map-screen__road-host stage-hit">
          <query-road-pop :config-min="roadConfig" />
        </div>
      </template>
      <template v-else-if="activeTool === 'spatial' && spatialConfig">
        <img class="map-screen__spatial-title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 class="map-screen__spatial-title">空间查询</h2>
        <div class="map-screen__spatial-host stage-hit">
          <query-spatial-pop v-query-adapter :config-min="spatialConfig" />
        </div>
      </template>
      <template v-else-if="activeTool === 'attr' && attrConfig">
        <img class="map-screen__attrpanel-title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 class="map-screen__attrpanel-title">属性查询</h2>
        <div class="map-screen__attr-host stage-hit">
          <query-attribute-pop v-query-adapter :config-min="attrConfig" />
        </div>
      </template>
      <template v-else-if="activeTool === 'comp' && compConfig">
        <img class="map-screen__comp-title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 class="map-screen__comp-title">综合查询</h2>
        <div class="map-screen__comp-host stage-hit">
          <query-comprehensive-pop v-query-adapter :config-min="compConfig" />
        </div>
      </template>
      <template v-else-if="activeTool === 'stat' && statConfig">
        <img class="map-screen__stat-title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 class="map-screen__stat-title">综合统计</h2>
        <div class="map-screen__stat-host stage-hit">
          <query-statistic-pop v-query-adapter :config-min="statConfig" />
        </div>
      </template>
      <!-- 其余插件弹窗工具（书签/动画导航/图层管理/高程/地下/地形透明）：
           通用宿主容器 + 数据驱动渲染，标题取自注册表 -->
      <template v-else-if="activePopTool">
        <img class="map-screen__plugin-title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 class="map-screen__plugin-title">{{ activePopTool.title }}</h2>
        <div class="map-screen__plugin-host stage-hit">
          <component :is="activePopTool.popTag" ref="activePopRef" v-mvt-layer-tree :config-min="activePopTool.config" />
        </div>
      </template>
      <map-pick-panel v-else-if="activeTool === 'pick'" :result="pickRows" :layer-name="pickLayer" />

      <!--
        右面板宽度拖动条：贴面板内侧竖边。
        右面板贴的是画布右边缘、内容往左长，所以往**左**拖才是变宽 → reverse。
      -->
      <screen-resize-bar
        v-show="!layout.right.collapsed && hasRightPanel"
        class="map-screen__right-resizer stage-hit"
        orientation="vertical"
        reverse
        :value="layout.right.size"
        :min="layout.right.min"
        :max="layout.right.max"
        aria-label="拖动调整右侧面板宽度"
        @input="layout.setSize('right', $event)"
      />
    </div>

    <!--
      stargis-function 量测/地形类开关引擎（原「直线量测」「地形透明」等按钮
      组件）：btnClick() 直接在地图上进入对应模式（画线/画面/地形开关等），
      没有独立弹窗；激活契约同其它引擎。需要真实地图，?map=0 或未就绪时
      由 toggle 兜底提示。注册表见下方 PLUGIN_TOOLS。
    -->
    <component
      v-for="tool in engineTools"
      :key="'engine-' + tool.key"
      :is="tool.engineTag"
      v-show="false"
      :ref="'engine-' + tool.key"
      :config-min="tool.config"
      aria-hidden="true"
    />

    <!--
      stargis-function 拾取引擎（原「拾取查询」按钮组件，老工作台顶栏同款）。
      按钮本体隐藏，只借用它的拾取逻辑；$parent.cancelAll() 是它的激活契约
      （btnClick 激活时会先调父组件的 cancelAll 关掉其它工具）。
    -->
    <query-pick v-show="false" ref="pickEngine" aria-hidden="true" />

    <!--
      stargis-function 道路定位引擎（原「道路定位」按钮组件，老工作台
      查询统计模块同款）。按钮本体隐藏，只借用它的开关逻辑：btnClick()
      经总线 showQueryRoadPop 开关右上角的弹窗；激活契约同拾取引擎。
      只有配置了数据源才挂载（弹窗与引擎都依赖 configMin）。
    -->
    <query-road
      v-if="roadConfig"
      v-show="false"
      ref="roadEngine"
      :config-min="roadConfig"
      aria-hidden="true"
    />

    <!--
      stargis-function 空间查询引擎（原「空间查询」按钮组件，老工作台
      查询统计模块同款）。btnClick() 经总线 showQuerySpatialPop 开关
      右上角的弹窗；激活契约同拾取/道路引擎。只有配置了数据源才挂载。
    -->
    <query-spatial
      v-if="spatialConfig"
      v-show="false"
      ref="spatialEngine"
      :config-min="spatialConfig"
      aria-hidden="true"
    />

    <!--
      stargis-function 属性查询引擎（原「属性查询」按钮组件，老工作台
      查询统计模块同款）。btnClick() 经总线 showQueryAttributePop 开关
      右上角的弹窗；激活契约同其它引擎。只有配置了数据源才挂载。
    -->
    <query-attribute
      v-if="attrConfig"
      v-show="false"
      ref="attrEngine"
      :config-min="attrConfig"
      aria-hidden="true"
    />

    <!--
      stargis-function 综合查询引擎（原「综合查询」按钮组件，老工作台
      查询统计模块同款；空间范围 + 属性条件 + 查询方案书签三合一）。
      btnClick() 经总线 showQueryComprehensivePop 开关右上角的弹窗；
      激活契约同其它引擎。只有配置了数据源才挂载。
    -->
    <query-comprehensive
      v-if="compConfig"
      v-show="false"
      ref="compEngine"
      :config-min="compConfig"
      aria-hidden="true"
    />

    <!--
      stargis-function 综合统计引擎（原「综合统计」按钮组件，老工作台
      查询统计模块同款；空间/属性筛选 + 分组统计图表）。
      btnClick() 经总线 showQueryStatisticPop 开关右上角的弹窗；
      激活契约同其它引擎。只有配置了数据源才挂载。
    -->
    <query-statistic
      v-if="statConfig"
      v-show="false"
      ref="statEngine"
      :config-min="statConfig"
      aria-hidden="true"
    />

    <!--
      屏边轨道（折叠把手）：★ 必须挂在屏幕上、不能挂进左右面板
      （面板滑走后把手一起滑走，折叠就再也点不回来 —— 首页首版的坑）。
      两条轨道都在 30px 屏边留白里，不覆盖 400 宽的面板，也不挡地图。
    -->
    <screen-side-rail
      side="left"
      :collapsed="layout.left.collapsed"
      collapse-text="收起左侧工具面板"
      expand-text="展开左侧工具面板"
      @toggle="layout.toggle('left')"
    />

    <screen-side-rail
      side="right"
      v-show="hasRightPanel"
      :collapsed="layout.right.collapsed"
      collapse-text="收起右侧面板"
      expand-text="展开右侧面板"
      @toggle="layout.toggle('right')"
    />

    <!--
      底部「属性表」：可拖高 + 可折叠（ScreenBottomDock）。
      默认 collapsed = true（见 panelLayout 的 map 默认值），进入页面仍是
      47px 收起条，与改造前逐像素一致；宽度随左右面板的展开 / 折叠自动内缩。
    -->
    <screen-bottom-dock
      :height="layout.bottom.size"
      :collapsed="layout.bottom.collapsed"
      :min="layout.bottom.min"
      :max="layout.bottom.max"
      :left-inset="bottomInsets.left"
      :right-inset="bottomInsets.right"
      @update:height="layout.setSize('bottom', $event)"
      @update:collapsed="layout.setCollapsed('bottom', $event)"
    >
      <!-- 地名定位选中的要素属性（没有选中项时不提供插槽，保留属性表自己的空态） -->
      <template v-if="placeRows.length">
        <map-attr-table :rows="placeRows" />
      </template>
    </screen-bottom-dock>
  </div>
</template>

<script>
import MapToolPanel from './MapToolPanel.vue'
import queryAdapter from './queryAdapter'
import MapPickPanel from './MapPickPanel.vue'
import MapPlacePanel from './MapPlacePanel.vue'
import MapAttrTable from './MapAttrTable.vue'
import { queryLandAdminPage } from '@/api/land/landAdmin'
import { queryFacilityAdminPage } from '@/api/land/facilityAdmin'
// 拾取唯一键的字段名唯一来源（地块 crzdbh / 配套项目名称列）——勿在别处手抄拼写
import { SLICE_UNIQUE_FIELDS } from '../data/sliceInfo'
import {
  ScreenResizeBar,
  ScreenSideRail,
  ScreenBottomDock,
  usePanelLayout,
  panelInset,
  panelSlideDistance
} from '@/components/screen'
import { hf } from '@/assets/screen-blue'
import mvtLayerTree from '@/utils/mvt/layerTreeDirective'

/**
 * 拾取面板展示的**业务库字段**（中文标签映射，按业务库列名）。
 * 拾中要素按唯一键（宗地编号/项目名称）回查业务库，查到后展示这些业务字段；
 * 查不到（业务库无对应记录）时回退显示切片属性。
 */
/**
 * 拾取面板展示的**业务库字段**中文标签映射。
 * ★ 内容机器生成自后端 fieldconfig/DataFieldLabels.java（数据管理页共用的中文字典），
 *   两边必须同步 —— 改标签请改后端字典后重新生成，勿在此手改单个条目。
 *   （末尾附加的 shape_le/shape_ar 是注册表没有的几何统计列。）
 * 拾中要素按唯一键（宗地编号/项目名称）回查业务库，查不到时空态不显示。
 */
const LAND_FIELD_LABELS = {
  crzdbh: '出让宗地编号',
  dkmc: '地块名称',
  xzqh: '行政区划',
  xmfl: '项目分类',
  ghydxz: '规划用地性质',
  crj: '出让金（亿元）',
  crsj: '出让时间',
  kjsydmj: '可建设用地面积(平方米)',
  zydmj: '总用地面积（平方米）',
  jsmj: '建设面积（平方米）',
  nrcbdptf: '纳入成本的配套费(万元)',
  wcd: '完成度',
  srr: '受让人',
  htydjfsj: '合同约定交付时间',
  lpmc: '楼盘名称',
  lpjfsj: '楼盘交付时间（或计划交付时间）',
  dz: '东至',
  xz: '西至',
  nz: '南至',
  bz: '北至',
  tdzldw: '土地整理单位',
  tdzljhxdwjh: '土地整理计划下达文件号',
  tdzljh: '土地整理计划',
  ptsfqq: '配套是否齐全',
  ptqkh: '配套情况函',
  ptcbh: '配套筹备函',
  crzdtxsj: '出让宗地图形数据（shp）',
  ptjsnr: '配套建设内容',
  lrdw: '录入单位',
  lrr: '录入人',
  lxdh: '联系电话',
  zlqsnrsm: '资料缺失内容及说明',
  beizhu: '备注',
  xzqh2: '录入单位简称',
  shape_le: '周长(米)',
  shape_ar: '面积(㎡)'
}
const FACILITY_FIELD_LABELS = {
  crzdbh: '出让宗地编号',
  ptxmmc: '配套项目名称',
  dkmc: '地块名称',
  ptsslb: '配套设施类别',
  xzqh: '行政区划',
  gnq: '功能区',
  xmfl: '项目分类',
  jsxx: '建设性质',
  dldj: '道路等级',
  sfzsjtjlz: '是否涉及提级论证',
  tjlzsftg: '提级论证是否通过',
  ghhxkd: '规划红线宽度（米）',
  cd: '长度（米）',
  tzgs: '投资估算（万元）',
  zjly: '资金来源',
  dkcrscndptjgsj: '地块出让时承诺的配套竣工时间',
  jsdw: '建设单位',
  sjdw: '设计单位',
  kcdw: '勘察单位',
  jldw: '监理单位',
  sgdw: '施工单位',
  jsgydw: '接收管养单位',
  xjpfsfwc: '项建批复是否完成',
  xjpfzt: '项建批复状态',
  kypfsfwc: '可研批复是否完成',
  kypfzt: '可研批复状态',
  csjgspfsfwc: '初设及概算批复是否完成',
  csjgspfzt: '初设及概算批复状态',
  gspfje: '概算批复金额（万元）',
  zjlsqk: '资金落实情况',
  sfkg: '是否开工',
  kgzt: '开工状态',
  yjkgsj: '预计开工时间',
  sjkgsj: '实际开工时间',
  sfjg: '是否竣工',
  yjjgsj: '预计竣工时间',
  sjjgsj: '实际竣工时间',
  sfyj: '是否移交',
  ptxmhdydydjdc: '配套项目核定用地与地籍调查',
  xjpfwj: '项建批复文件',
  kypfwj: '可研批复文件',
  csjgspfwj: '初设及概算批复文件',
  dlgh: '道路规划',
  ghgcxk: '规划工程许可',
  gxzhslsj: '管线综合矢量数据（shp）',
  zyptfa: '专业配套方案',
  zyglyj: '专业管理意见',
  ghydxkyhbsxbl: '规划用地许可与划拨手续办理',
  sgxk: '施工许可',
  bdcdj: '不动产登记',
  jgwj: '竣工文件',
  yjwj: '移交文件',
  jtwt: '具体问题',
  gzjy: '工作建议',
  zlqsnrjsm: '资料缺失内容及说明',
  bz: '备注',
  lrdw: '录入单位',
  lrr: '录入人',
  lxdh: '联系电话'
}

/** 业务记录里不展示的列：ID 类、系统审计类、图形大列、软删标记 */
const BUSINESS_EXCLUDED_KEYS = [
  'id', 'gid', '__oid', 'oid_1', 'oid', 'delFlag', 'del_flag',
  'createTime', 'updateTime', 'updateBy', 'updateAccount', 'createuserid',
  'sourceId', 'createBy', 'createAccount',
  'dk_geojson', 'dk_geojson_overview', 'geom'
]

// ★ 归一化（小写、去下划线）后比对：业务 JSON 键是实体驼峰属性名
//   （如 dkGeojson / dkGeojsonOverview），与清单里的列名拼写（dk_geojson）
//   不同体系，精确匹配拦不住驼峰变体。
const normKey = k => String(k).toLowerCase().replace(/_/g, '')
const BUSINESS_EXCLUDED_NORM = new Set(BUSINESS_EXCLUDED_KEYS.map(normKey))

/**
 * 拾取时 identify 的容差（屏幕像素）。小符号（地名点等）点在圆点上仍可能偏离真实坐标几个像素，
 * 插件自带的 1~2 像素容差查不到，见 installIdentifyToleranceHook。
 */
const PICK_TOLERANCE_PX = 12
/** 插件的要素查询地址：/identify（ArcGIS / FeatureServer）与 /tasks/test/identify（数据源查询） */
const IDENTIFY_URL = /\/identify(?:[?#]|$)/i
/** 插件取图层元数据的地址（identify 前逐个勾选图层调用），用来把要素类对到图层名 */
const IDENTIFY_META_URL = /\/metaJsonByTreeId(?:[?#]|$)/i
/** 数据集 / 要素类 → 图层树里的图层名 */
const identifyLayerNames = {}
let identifyHookInstalled = false
let identifyHookOwner = null

/** 图层树里按节点 id 取图层名；图层树不可达时返回空串 */
function layerTreeName (id) {
  if (id === undefined) return ''
  try {
    let el = document.querySelector('.layertree-pop')
    while (el && !el.__vue__) el = el.parentElement
    const walk = nodes => (nodes || []).reduce(
      (found, node) => found || (String(node.id) === decodeURIComponent(id) && node.name) || walk(node.children), '')
    return walk(el && el.__vue__ && el.__vue__.treeData)
  } catch (error) {
    return ''
  }
}

/**
 * 插件开关/弹窗类工具注册表（卡片 key → stargis-function 组件）。
 * 名称对应关系来自 package.html 的插件清单与 HomeHeader 兜底配置：
 *   直线量测=MeasureLine、水平量测=MeasureSpace（3D 空间测量，无独立
 *   垂直量测组件，垂直量测共用一个 MeasureSpace 实例）、面积量测=MeasureArea、
 *   视图书签=Bookmarks、动画导航=AnimationNavigation、图层管理=LayerTree、
 *   地形透明=TransparentTerrain。
 * pop = null 的是开关型（直接在地图上生效，无独立弹窗）；有 pop 的走
 * 「先挂弹窗、再让引擎发 showXxxPop」的通用流程。
 * icon：插件按钮的切图路径（引擎隐藏后只影响它自己的按钮图，不影响功能）。
 * ⚠ 三个例外不走本注册表：
 *   高清出图——老工作台无按钮引擎，直接驱动总线 showScenePlottingPop
 *   开关 ScenePlottingPop（见 toggleHdExport）；
 *   开启地下模式——纯 Cesium 场景开关（scene.undergroundMode），
 *   插件里没有对应组件（见 toggleUnderground）；
 *   开启高程——老系统语义是给数据源图层设置 DEM 可用
 *   （featureLayer.setDemAvailable，见旧系统 common.js openHeight），
 *   同样是本地场景开关（见 toggleHeight）。
 */
const PLUGIN_TOOLS = [
  { key: 'measureLine', title: '直线量测', engine: 'MeasureLine', pop: null, event: null, icon: 'map-btns/MeasureLine' },
  { key: 'measureHorizontal', title: '水平量测', engine: 'MeasureSpace', pop: null, event: null, icon: 'map-btns/MeasureSpace' },
  { key: 'measureVertical', title: '垂直量测', engine: 'MeasureSpace', pop: null, event: null, icon: 'map-btns/MeasureSpace' },
  { key: 'measureArea', title: '面积量测', engine: 'MeasureArea', pop: null, event: null, icon: 'map-btns/MeasureArea' },
  { key: 'bookmark', title: '视图书签', engine: 'Bookmarks', pop: 'BookmarksPop', event: 'showHeaderBookmarksPop', icon: 'map-btns/Bookmarks' },
  { key: 'tour', title: '动画导航', engine: 'AnimationNavigation', pop: 'AnimationNavigationPop', event: 'showAnimationNavigationPop', icon: 'map-btns/AnimationNavigation' },
  { key: 'layers', title: '图层管理', engine: 'LayerTree', pop: 'LayerTreePop', event: null, icon: 'map-btns/QueryPick' },
  { key: 'terrainAlpha', title: '地形透明', engine: 'TransparentTerrain', pop: 'TransparentTerrainPop', event: 'showTerrainPop', icon: 'map-btns/TransparentTerrain' },
  { key: 'hdExport', title: '高清出图', engine: null, pop: 'ScenePlottingPop', event: 'showScenePlottingPop', icon: null }
]

/** PascalCase → kebab-case（组件名 → 全局注册的标签名） */
function toKebab (name) {
  return name.replace(/([A-Z])/g, '-$1').toLowerCase().replace(/^-/, '')
}

export default {
  name: 'MapScreen',
  directives: { mvtLayerTree, queryAdapter },
  components: {
    MapToolPanel,
    MapPickPanel,
    MapPlacePanel,
    MapAttrTable,
    ScreenResizeBar,
    ScreenSideRail,
    ScreenBottomDock
  },
  data () {
    return {
      hf,
      /**
       * 三块面板的尺寸 / 折叠状态（模块级单例，localStorage 持久化）：
       * 左工具箱可拖宽、右面板可拖宽、底部属性表可拖高，三者都能折叠。
       * 状态放在 panelLayout 而不是本组件 data 里，是为了切页 / 刷新后
       * 尺寸还在（页面组件是 v-if 切换的，换页即销毁）。
       */
      layout: usePanelLayout('map'),
      /**
       * 当前激活的左侧工具。右面板仅由具备右侧内容的活动工具触发，
       * 无活动工具以及量测等地图工具都保持隐藏。
       */
      activeTool: '',
      /** 「拾取查询」是否处于拾取模式（= 插件引擎 checked） */
      pickActive: false,
      /**
       * 最近一次拾取结果的 {name,value} 行数组；null = 无结果。
       * ★ 不再回退演示数据（P2-02）：null 时面板只显示空态文案。
       */
      pickRows: null,
      /**
       * 拾中要素所在图层名（取不到时保持空串，面板显示占位符「—」）。
       * ★ 只在两处赋值：这里（初始化）与图层名探测回调；
       *   退出拾取 / 切走工具 / 切模块时由 resetPickResult 复位为空。
       */
      pickLayer: '',
      /**
       * 道路定位插件配置（sysConfig.QueryStatistics → QueryRoad 项）。
       * 没配置时为 null：道路卡片点击只提示，不挂载插件组件
       * （QueryRoadPop 的 created 直接读 configMin 字段，缺了会崩）。
       */
      roadConfig: null,
      /** 道路定位弹窗开关状态（= 道路引擎 checked，随总线事件同步） */
      roadActive: false,
      /** 地名定位选中要素的属性行（[{name,value}]），展示在底部属性表 */
      placeRows: [],
      /**
       * 空间查询插件配置（sysConfig.QueryStatistics → QuerySpatial 项）。
       * 依赖同道路定位：弹窗 created 直读 configMin，没配置不挂载。
       */
      spatialConfig: null,
      /** 空间查询弹窗开关状态（= 空间引擎 checked，随总线事件同步） */
      spatialActive: false,
      /**
       * 属性查询插件配置（sysConfig.QueryStatistics → QueryAttribute 项）。
       * 依赖同道路定位：弹窗 created 直读 configMin，没配置不挂载。
       */
      attrConfig: null,
      /** 属性查询弹窗开关状态（= 属性引擎 checked，随总线事件同步） */
      attrActive: false,
      /**
       * 综合查询插件配置（sysConfig.QueryStatistics → QueryComprehensive 项）。
       * 依赖同道路定位：弹窗 created 直读 configMin，没配置不挂载。
       */
      compConfig: null,
      /** 综合查询弹窗开关状态（= 综合引擎 checked，随总线事件同步） */
      compActive: false,
      /**
       * 综合统计插件配置（sysConfig.QueryStatistics → QueryStatistic 项）。
       * 依赖同道路定位：弹窗 created 直读 configMin，没配置不挂载。
       */
      statConfig: null,
      /** 综合统计弹窗开关状态（= 综合统计引擎 checked，随总线事件同步） */
      statActive: false,
      /** 开启高程的开关状态（驱动数据源图层 setDemAvailable） */
      heightOn: !!(window.viewer && window.viewer.__mapHeightOn),
      undergroundOn: !!(window.viewer && window.viewer.__mapUndergroundOn)
    }
  },
  computed: {
    hasRightPanel () {
      return ['pick', 'place', 'road', 'spatial', 'attr', 'comp', 'stat'].includes(this.activeTool) || !!this.activePopTool
    },
    /**
     * 左右面板宽度以 CSS 变量下发（--panel-left-w / --panel-right-w）。
     *
     * 为什么不逐层传 prop：宽度要同时影响页面里的插件宿主（__road-host 等）
     * 和三个子面板组件（MapToolPanel / MapPickPanel / MapPlacePanel）的一堆
     * 绝对定位元素，逐层传 prop 会把模板写得很啰嗦。CSS 自定义属性会自然
     * 继承进子组件（scoped 也拦不住），子组件里写 `width: var(--panel-left-w, 400px)`
     * 即可，组件签名一个都不用改。
     */
    panelStyle () {
      return {
        '--panel-left-w': `${this.layout.left.size}px`,
        '--panel-right-w': `${this.layout.right.size}px`
      }
    },
    /**
     * 底部属性表的左右内缩（设计画布像素）：
     * 该侧展开 = 面板宽 + 两侧各 30，折叠 = 只剩屏边 30 —— 与首页属性表
     * 460 → 30 的口径完全一致（改前这里是写死的 left/right: 460px）。
     */
    bottomInsets () {
      return {
        left: panelInset(this.layout, 'left'),
        right: this.hasRightPanel ? panelInset(this.layout, 'right') : 30
      }
    },
    /** 左面板折叠位移：整块滑出屏幕（= 面板宽 + 屏边 30），展开时不加 transform */
    leftWrapStyle () {
      if (!this.layout.left.collapsed) return null
      return { transform: `translateX(-${panelSlideDistance(this.layout, 'left')}px)` }
    },
    /** 右面板从右侧滑出（正方向，与左侧镜像） */
    rightWrapStyle () {
      if (!this.layout.right.collapsed) return null
      return { transform: `translateX(${panelSlideDistance(this.layout, 'right')}px)` }
    },
    /**
     * 当前激活的弹窗型插件工具（书签/动画导航/图层管理/高程/地下/地形透明）。
     * 供通用宿主容器渲染对应弹窗。
     */
    activePopTool () {
      const def = PLUGIN_TOOLS.find((tool) => tool.key === this.activeTool && tool.pop)
      if (!def) return null
      return {
        ...def,
        popTag: toKebab(def.pop),
        config: { icon: def.icon }
      }
    },
    /** 需要挂载的隐藏引擎清单（无引擎的工具如高清出图跳过；configMin 只需 icon） */
    engineTools () {
      return PLUGIN_TOOLS
        .filter((tool) => tool.engine)
        .map((tool) => ({
          ...tool,
          engineTag: toKebab(tool.engine),
          config: { icon: tool.icon }
        }))
    }
  },
  watch: {
    /**
     * 工具切换时同步右面板展开状态，并清理上一工具的临时数据。
     *
     * 右面板功能激活时展开右侧布局。这样此前手动折叠过面板后，重新
     * 打开对应功能仍会看到它自己的面板。无面板工具结束后，右侧保持隐藏。
     */
    activeTool (next) {
      if (this.hasRightPanel && this.layout.right.collapsed) {
        this.layout.setCollapsed('right', false)
      }
      if (next !== 'pick') this.resetPickResult()
      // 地名面板随工具卸载，切走时清掉它的属性行（底部属性表随之收起）
      if (next !== 'place') this.placeRows = []
      // 切换工具时，底部属性表里没有内容就收起：表里只会出现空间/属性/综合
      // 查询的结果（由 startAttrGridDockWatch 自动展开）和地名定位选中的要素属性，
      // 道路定位等工具的结果都在右面板，空表展开着只占地方（「暂无数据」）。
      if (this._attrGridOpen !== true && !this.placeRows.length && !this.layout.bottom.collapsed) {
        this.layout.setCollapsed('bottom', true)
      }
    },
    /** 地名定位选中 / 取消选中 → 底部属性表跟着展开 / 恢复折叠 */
    placeRows (rows, prev) {
      if (rows && rows.length) {
        if (!prev || !prev.length) this._placeRowsPrevCollapsed = this.layout.bottom.collapsed
        if (this.layout.bottom.collapsed) this.layout.setCollapsed('bottom', false)
      } else if (prev && prev.length && this._placeRowsPrevCollapsed === true) {
        this.layout.setCollapsed('bottom', true)
      }
    }
  },
  created () {
    this._pickRequestSequence = 0
    /** 本次点击切片拾取是否已命中（命中后插件晚到的结果不再覆盖，见 handlePickResult） */
    this._pickMvtHit = false
    /** 插件拾取命中的是哪次点击（切片那条线「没拾到」时据此不清空面板） */
    this._pickPluginHitId = 0
    /** 插件最近一次 identify 查的是哪个图层（用来给面板补「当前图层」） */
    this._pluginPickLayer = null
    // 拾取结果：payload 是 {name,value} 行数组；false = 取消拾取 / 未拾中
    this.$bus.$on('showPickQueryPop', this.handlePickResult)
    // 道路定位弹窗开关（插件按钮 / 弹窗自带关闭钮都会发）
    this.$bus.$on('showQueryRoadPop', this.handleRoadPopEvent)
    // 空间查询弹窗开关
    this.$bus.$on('showQuerySpatialPop', this.handleSpatialPopEvent)
    // 属性查询弹窗开关
    this.$bus.$on('showQueryAttributePop', this.handleAttrPopEvent)
    // 综合查询弹窗开关
    this.$bus.$on('showQueryComprehensivePop', this.handleCompPopEvent)
    // 综合统计弹窗开关
    this.$bus.$on('showQueryStatisticPop', this.handleStatPopEvent)
    // 其余插件弹窗工具的开关事件（数据驱动注册）
    this._pluginPopListeners = []
    PLUGIN_TOOLS.forEach((tool) => {
      if (!tool.event) return
      const handler = (payload) => this.handlePluginPopEvent(tool.key, payload)
      this._pluginPopListeners.push({ event: tool.event, handler })
      this.$bus.$on(tool.event, handler)
    })
    this.loadRoadConfig()
    this.loadSpatialConfig()
    this.loadAttrConfig()
    this.loadCompConfig()
    this.loadStatConfig()
    this.installIdentifyToleranceHook()
  },
  beforeDestroy () {
    this._pickRequestSequence++
    if (identifyHookOwner === this) identifyHookOwner = null
    this.stopAttrGridDockWatch()
    this.$bus.$off('showPickQueryPop', this.handlePickResult)
    this.$bus.$off('showQueryRoadPop', this.handleRoadPopEvent)
    this.$bus.$off('showQuerySpatialPop', this.handleSpatialPopEvent)
    this.$bus.$off('showQueryAttributePop', this.handleAttrPopEvent)
    this.$bus.$off('showQueryComprehensivePop', this.handleCompPopEvent)
    this.$bus.$off('showQueryStatisticPop', this.handleStatPopEvent)
    this._pluginPopListeners.forEach(({ event, handler }) => this.$bus.$off(event, handler))
    this.stopLayerProbe()
    this.removeLayerNameHandler()
    // 切模块 = 本页被销毁：把拾取结果与图层名一并归零，
    // 免得地图页若被 keep-alive 缓存后回来还挂着上一轮的属性（P2-02）；
    // MVT 拾取画的高亮实体也要一起撤（它是本页自己加的 Cesium 实体）
    this.resetPickResult()
    this.clearPickHighlight()
  },
  /** 切模块（若本页被 keep-alive 缓存）：拾取状态不跨模块保留 */
  deactivated () {
    this.resetPickResult()
    this.clearPickHighlight()
  },
  mounted () {
    // 真实地图（Cesium）由 S3dmViewer 异步创建，等 window.viewer 就绪后再
    // 挂图层名探测；?map=0 预览时永远等不到，轮询若干次后自动放弃
    this.startLayerProbeWhenReady()
    // 插件结果表（空间/属性/综合查询的属性表浮窗）停靠底部抽屉
    this.startAttrGridDockWatch()
  },
  methods: {
    /**
     * 插件结果表停靠底部抽屉（ScreenBottomDock）：
     * 空间/属性/综合查询的属性表浮窗（.pop.bottom-table.info-table）出现时
     * 自动展开抽屉（记住之前的折叠态），消失时恢复；位置由文件尾非 scoped
     * 样式把浮窗钉进抽屉体区域，抽屉高度经 --attr-grid-dock-h 下发（可拖高）。
     * 轮询 300ms 探测显隐——插件内部 v-show 切 display，拿不到它的事件。
     */
    startAttrGridDockWatch () {
      if (this._attrGridTimer) return
      this._dockedGrids = new Map()
      this._attrGridTimer = setInterval(() => {
        const dock = this.$el && this.$el.querySelector('.screen-bottom-dock')
        this._dockedGrids.forEach((origin, grid) => {
          if (!grid.isConnected || !grid.__queryOwner || grid.__queryOwner._isDestroyed) this._dockedGrids.delete(grid)
        })
        // ★ 可能存在多个结果表节点（插件重建查询结果时），全部搬进抽屉
        const grids = dock ? Array.from(document.querySelectorAll('.pop.bottom-table.info-table'))
          .filter(g => g.parentNode !== dock) : []
        grids.forEach(grid => {
          if (!this.$el.contains(grid)) return
          this._dockedGrids.set(grid, { parent: grid.parentNode, next: grid.nextSibling })
          dock.appendChild(grid)
          grid.classList.add('is-docked')
        })
        // 停靠判定看插件自己的 v-show 内联显隐
        const open = !!(dock && Array.from(dock.querySelectorAll('.pop.bottom-table.info-table')).some(grid => grid.style.display !== 'none'))
        // 显隐同步到 .is-open：文件尾样式只对 .is-open 强制 flex，隐藏时不再被 !important 顶出来
        if (dock) {
          dock.querySelectorAll('.pop.bottom-table.info-table').forEach((grid) => {
            grid.classList.toggle('is-open', grid.style.display !== 'none')
          })
        }
        if (open === this._attrGridOpen) return
        this._attrGridOpen = open
        if (open) {
          this._attrGridPrevCollapsed = this.layout.bottom.collapsed
          if (this.layout.bottom.collapsed) this.layout.setCollapsed('bottom', false)
        } else if (this._attrGridPrevCollapsed === true) {
          this.layout.setCollapsed('bottom', true)
        }
        const root = this.$el
        if (root) root.classList.toggle('is-attr-grid-open', open)
      }, 300)
    },
    stopAttrGridDockWatch () {
      if (this._dockedGrids) {
        this._dockedGrids.forEach(({ parent, next }, grid) => {
          grid.classList.remove('is-docked', 'is-open')
          parent.insertBefore(grid, next && next.parentNode === parent ? next : null)
        })
        this._dockedGrids.clear()
      }
      if (this._attrGridTimer) {
        clearInterval(this._attrGridTimer)
        this._attrGridTimer = null
      }
    },

    /**
     * 插件按钮的激活契约：btnClick() 激活前会调用 $parent.cancelAll()
     * 关掉兄弟工具（拾取/道路/空间/属性/综合引擎激活时都会走到这里）。
     */
    cancelAll () {
      this.closeOtherTools(null)
    },

    /**
     * 左面板「拾取查询」卡片 → 切换拾取模式，并把状态同步回卡片。
     * ★ 混合模式（2026-11-16）：插件 QueryPick 引擎负责**原有拾取**
     *   （S3M 模型 / 实体标绘 / 管线等一切可拾对象，结果经总线
     *   showPickQueryPop 进右面板——原有功能原样保留），MVT 是**叠加**：
     *   点击处没有拾中 3D 对象时，才由本组件 LEFT_CLICK 分支（probe）
     *   做 MVT pickFeatures + 业务库回查。
     *   之前纯前端化导致原有图层拾取全断（用户指出：MVT 只是补充，
     *   不能替代原有功能）。
     */
    togglePick () {
      const engine = this.$refs.pickEngine
      if (!engine) return
      this.closeOtherTools('pick')
      this._pickRequestSequence++
      this.clearPickHighlight()
      this.pickLayer = ''
      this.pickRows = []
      try {
        engine.btnClick()
      } catch (error) {
        // 插件引擎进入拾取模式要访问 window.viewer.scene：
        // ?map=0 预览或 Cesium 还没就绪时会抛错，兜住并复位引擎，
        // 避免「卡片亮着但拾取实际没生效」的卡死状态
        try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 引擎复位失败不必再处理 */ }
        this.pickActive = false
        this.activeTool = ''
        this.resetPickResult()
        this.$screenToast.info('地图未就绪，拾取查询暂不可用')
        return
      }
      this.pickActive = !!engine.checked
      this.activeTool = this.pickActive ? 'pick' : ''
      // 退出拾取（卡片再点一次）：面板回到默认空态，旧结果与图层名必须清掉，
      // 本次拾取画的高亮也要撤（否则退出后地图上还留着一个高亮块）
      if (!this.pickActive) {
        this.resetPickResult()
        this.clearPickHighlight()
      }
    },

    /**
     * 插件拾取的请求修正（插件是压缩包，改不了它的参数，只能在请求发出前处理）。
     * ① 容差：插件发 identify 时容差写死为 1~2，而且按固定 600px 宽的 imageDisplay 换算，实际只
     *   相当于屏幕上约 2~3 个像素。地名点这类小符号，点在圆点上但偏离真实坐标几个像素就查不到
     *   （实测点在圆点中心仍偏差约 6.5 像素，服务端返回空要素）。拾取查询激活期间，把 identify
     *   请求（请求体里的 tolerance，或地址栏里的 tolerance=）改写成约 PICK_TOLERANCE_PX 个屏幕像素。
     * ② 图层名：identify 的结果不带图层名。插件查询前会逐个取勾选图层的元数据，从里面记住
     *   「数据集 / 要素类 → 图层名」，identify 命中后据此给面板补上「当前图层」。
     */
    installIdentifyToleranceHook () {
      identifyHookOwner = this
      if (identifyHookInstalled) return
      identifyHookInstalled = true
      const active = () => !!(identifyHookOwner && identifyHookOwner.pickActive)
      const tolerance = () => {
        const canvas = window.viewer && window.viewer.scene && window.viewer.scene.canvas
        const width = canvas && canvas.clientWidth ? canvas.clientWidth : 1200
        // 服务端 1 个容差单位 = 画布宽 / 600 个屏幕像素（插件的 imageDisplay 固定为 600×400）
        return Math.max(2, Math.ceil(PICK_TOLERANCE_PX * 600 / width))
      }
      const isIdentify = (url) => IDENTIFY_URL.test(String(url || ''))
      const rewriteUrl = (url) => String(url).replace(
        /([?&]tolerance=)\d+(?:\.\d+)?/i,
        (match, prefix) => prefix + tolerance()
      )
      const rewriteBody = (body) => (typeof body === 'string'
        ? body.replace(/"tolerance":\s*\d+(?:\.\d+)?/g, () => `"tolerance":${tolerance()}`)
        : body)
      const parseJson = (text) => {
        try {
          return JSON.parse(text)
        } catch (error) {
          return null
        }
      }
      const rememberLayerName = (url, text) => {
        const response = parseJson(text)
        const result = response && response.result
        if (!result || !Array.isArray(result.Datasets)) return
        const id = (/^[^?#]*\?(?:[^#]*&)?id=([^&#]+)/.exec(url) || [])[1]
        const name = layerTreeName(id) || (result.DBConectionString && result.DBConectionString.Name) || ''
        if (!name) return
        result.Datasets.forEach((dataset) => {
          (dataset.FeatureClasses || []).forEach((featureClass) => {
            identifyLayerNames[dataset.DatasetName + '/' + featureClass.TableName] = name
          })
        })
      }
      const identifyLayerName = (body) => {
        const request = parseJson(body)
        const param = request && request.param
        return (param && identifyLayerNames[param.dataset + '/' + param.featureclass]) || ''
      }
      const rememberHit = (layerName) => {
        const owner = identifyHookOwner
        if (owner && owner.pickActive) owner._pluginPickLayer = { seq: owner._pickRequestSequence, name: layerName }
      }

      const rawOpen = XMLHttpRequest.prototype.open
      const rawSend = XMLHttpRequest.prototype.send
      XMLHttpRequest.prototype.open = function (method, url) {
        const target = String(url || '')
        if (isIdentify(target)) {
          this.__identifyUrl = target
          if (active() && /[?&]tolerance=/i.test(target)) arguments[1] = rewriteUrl(target)
        } else if (IDENTIFY_META_URL.test(target)) {
          this.addEventListener('loadend', () => rememberLayerName(target, this.responseText))
        }
        return rawOpen.apply(this, arguments)
      }
      XMLHttpRequest.prototype.send = function (body) {
        if (active() && this.__identifyUrl && typeof body === 'string') {
          const layerName = identifyLayerName(body)
          // 发出时就登记：这一层若命中，插件随后发来的属性行就归在这个图层下（见 handlePickResult）
          if (layerName) rememberHit(layerName)
          return rawSend.call(this, rewriteBody(body))
        }
        return rawSend.apply(this, arguments)
      }
      const rawFetch = window.fetch
      if (typeof rawFetch === 'function') {
        window.fetch = function (input, init) {
          if (active() && typeof input === 'string' && isIdentify(input)) {
            if (/[?&]tolerance=/i.test(input)) input = rewriteUrl(input)
            if (init && typeof init.body === 'string') {
              init = Object.assign({}, init, { body: rewriteBody(init.body) })
            }
          }
          return rawFetch.call(this, input, init)
        }
      }
    },

    /** 左面板「地名定位」卡片 → 切换右面板到地名定位搜索；再点一次退出 */
    /**
     * 复位除指定工具外的全部插件引擎 + 收起地名定位面板。
     * 五个工具互斥的统一入口：每个 toggle 的打开路径先调它。
     * （插件引擎激活时自己也会调 $parent.cancelAll()，两者殊途同归。）
     */
    closeOtherTools (current) {
      if (current !== 'place' && this.activeTool === 'place') this.activeTool = ''
      if (current !== 'pick') this.closePickEngine()
      // 高清出图无引擎：切走时直接经总线关闭出图弹窗
      if (current !== 'hdExport' && this.activeTool === 'hdExport') {
        this.$bus.$emit('showScenePlottingPop', false)
      }
      // 注册表里的插件引擎（量测/书签/动画导航/图层管理/高程/地下/地形透明）
      PLUGIN_TOOLS.forEach((tool) => {
        if (tool.key === current) return
        const engine = this.getEngine(tool.key)
        if (engine && engine.checked) {
          try { engine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
        }
      })
      if (current !== 'road') this.closeRoadEngine()
      if (current !== 'spatial') this.closeSpatialEngine()
      if (current !== 'attr') this.closeAttrEngine()
      if (current !== 'comp') this.closeCompEngine()
      if (current !== 'stat') this.closeStatEngine()
    },

    togglePlace () {
      if (this.activeTool === 'place') {
        this.activeTool = ''
        return
      }
      this.closeOtherTools('place')
      this.activeTool = 'place'
    },

    /**
     * 左面板「道路定位」卡片 → 切换右面板到插件道路定位弹窗；再点一次退出。
     * 弹窗依赖 configMin（功能配置里的数据源），没配置时只提示不进模式。
     */
    toggleRoad () {
      if (!this.roadConfig) {
        this.$screenToast.info('道路定位未配置数据源，请在 GIS 功能配置「查询统计 → 道路定位」里配置后使用')
        return
      }
      const engine = this.$refs.roadEngine
      if (this.activeTool === 'road') {
        // 再点一次 = 关闭弹窗（引擎走 cancelChecked，总线发 false，监听里同步状态）
        if (engine) engine.btnClick()
        this.roadActive = false
        this.activeTool = ''
        return
      }
      this.closeOtherTools('road')
      if (!engine) {
        // 配置刚就绪、引擎还没挂载完成的瞬间（正常使用几乎不会遇到）
        this.$screenToast.info('道路定位组件未就绪，请稍后再试')
        return
      }
      // 顺序不能反：先切模式把弹窗挂载出来，再让引擎发「开」事件——
      // 弹窗的 $once('showQueryRoadPop') 监听是挂载后才注册的，
      // 先发后挂会让弹窗错过事件、内容一直隐藏
      this.activeTool = 'road'
      this.$nextTick(() => {
        engine.btnClick()
        this.roadActive = !!engine.checked
        if (!this.roadActive && this.activeTool === 'road') this.activeTool = ''
      })
    },

    /** 关闭拾取模式并作废在途请求（三工具互斥用） */
    closePickEngine () {
      if (!this.pickActive) return
      this.pickActive = false
      this._pickRequestSequence++
      this.clearPickHighlight()
      if (this.activeTool === 'pick') this.activeTool = ''
      // 退出拾取工具 = 旧结果作废（P2-02：不留上一次的属性）
      this.resetPickResult()
    },

    /** 复位道路引擎（三工具互斥用）：btnClick 走 cancelChecked，总线发 false */
    closeRoadEngine () {
      if (!this.roadActive || !this.$refs.roadEngine) return
      try { this.$refs.roadEngine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
      this.roadActive = false
      if (this.activeTool === 'road') this.activeTool = ''
    },

    /** 道路定位弹窗开关总线事件：弹窗自带关闭钮关闭时同步回卡片状态 */
    handleRoadPopEvent (payload) {
      this.roadActive = !!payload
      if (!payload && this.activeTool === 'road') this.activeTool = ''
    },

    /** 读取道路定位的功能配置（sysConfig.QueryStatistics → QueryRoad 项） */
    loadRoadConfig () {
      const config = this.$store.getters.sysConfig || {}
      const module = config.QueryStatistics
      const item = module && module.children
        ? module.children.find((child) => child.componentname === 'QueryRoad')
        : null
      this.roadConfig = item || null
    },

    /**
     * 左面板「空间查询」卡片 → 切换右面板到插件空间查询面板；再点一次退出。
     * 弹窗依赖 configMin（功能配置里的数据源），没配置时只提示不进模式。
     */
    toggleSpatial () {
      if (!this.spatialConfig) {
        this.$screenToast.info('空间查询未配置数据源，请在 GIS 功能配置「查询统计 → 空间查询」里配置后使用')
        return
      }
      const engine = this.$refs.spatialEngine
      if (this.activeTool === 'spatial') {
        // 再点一次 = 关闭弹窗（引擎走 cancelChecked，总线发 false，监听里同步状态）
        if (engine) engine.btnClick()
        this.spatialActive = false
        this.activeTool = ''
        return
      }
      this.closeOtherTools('spatial')
      if (!engine) {
        // 配置刚就绪、引擎还没挂载完成的瞬间（正常使用几乎不会遇到）
        this.$screenToast.info('空间查询组件未就绪，请稍后再试')
        return
      }
      // 顺序不能反：先切模式把弹窗挂载出来，再让引擎发「开」事件
      // （与道路定位同一坑：弹窗的 $once 监听挂载后才注册）
      this.activeTool = 'spatial'
      this.$nextTick(() => {
        engine.btnClick()
        this.spatialActive = !!engine.checked
        if (!this.spatialActive && this.activeTool === 'spatial') this.activeTool = ''
      })
    },

    /** 复位空间引擎（四工具互斥用）：btnClick 走 cancelChecked，总线发 false */
    closeSpatialEngine () {
      if (!this.spatialActive || !this.$refs.spatialEngine) return
      try { this.$refs.spatialEngine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
      this.spatialActive = false
      if (this.activeTool === 'spatial') this.activeTool = ''
    },

    /** 空间查询弹窗开关总线事件：弹窗自带关闭钮关闭时同步回卡片状态 */
    handleSpatialPopEvent (payload) {
      this.spatialActive = !!payload
      if (!payload && this.activeTool === 'spatial') this.activeTool = ''
    },

    /** 读取空间查询的功能配置（sysConfig.QueryStatistics → QuerySpatial 项） */
    loadSpatialConfig () {
      const config = this.$store.getters.sysConfig || {}
      const module = config.QueryStatistics
      const item = module && module.children
        ? module.children.find((child) => child.componentname === 'QuerySpatial')
        : null
      this.spatialConfig = item || null
    },

    /**
     * 左面板「属性查询」卡片 → 切换右面板到插件属性查询面板；再点一次退出。
     * 弹窗依赖 configMin（功能配置里的数据源），没配置时只提示不进模式。
     */
    /**
     * 属性查询：恢复插件面板（2026-11-16 回退「与拾取同款」的改动——用户要求
     * 右侧功能区照常出现）。数据类型/图层名称/绘制查询等全部由插件面板自己提供。
     */
    toggleAttr () {
      if (!this.attrConfig) {
        this.$screenToast.info('属性查询未配置数据源，请在 GIS 功能配置「查询统计 → 属性查询」里配置后使用')
        return
      }
      const engine = this.$refs.attrEngine
      if (this.activeTool === 'attr') {
        // 再点一次 = 关闭弹窗（引擎走 cancelChecked，总线发 false，监听里同步状态）
        if (engine) engine.btnClick()
        this.attrActive = false
        this.activeTool = ''
        return
      }
      this.closeOtherTools('attr')
      if (!engine) {
        // 配置刚就绪、引擎还没挂载完成的瞬间（正常使用几乎不会遇到）
        this.$screenToast.info('属性查询组件未就绪，请稍后再试')
        return
      }
      // 顺序不能反：先切模式把弹窗挂载出来，再让引擎发「开」事件
      // （与道路/空间同一坑：弹窗的 $once 监听挂载后才注册）
      this.activeTool = 'attr'
      this.$nextTick(() => {
        engine.btnClick()
        this.attrActive = !!engine.checked
        if (!this.attrActive && this.activeTool === 'attr') this.activeTool = ''
      })
    },

    /** 复位属性引擎（五工具互斥用）：btnClick 走 cancelChecked，总线发 false */
    closeAttrEngine () {
      if (!this.attrActive || !this.$refs.attrEngine) return
      try { this.$refs.attrEngine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
      this.attrActive = false
      if (this.activeTool === 'attr') this.activeTool = ''
    },

    /** 属性查询弹窗开关总线事件：弹窗自带关闭钮关闭时同步回卡片状态 */
    handleAttrPopEvent (payload) {
      this.attrActive = !!payload
      if (!payload && this.activeTool === 'attr') this.activeTool = ''
    },

    /** 读取属性查询的功能配置（sysConfig.QueryStatistics → QueryAttribute 项） */
    loadAttrConfig () {
      const config = this.$store.getters.sysConfig || {}
      const module = config.QueryStatistics
      const item = module && module.children
        ? module.children.find((child) => child.componentname === 'QueryAttribute')
        : null
      this.attrConfig = item || null
    },

    /**
     * 左面板「综合查询」卡片 → 切换右面板到插件综合查询面板；再点一次退出。
     * 弹窗依赖 configMin（功能配置里的数据源），没配置时只提示不进模式。
     */
    toggleComp () {
      if (!this.compConfig) {
        this.$screenToast.info('综合查询未配置数据源，请在 GIS 功能配置「查询统计 → 综合查询」里配置后使用')
        return
      }
      const engine = this.$refs.compEngine
      if (this.activeTool === 'comp') {
        // 再点一次 = 关闭弹窗（引擎走 cancelChecked，总线发 false，监听里同步状态）
        if (engine) engine.btnClick()
        this.compActive = false
        this.activeTool = ''
        return
      }
      this.closeOtherTools('comp')
      if (!engine) {
        // 配置刚就绪、引擎还没挂载完成的瞬间（正常使用几乎不会遇到）
        this.$screenToast.info('综合查询组件未就绪，请稍后再试')
        return
      }
      // 顺序不能反：先切模式把弹窗挂载出来，再让引擎发「开」事件
      // （与道路/空间/属性同一坑：弹窗的 $once 监听挂载后才注册）
      this.activeTool = 'comp'
      this.$nextTick(() => {
        engine.btnClick()
        this.compActive = !!engine.checked
        if (!this.compActive && this.activeTool === 'comp') this.activeTool = ''
      })
    },

    /** 复位综合引擎（六工具互斥用）：btnClick 走 cancelChecked，总线发 false */
    closeCompEngine () {
      if (!this.compActive || !this.$refs.compEngine) return
      try { this.$refs.compEngine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
      this.compActive = false
      if (this.activeTool === 'comp') this.activeTool = ''
    },

    /** 综合查询弹窗开关总线事件：弹窗自带关闭钮关闭时同步回卡片状态 */
    handleCompPopEvent (payload) {
      this.compActive = !!payload
      if (!payload && this.activeTool === 'comp') this.activeTool = ''
    },

    /** 读取综合查询的功能配置（sysConfig.QueryStatistics → QueryComprehensive 项） */
    loadCompConfig () {
      const config = this.$store.getters.sysConfig || {}
      const module = config.QueryStatistics
      const item = module && module.children
        ? module.children.find((child) => child.componentname === 'QueryComprehensive')
        : null
      this.compConfig = item || null
    },

    /**
     * 左面板「综合统计」卡片 → 切换右面板到插件综合统计面板；再点一次退出。
     * 弹窗依赖 configMin（功能配置里的数据源），没配置时只提示不进模式。
     */
    toggleStat () {
      if (!this.statConfig) {
        this.$screenToast.info('综合统计未配置数据源，请在 GIS 功能配置「查询统计 → 综合统计」里配置后使用')
        return
      }
      const engine = this.$refs.statEngine
      if (this.activeTool === 'stat') {
        // 再点一次 = 关闭弹窗（引擎走 cancelChecked，总线发 false，监听里同步状态）
        if (engine) engine.btnClick()
        this.statActive = false
        this.activeTool = ''
        return
      }
      this.closeOtherTools('stat')
      if (!engine) {
        // 配置刚就绪、引擎还没挂载完成的瞬间（正常使用几乎不会遇到）
        this.$screenToast.info('综合统计组件未就绪，请稍后再试')
        return
      }
      // 顺序不能反：先切模式把弹窗挂载出来，再让引擎发「开」事件
      // （与道路/空间/属性/综合同一坑：弹窗的 $once 监听挂载后才注册）
      this.activeTool = 'stat'
      this.$nextTick(() => {
        engine.btnClick()
        this.statActive = !!engine.checked
        if (!this.statActive && this.activeTool === 'stat') this.activeTool = ''
      })
    },

    /** 复位综合统计引擎（七工具互斥用）：btnClick 走 cancelChecked，总线发 false */
    closeStatEngine () {
      if (!this.statActive || !this.$refs.statEngine) return
      try { this.$refs.statEngine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
      this.statActive = false
      if (this.activeTool === 'stat') this.activeTool = ''
    },

    /** 综合统计弹窗开关总线事件：弹窗自带关闭钮关闭时同步回卡片状态 */
    handleStatPopEvent (payload) {
      this.statActive = !!payload
      if (!payload && this.activeTool === 'stat') this.activeTool = ''
    },

    /** 读取综合统计的功能配置（sysConfig.QueryStatistics → QueryStatistic 项） */
    loadStatConfig () {
      const config = this.$store.getters.sysConfig || {}
      const module = config.QueryStatistics
      const item = module && module.children
        ? module.children.find((child) => child.componentname === 'QueryStatistic')
        : null
      this.statConfig = item || null
    },

    /**
     * 工具卡片点击分发：已接入的按 key 走各自的 toggle。
     * ⚠ 卡片 key 与模式 key 不同名（卡片 locateName/locateRoad/querySpatial/
     *   queryAttr/queryCombined/statistics ↔ 模式 place/road/spatial/attr/
     *   comp/stat），先查 MODE_KEY_MAP 换算；其余（量测/书签/动画导航/
     *   图层管理/高程/地下/地形透明/高清出图）与卡片 key 同名，直接走注册表。
     */
    toggleToolByKey (key) {
      const MODE_KEY_MAP = {
        locateName: 'place',
        locateRoad: 'road',
        querySpatial: 'spatial',
        queryAttr: 'attr',
        queryCombined: 'comp',
        statistics: 'stat'
      }
      if (MODE_KEY_MAP[key]) key = MODE_KEY_MAP[key]
      if (key === 'pick') return this.togglePick()
      if (key === 'place') return this.togglePlace()
      if (key === 'road') return this.toggleRoad()
      if (key === 'spatial') return this.toggleSpatial()
      if (key === 'attr') return this.toggleAttr()
      if (key === 'comp') return this.toggleComp()
      if (key === 'stat') return this.toggleStat()
      if (key === 'hdExport') return this.toggleHdExport()
      if (key === 'underground') return this.toggleUnderground()
      if (key === 'terrainHeight') return this.toggleHeight()
      const def = PLUGIN_TOOLS.find((tool) => tool.key === key)
      if (def) return this.togglePluginTool(def)
    },

    /**
     * 开启地下模式：纯 Cesium 场景开关（插件里没有对应组件）。
     * 开：scene.undergroundMode = true + 允许相机进入地表以下，地表不做任何改动；
     * 关：全部还原。第二次点击卡片即关闭。
     * ⚠ 不隐藏地表（globe.show = false）——那样场景里的模型会一起消失；
     *   也不把地表改半透明（globe.globeAlpha），地表保持原样。
     * 开关状态随共享 viewer 保存，切模块回来后仍能关闭之前开启的模式。
     */
    toggleUnderground () {
      const viewer = window.viewer
      if (!viewer || !viewer.scene) {
        this.$screenToast.info('地图未就绪，开启地下模式暂不可用')
        return
      }
      const scene = viewer.scene
      this.closeOtherTools('underground')
      const on = !this.undergroundOn
      this.undergroundOn = on
      viewer.__mapUndergroundOn = on
      scene.undergroundMode = on
      // 允许相机缩放到地表以下（还原时收回）
      const controller = scene.screenSpaceCameraController
      if (on) viewer.__mapMinimumZoomDistance = controller.minimumZoomDistance
      controller.minimumZoomDistance = on ? -1000 : (viewer.__mapMinimumZoomDistance === undefined ? 0 : viewer.__mapMinimumZoomDistance)
      this.activeTool = 'underground'
    },

    /**
     * 开启高程：给场景里所有已加载的 S3M 数据源图层设置 DEM 可用
     * （语义对照旧系统 common.js 的 openHeight/closeHeight：
     *   featureLayer.setDemAvailable(true/false)，让图层几何按地形起伏显示）。
     * 开关状态以 heightOn 数据字段驱动（不回读图层属性）。
     */
    toggleHeight () {
      const viewer = window.viewer
      if (!viewer || !viewer.scene) {
        this.$screenToast.info('地图未就绪，开启高程暂不可用')
        return
      }
      const queue = (viewer.scene._layers && viewer.scene._layers._layerQueue) || []
      if (!queue.length && !this.heightOn) {
        this.$screenToast.info('当前场景没有已加载的图层，开启高程前请先加载图层')
        return
      }
      this.closeOtherTools('terrainHeight')
      this.heightOn = !this.heightOn
      viewer.__mapHeightOn = this.heightOn
      queue.forEach((layer) => {
        try {
          if (typeof layer.setDemAvailable === 'function') {
            layer.setDemAvailable(this.heightOn)
          } else if ('demAvailable' in layer) {
            layer.demAvailable = this.heightOn
          }
        } catch (error) { /* 单个图层设置失败不影响其它图层 */ }
      })
      this.activeTool = 'terrainHeight'
    },

    /** v-for 里的 ref 是数组，统一在这里取引擎实例 */
    getEngine (key) {
      const ref = this.$refs['engine-' + key]
      return Array.isArray(ref) ? ref[0] : ref
    },

    /**
     * 通用插件工具开关（注册表里除查询类外的工具）：
     * 开关型（量测等）btnClick 直接在地图上生效；弹窗型先挂弹窗再发开事件。
     */
    togglePluginTool (def) {
      const engine = this.getEngine(def.key)
      if (this.activeTool === def.key) {
        // 再点一次 = 复位（弹窗型走 cancelChecked，总线发 false，监听里同步状态）
        try { if (engine) engine.btnClick() } catch (error) { /* 复位失败由总线监听兜底 */ }
        this.activeTool = ''
        return
      }
      this.closeOtherTools(def.key)
      if (!engine) {
        this.$screenToast.info(def.title + '组件未就绪，请稍后再试')
        return
      }
      if (def.pop) {
        // 顺序不能反：先挂弹窗，再让引擎发「开」事件（$once 监听挂载后才注册）
        this.activeTool = def.key
        this.$nextTick(() => {
          try {
            engine.btnClick()
          } catch (error) {
            this.activeTool = ''
            this.$screenToast.info('地图未就绪，' + def.title + '暂不可用')
            return
          }
          this.ensurePopVisible()
        })
        return
      }
      // 开关型：直接在地图上生效（需要真实地图）
      try {
        engine.btnClick()
        this.activeTool = def.key
      } catch (error) {
        try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 引擎复位失败不必再处理 */ }
        this.activeTool = ''
        this.$screenToast.info('地图未就绪，' + def.title + '暂不可用')
      }
    },

    /** 高清出图：无按钮引擎，直接驱动总线事件开关场景出图弹窗 */
    toggleHdExport () {
      if (this.activeTool === 'hdExport') {
        // 再点一次 = 关闭
        this.$bus.$emit('showScenePlottingPop', false)
        this.activeTool = ''
        return
      }
      this.closeOtherTools('hdExport')
      this.activeTool = 'hdExport'
      this.$nextTick(() => {
        // 顺序同其它弹窗：先挂弹窗（$once 监听注册），再发「开」事件
        this.$bus.$emit('showScenePlottingPop', true)
      })
    },

    /** 插件弹窗开关总线事件（数据驱动）：弹窗自带关闭钮关闭时同步回卡片状态 */
    handlePluginPopEvent (key, payload) {
      if (!payload && this.activeTool === key) this.activeTool = ''
    },

    /**
     * 弹窗可见性兜底：有的引擎（如图层管理）不发任何开关事件，弹窗自己的
     * isShow 会一直是 false（内容 v-show 隐藏）。挂载后检查一次，
     * 没显示就直呼它的 showPop。事件驱动型的弹窗此刻已 isShow=true，跳过。
     */
    ensurePopVisible () {
      const ref = this.$refs.activePopRef
      const popVm = Array.isArray(ref) ? ref[0] : ref
      if (popVm && popVm.isShow === false && typeof popVm.showPop === 'function') {
        popVm.showPop()
      }
    },

    /** 高清出图：插件里没有对应组件，明确告知而不是静默无反应 */
    handleHdExport () {
      this.$screenToast.info('高清出图暂未接入，插件中无对应组件')
    },

    /**
     * 总线结果（插件原有拾取）→ 右面板字段表；false / 空数组 = 未拾中 → 空态。
     * ★ payload 为 false / 空数组 = 退出拾取或未拾中（点在空白处）：
     *   此时连图层名一起清空，否则「当前图层」会停留在上一个要素的图层上，
     *   与空表并列出现时像是「属性没读出来」（P2-02）。不再回退任何演示数据。
     * ★ 同时记录本次 payload：pickMvtFeature 的混合拾取靠它判定「插件是否处理了
     *   这次点击」（插件每次点击都会发：非空 rows = 拾中原有要素；false/空 = 没拾中，
     *   这时才轮到 MVT pickFeatures 补充）。
     */
    handlePickResult (payload) {
      this._lastPluginPickPayload = payload
      const rows = Array.isArray(payload) ? payload : []
      // ★ 插件的拾取是异步的（identify 回包后才发本事件），对同一次点击它和切片拾取
      //   的结果谁先谁后不确定。规则：本次点击切片拾取**已经命中并显示**了结果，
      //   插件晚到的结果不采纳（否则面板会换成另一个要素）；切片没命中时插件结果照常显示
      //   （粉色点等插件图层的要素就是走这里），并记下是哪次点击命中的，
      //   让切片那条线在「没拾到」时不再清空面板（否则一闪而过）。
      if (this._pickMvtHit) return
      this.pickRows = rows.length ? rows : null
      if (rows.length) {
        this._pickPluginHitId = this._pickRequestSequence
        // identify 命中：用请求发出时记下的图层名补「当前图层」（见 installIdentifyToleranceHook）
        const pending = this._pluginPickLayer
        if (!this.pickLayer && pending && pending.seq === this._pickRequestSequence) this.pickLayer = pending.name
      } else {
        this.pickLayer = ''
        this._pluginPickLayer = null
      }
    },

    /**
     * 清空拾取结果与图层名（P2-02 的统一收口）。
     * 调用点：退出拾取 / 切走工具（activeTool watcher）/ 切模块（deactivated、
     * beforeDestroy）。拾取面板是默认回退分支，不清就会把上一次的数据当成当前属性。
     */
    resetPickResult () {
      this.pickRows = null
      this.pickLayer = ''
      this._pickMvtHit = false
      this._pickPluginHitId = 0
      this._pluginPickLayer = null
    },

    /**
     * 图层名探测：在插件自己的 LEFT_CLICK 处理器**之后**再挂一个
     * （子组件 mounted 早于本组件，插件的处理器先注册），从 pick 结果里
     * 尽力读图层名。
     * ★ 取不到时**不动** pickLayer：同一次拾取里可能连来好几个事件，
     *   这里抹掉反而会把已取到的名字冲没；清空统一交给 handlePickResult
     *   （未拾中）与 resetPickResult（退出工具 / 切模块）。
     * 命中空白处（含 MVT 影像层没拾到要素）时也不改状态，不干扰插件的拾取流程。
     */
    setupLayerNameProbe () {
      if (!window.Cesium || !window.viewer || this._layerProbeHandler) return !!this._layerProbeHandler
      try {
        const Cesium = window.Cesium
        this._layerProbeHandler = new Cesium.ScreenSpaceEventHandler(window.viewer.scene.canvas)
        this._layerProbeHandler.setInputAction((movement) => {
          try {
            if (this.pickActive) {
              const requestId = ++this._pickRequestSequence
              this._pickMvtHit = false
              this._pluginPickLayer = null
              this.clearPickHighlight()
              // ★ 插件引擎的 LEFT_CLICK 先执行，但它的结果是异步回包后才发总线的，
              //   此刻读到的 _lastPluginPickPayload 是**上一次**点击的，不能拿来当
              //   「本次已拾中」的依据（否则上一次拾中会让这一次的切片拾取被跳过）。
              //   本次点击是否命中三维要素，以 scene.pick 为准；插件若真的拾中了，
              //   它的 rows 稍后经 handlePickResult 进面板。
              let hit3d = null
              try { hit3d = window.viewer.scene.pick(movement.position) } catch (error) { hit3d = null }
              const src3d = (hit3d && (hit3d.id || hit3d)) || null
              if (src3d) {
                // 原有拾取命中：补图层名（插件 payload 不带图层名，尽力取）
                try {
                  const primitive = (hit3d && hit3d.primitive) || hit3d || null
                  const name = (src3d && src3d.name) || (primitive && (primitive.name || primitive.path)) || ''
                  if (name) this.pickLayer = String(name)
                } catch (ignored) { /* 图层名取不到就保留原值 */ }
                return
              }
              this.pickRows = null
              this.pickLayer = ''
              const viewer = window.viewer
              const globe = viewer.scene.globe.ellipsoid
              const cartesian = viewer.camera.pickEllipsoid(movement.position, globe)
              if (!cartesian) {
                // 点到天空/视境外 → 同样按「没拾到」静默处理
                this.pickLayer = ''
                this.pickRows = null
                return
              }
              const cartographic = globe.cartesianToCartographic(cartesian)
              this.pickMvtFeature(cartographic, movement.position, requestId)
              return
            }
            const picked = window.viewer.scene.pick(movement.position)
            if (!picked) return
            const entity = picked.id
            const primitive = picked.primitive || picked
            const name = (entity && entity.name) || primitive.name || primitive.path
            if (name) this.pickLayer = String(name)
          } catch (error) { /* 图层名取不到就保留上一次的值，清空由 resetPickResult 负责 */ }
        }, Cesium.ScreenSpaceEventType.LEFT_CLICK)
      } catch (error) {
        this._layerProbeHandler = null
      }
      return !!this._layerProbeHandler
    },

    async pickMvtFeature (cartographic, screenPosition, requestId) {
      const viewer = window.viewer
      const longitude = cartographic.longitude
      const latitude = cartographic.latitude
      try {
        const hit2 = viewer.camera.pickEllipsoid(new window.Cesium.Cartesian2(screenPosition.x + 100, screenPosition.y), viewer.scene.globe.ellipsoid)
        let level = 16
        if (hit2) {
          const cartographic2 = viewer.scene.globe.ellipsoid.cartesianToCartographic(hit2)
          const degreesPerPixel = Math.abs(cartographic2.longitude - longitude) * 180 / Math.PI / 100
          if (degreesPerPixel > 0) level = Math.max(0, Math.min(22, Math.round(Math.log2(360 / (degreesPerPixel * 256)))))
        }
        for (let i = viewer.imageryLayers.length - 1; i >= 0; i--) {
          const layer = viewer.imageryLayers.get(i)
          const provider = layer && layer._imageryProvider
          if (!layer || !layer.show || layer.alpha === 0 || !layer._mvtResourceId || !provider ||
              typeof provider.pickFeatures !== 'function' || !provider.tilingScheme) continue
          const maximumLevel = Number.isFinite(Number(provider.maximumLevel)) ? Number(provider.maximumLevel) : 22
          const pickLevel = Math.min(level, maximumLevel)
          const tile = provider.tilingScheme.positionToTileXY(cartographic, pickLevel)
          if (!tile) continue
          const features = await provider.pickFeatures(tile.x, tile.y, pickLevel, longitude, latitude)
          if (requestId !== this._pickRequestSequence) return
          if (!features || !features.length) continue
          const feature = features[0]
          let layerName = feature.layerName || ''
          if (!layerName) {
            try {
              let el = document.querySelector('.layertree-pop')
              while (el && !el.__vue__) el = el.parentElement
              const vm = el && el.__vue__
              if (vm) {
                const walk = nodes => (nodes || []).forEach(node => {
                  if (String(node.oldid || node.id) === String(layer._mvtResourceId)) layerName = String(node.name || '')
                  walk(node.children)
                })
                walk(vm.treeData)
              }
            } catch (error) { /* 图层树不可达时保留服务返回的名称 */ }
          }
          // 切片命中：标记后插件晚到的结果不再覆盖本次（见 handlePickResult）
          this._pickMvtHit = true
          // ★ 图层名不在这里先显示：业务库回查若未命中面板会整体清空，先显示再清
          //   就是用户看到的「一闪而过」；统一在回查结束后一起显示（见 loadBusinessContent）。
          this.pickRows = []
          this.drawPickHighlight(feature.geojson)
          // ★ 业务库内容：按唯一键（宗地编号/项目名称）回查业务记录，
          //   查到后把字段表替换为业务字段（中文标签）。
          //   requestId 竞态校验：连续拾取时旧查询的返回作废。
          // ★ 唯一键不区分大小写匹配（shp 追加导入的列名可能是大写 CRZDBH）；
          //   字段名唯一来源 sliceInfo.SLICE_UNIQUE_FIELDS（勿手抄拼写）。
          const fd = feature.data || {}
          const keyOf = name => Object.keys(fd).find(k => k.toLowerCase() === String(name).toLowerCase())
          const crzdbhKey = keyOf(SLICE_UNIQUE_FIELDS.land)
          const facKey = keyOf(SLICE_UNIQUE_FIELDS.facility)
          // ★ 模块类型按要素自带的唯一值字段判定，不按图层名猜：大屏图层树里的名称
          //   是用户起的别名（如「经营性用地1125」不含「地块」），按名称猜会把地块
          //   拿去配套项目名称里查，必然查不到。
          const crzdbh = crzdbhKey ? String(fd[crzdbhKey] || '').trim() : ''
          const facilityName = facKey ? String(fd[facKey] || '').trim() : ''
          if (crzdbh) {
            this.loadBusinessContent('land', crzdbh, requestId, layerName)
          } else if (facilityName) {
            this.loadBusinessContent('facility', facilityName, requestId, layerName)
          } else {
            // 唯一键缺失 → 面板完全空白（用户规则：没拾取到就什么都不显示）
            this.pickRows = []
            this.pickLayer = ''
          }
          return
        }
        if (requestId !== this._pickRequestSequence) return
        // 3D 对象已在 probe 里拦截走插件原有拾取；到这里 = 纯影像区域
        // 且 MVT 也没拾中 → 真没有可拾取的内容。
        // ★ 插件（identify）在这次点击里已经拾中了别的图层要素（如粉色点）→ 保留它的结果
        if (this._pickPluginHitId === requestId) return
        // ★ 用户规则：拾取不到就静默保持空面板，不弹提示（避免让人以为报错）
        this.pickLayer = ''
        this.pickRows = []
      } catch (error) {
        if (requestId !== this._pickRequestSequence) return
        if (this._pickPluginHitId === requestId) return
        this.pickRows = []
        this.$message.error((error && error.message) || '拾取要素失败，请检查 MVT 服务')
      }
    },

    /**
     * 业务库内容加载：按唯一键（宗地编号 / 项目名称）回查业务记录，
     * 查到后把右面板字段表替换为**业务字段**（中文标签）。
     * ★ 用户规则：MVT 图层拾取只显示业务表内容。业务库未命中 / 查询失败 →
     *   面板保持空白，不回退切片属性（切片属性是 shp 的内部字段，不是给用户看的内容）。
     * ★ requestId 竞态校验：连续拾取时，旧拾取触发的业务查询返回作废
     *   （面板只显示最新一次拾取的内容）。
     * @param {string} sourceType 'land' / 'facility'
     * @param {string} uniqueKey  唯一键值（宗地编号 / 项目名称）
     * @param {number} requestId  触发本次查询的拾取序号
     * @param {string} layerName  图层名（命中后显示）
     */
    loadBusinessContent (sourceType, uniqueKey, requestId, layerName) {
      const isLand = sourceType === 'land'
      const req = isLand
        ? queryLandAdminPage({ pageNo: 1, pageSize: 20, crzdbh: uniqueKey })
        : queryFacilityAdminPage({ pageNo: 1, pageSize: 1, srr: uniqueKey, srrMode: 'fold' })
      req.then((res) => {
        if (requestId !== this._pickRequestSequence) return
        const records = (res && res.success && res.result && res.result.records) || []
        // 宗地编号是模糊匹配：津X（挂）2019-023 也会查出 2019-023A，取与切片编号最贴近的一条
        const record = isLand ? this.bestLandRecord(records, uniqueKey) : records[0]
        if (!record) {
          // 业务库无对应记录 → 面板完全空白（连当前图层名也清掉）
          this.pickRows = []
          this.pickLayer = ''
          return
        }
        // ★ 全字段展示：业务记录的全部列（排除 ID/系统/图形大列），空值也显示字段名
        //   ——每条记录字段数一致，不再「有的多有的少」；
        //   标签映射有中文名用中文名，没有的如实显示列名
        const rows = []
        Object.keys(record).forEach(key => {
          if (BUSINESS_EXCLUDED_NORM.has(normKey(key))) return
          rows.push({ name: this.pickFieldLabel(key, isLand), value: String(record[key] == null ? '' : record[key]) })
        })
        this.pickRows = rows
        // 命中后才显示图层名（与上面 pickMvtFeature 里的「不先显示」对应，避免闪一下）
        if (layerName) this.pickLayer = String(layerName)
      }).catch(() => {
        // 业务查询失败（网络/权限）→ 面板完全空白
        if (requestId !== this._pickRequestSequence) return
        this.pickRows = []
        this.pickLayer = ''
      })
    },

    /**
     * 模糊查出的多条宗地里取与切片编号对应的那条。
     * 业务表的编号多带一个「号」字（津X（挂）2019-023号），比较时两边都去掉「号」和空白。
     * 完全相等优先；都不相等（理论上不会）取编号最短的一条。
     */
    bestLandRecord (records, uniqueKey) {
      const normalize = value => String(value == null ? '' : value).replace(/[\s号]/g, '').toUpperCase()
      const target = normalize(uniqueKey)
      const exact = records.find(record => normalize(record[SLICE_UNIQUE_FIELDS.land]) === target)
      if (exact) return exact
      return records.slice().sort((a, b) =>
        String(a[SLICE_UNIQUE_FIELDS.land] || '').length - String(b[SLICE_UNIQUE_FIELDS.land] || '').length)[0]
    },

    /**
     * 拾取面板字段标签：映射有中文名用中文名，没有的如实显示列名。
     * ★ 归一化兜底查找（小写、去下划线）：业务 JSON 键是实体属性名
     *   （下划线列会变驼峰，如 shapeLe），与映射键（shape_le）拼写体系不同。
     */
    /**
     * 拾取面板字段标签：映射有中文名用中文名，没有的如实显示列名。
     * ★ 归一化兜底查找（小写、去下划线）：业务 JSON 键是实体属性名
     *   （下划线列会变驼峰，如 shapeLe），与映射键（shape_le）拼写体系不同。
     * ★ isLand 传 'auto' 时先查地块字典再查配套字典（原有图层兜底拾取用，
     *   图层类型未知）。
     */
    pickFieldLabel (key, isLand) {
      const tryMap = map => {
        if (map[key]) return map[key]
        const norm = normKey(key)
        for (const k in map) {
          if (normKey(k) === norm) return map[k]
        }
        return null
      }
      if (isLand === 'auto') return tryMap(LAND_FIELD_LABELS) || tryMap(FACILITY_FIELD_LABELS) || key
      return tryMap(isLand ? LAND_FIELD_LABELS : FACILITY_FIELD_LABELS) || key
    },

    startLayerProbeWhenReady () {
      this.stopLayerProbe()
      let tries = 0
      this._layerProbeTimer = setInterval(() => {
        if (this.setupLayerNameProbe() || ++tries > 20) this.stopLayerProbe()
      }, 500)
    },

    stopLayerProbe () {
      if (this._layerProbeTimer) {
        clearInterval(this._layerProbeTimer)
        this._layerProbeTimer = null
      }
    },

    /**
     * 对完整 Polygon/MultiPolygon 源几何逐面创建高亮，保留每面的内洞。
     * @param {string} geojson 拾中要素的 WGS84 GeoJSON 几何
     */
    drawPickHighlight (geojson) {
      const Cesium = window.Cesium
      const viewer = window.viewer
      if (!Cesium || !viewer || !geojson) return
      this.clearPickHighlight()
      let geometry = null
      try { geometry = JSON.parse(geojson) } catch (error) { return }
      if (!geometry || !Array.isArray(geometry.coordinates)) return
      this._pickHighlightEntities = []
      // 点要素（配套项目等）：青色圆点 + 白边
      if (geometry.type === 'Point' || geometry.type === 'MultiPoint') {
        const points = geometry.type === 'Point' ? [geometry.coordinates] : geometry.coordinates
        points.forEach(c => this._pickHighlightEntities.push(viewer.entities.add({
          position: Cesium.Cartesian3.fromDegrees(c[0], c[1], 0),
          point: {
            pixelSize: 14,
            color: Cesium.Color.AQUA,
            outlineColor: Cesium.Color.WHITE,
            outlineWidth: 2,
            heightReference: Cesium.HeightReference.CLAMP_TO_GROUND,
            disableDepthTestDistance: Number.POSITIVE_INFINITY
          }
        })))
        return
      }
      // 线要素：青色描边
      if (geometry.type === 'LineString' || geometry.type === 'MultiLineString') {
        const lines = geometry.type === 'LineString' ? [geometry.coordinates] : geometry.coordinates
        lines.forEach(line => this._pickHighlightEntities.push(viewer.entities.add({
          polyline: {
            positions: line.map(c => Cesium.Cartesian3.fromDegrees(c[0], c[1], 0)),
            width: 4,
            material: Cesium.Color.AQUA,
            clampToGround: true
          }
        })))
        return
      }
      const polygons = geometry.type === 'Polygon' ? [geometry.coordinates]
        : geometry.type === 'MultiPolygon' ? geometry.coordinates : []
      if (!polygons.length) return
      const toPositions = ring => ring.map(c => Cesium.Cartesian3.fromDegrees(c[0], c[1], 0))
      polygons.forEach(rings => {
        const validRings = rings.filter(ring => Array.isArray(ring) && ring.length >= 4)
        if (!validRings.length) return
        const hierarchy = new Cesium.PolygonHierarchy(
          toPositions(validRings[0]),
          validRings.slice(1).map(hole => new Cesium.PolygonHierarchy(toPositions(hole)))
        )
        this._pickHighlightEntities.push(viewer.entities.add({
          polygon: {
            hierarchy: hierarchy,
            material: Cesium.Color.AQUA.withAlpha(0.35),
            perPositionHeight: false,
            clampToGround: true,
            clampToS3M: true
          }
        }))
        validRings.forEach(ring => {
          const positions = toPositions(ring)
          this._pickHighlightEntities.push(viewer.entities.add({
            polyline: {
              positions: positions.concat([positions[0]]),
              width: 3,
              material: Cesium.Color.AQUA.withAlpha(0.9),
              clampToGround: true
            }
          }))
        })
      })
    },

    /** 清掉拾取高亮（幂等） */
    clearPickHighlight () {
      if (this._pickHighlightEntities && this._pickHighlightEntities.length && window.viewer) {
        this._pickHighlightEntities.forEach(entity => window.viewer.entities.remove(entity))
      }
      this._pickHighlightEntities = []
    },

    removeLayerNameHandler () {
      if (this._layerProbeHandler) {
        try { this._layerProbeHandler.destroy() } catch (error) { /* 已销毁则忽略 */ }
        this._layerProbeHandler = null
      }
    }
  }
}
</script>

<style scoped lang="less">
.map-screen {
  position: absolute;
  inset: 0;
  // 整页容器不拦截鼠标：地图必须保持可交互，各面板自己 stage-hit
  pointer-events: none;

  /* ---------------- 左右面板的定位根（折叠 = 整块滑出屏幕） ----------------
   * 包装铺满画布，内部保持设计稿绝对坐标不变（改前面板直接挂在 .map-screen 上，
   * 两者的定位基准都是整块画布，所以坐标一个都不用改）。
   * ★ 铺满画布的容器层必须 pointer-events: none（AGENTS §3.6 第 4 条）：
   *   开了 auto 就是「看得见地图却点不到、拖不动」；交互由面板自身与拖动条的
   *   .stage-hit 重新打开。位移过渡与面板折叠共用同一个 320ms 缓动。
   */
  &__left,
  &__right {
    position: absolute;
    inset: 0;
    pointer-events: none;
    transition: transform var(--screen-duration-slow) var(--screen-ease);
  }

  /* 左面板拖动条：贴面板内侧竖边（条宽 12，故 -6 居中在边界上） */
  &__left-resizer {
    position: absolute;
    top: 149px;
    bottom: 50px;
    left: calc(30px + var(--panel-left-w, 400px) - 6px);
  }

  /* 右面板拖动条：贴面板内侧竖边（右面板在右侧，条贴它的左边缘） */
  &__right-resizer {
    position: absolute;
    top: 149px;
    bottom: 50px;
    right: calc(30px + var(--panel-right-w, 400px) - 6px);
  }

  /* ---------------- 插件弹窗外壳统一适配（道路 + 空间共用 .pop 外壳） ----------------
   * 插件弹窗（QueryRoadPop/QuerySpatialPop）内部都套了一层老工作台的
   * .pop.pop-left 外壳：自带深绿渐变底、青色内辉光、旧式标题栏（">> 标题" + X），
   * 浮成一张 300px 宽的小卡片，和新右面板完全不搭。
   * 这里统一改成：外壳铺满面板框、去掉自带底色和辉光、隐藏旧标题
   * （画布层已有「道路定位 / 空间查询」标题），关闭钮挪到面板右上角保留可用。
   */
  &__road-host /deep/ .road-pop .pop,
  &__spatial-host /deep/ .spatial-pop .pop {
    position: absolute;
    top: 0;
    left: 0;
    right: 0;
    bottom: 0;
    width: 100% !important;
    height: 100% !important;
    background: transparent !important;
    box-shadow: none !important;
    border: none !important;
  }

  // 道路弹窗的根元素自身就是 .pop.road-pop（旧青色辉光挂在根上），一并压掉；
  // 内容区已改为内部列表滚动，根上不再开滚动条（否则和外层列表出双滚动条）
  &__road-host /deep/ .road-pop {
    background: transparent !important;
    box-shadow: none !important;
    overflow: hidden !important;
  }

  // 旧标题栏压成零高（不是 display:none——关闭钮是它的子元素，
  // 隐藏整个 header 会把右上角的关闭钮一起藏掉；关闭钮自身是
  // 绝对定位、相对弹窗根定位，压缩 header 不影响它的位置）
  &__road-host /deep/ .pop-header,
  &__spatial-host /deep/ .pop-header {
    height: 0 !important;
    overflow: visible;
    background: transparent !important;
  }

  // 旧标题（logo 图 + 文字）与画布层标题重复，隐藏
  &__road-host /deep/ .pop-title,
  &__spatial-host /deep/ .pop-title {
    display: none !important;
  }

  // 关闭钮保留：贴面板右上角（点它经总线同步回卡片状态）
  &__road-host /deep/ .pop-close,
  &__spatial-host /deep/ .pop-close {
    position: absolute !important;
    top: 6px !important;
    right: 6px !important;
    z-index: 5;
  }

  &__road-host /deep/ .pop-body,
  &__spatial-host /deep/ .pop-body {
    width: 100% !important;
    padding: 6px 10px !important;
  }

  /* 结果区拉满面板剩余高度：
   * 插件原样式把 .pop-body 写死 min-height:354px、结果列表写死 height:500px，
   * 搜索结果一多只能在 500px 的小框里滚，面板下半截全空着。
   * 这里把 body 和页签内容改成纵向 flex，列表 flex:1 吃满剩余高度。 */
  &__road-host /deep/ .pop-body {
    height: 100% !important;
    min-height: 0 !important;
    display: flex !important;
    flex-direction: column;
    overflow-y: hidden !important;
  }

  &__road-host /deep/ .pop-body .ant-tabs {
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
  }

  &__road-host /deep/ .ant-tabs-content {
    flex: 1;
    min-height: 0;
    height: auto !important;
    // ⚠ 不能给内容区加 overflow:hidden：组件库的页签是横向滑动式的
    // （内容区 display:flex + margin-left 负值，内容区本身只有一页宽），
    // 选中第二个页签时它的内容正好落在内容区边框之外，裁切会把
    // 「交叉道路」整个裁掉（实测：内容区 x=935~1250，选中页签 x=1251 起）。
    // 裁切交给外层 .ant-tabs（组件库自带 overflow:hidden）。
    overflow: visible !important;
  }

  // ⚠ 只能给「选中」的页签 100% 高：组件库把未选中的页签隐藏成 height:0，
  // 这条选择器如果带上未选中页签，优先级更高，会把 height:0 盖掉——
  // 未选中页签就会继续占满高度，把选中的页签顶到面板下方、被 overflow 裁掉
  // （表现为切到「交叉道路」后整个内容区空白）。
  &__road-host /deep/ .ant-tabs-content .ant-tabs-tabpane-active {
    height: 100%;
  }

  &__road-host /deep/ .road-list {
    height: 100%;
    display: flex;
    flex-direction: column;
  }

  &__road-host /deep/ .road-list .search-list-body {
    flex: 1;
    min-height: 0;
    height: auto !important;
    overflow-y: auto !important;
  }

  /* ---------------- 道路定位（插件弹窗容器） ---------------- */
  &__road-title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__road-title {
    position: absolute;
    // 与「拾取查询 / 地名定位」标题同一位置：文字右缘距右边界 83px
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

  &__road-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;

    // 插件弹窗原是老工作台浮层（自带绝对定位与旧配色），塞进右面板框：
    // 铺满容器、去掉它自己的定位/尺寸，允许滚动（路口页签内容较长）。
    // 插件样式来自 stargis-function.css（.road-pop），必须 !important 压制。
    /deep/ .road-pop {
      position: absolute;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      width: 100% !important;
      height: 100% !important;
      max-height: none !important;
      overflow-y: auto;
      overflow-x: hidden;
      background: transparent;
    }
  }

  /* ---------------- 空间查询（插件弹窗容器） ---------------- */
  &__spatial-title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__spatial-title {
    position: absolute;
    // 与其它右面板标题同一位置：文字右缘距右边界 83px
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

  &__spatial-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;

    // 空间查询弹窗内容多（图层树 + 画笔 + 缓冲 + 结果表 + 图表），
    // 同样铺满右面板框并整体滚动；内部控件密度按实际渲染再微调。
    /deep/ .spatial-pop {
      position: absolute;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      width: 100% !important;
      height: 100% !important;
      max-height: none !important;
      overflow-y: auto;
      overflow-x: hidden;
      background: transparent;

      // 面板内嵌后收窄内边距，给 400px 宽度腾空间
      &.pop,
      .pop-body {
        padding: 8px !important;
      }
    }

    // 内层 .pop.pop-left 旧卡片（300px 宽）铺满面板框、去自带底色
    /deep/ .spatial-pop .pop {
      position: absolute;
      top: 0;
      left: 0;
      width: 100% !important;
      min-height: 100% !important;
      background: transparent !important;
      box-shadow: none !important;
      border: none !important;
    }
  }

  /* ---------------- 属性查询（插件弹窗容器） ---------------- */
  // ⚠ 类名沿用 __attrpanel-*：直译「attr-host」会和「属性查询弹窗」混淆，
  //   也避免与已删除的旧底部属性表条（__attr-*，现由 ScreenBottomDock 接管）撞车
  &__attrpanel-title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__attrpanel-title {
    position: absolute;
    // 与其它右面板标题同一位置：文字右缘距右边界 83px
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

  &__attr-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;

    // 属性查询弹窗（条件面板 + 结果表 + 图表）同样铺满右面板框并整体滚动；
    // 内部控件密度按实际渲染再微调。
    /deep/ .query-attribute {
      position: absolute;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      width: 100% !important;
      height: 100% !important;
      max-height: none !important;
      overflow-y: auto;
      overflow-x: hidden;
      background: transparent;

      .pop-body {
        padding: 8px !important;
      }
    }
  }

  /* 属性弹窗的旧标题栏 / 外壳与道路、空间同一套压制：
   * 内层 .pop.pop-left 旧卡片（300px 宽、自带底色）铺满面板框并去底色，
   * 浅色的 ant 表单控件（条件输入框等）压成暗色主题。 */
  &__attr-host /deep/ .query-attribute .pop {
    position: absolute;
    top: 0;
    left: 0;
    width: 100% !important;
    min-height: 100% !important;
    background: transparent !important;
    box-shadow: none !important;
    border: none !important;
  }

  &__attr-host /deep/ .query-attribute .pop-header {
    height: 0 !important;
    overflow: visible;
    background: transparent !important;
  }

  &__attr-host /deep/ .query-attribute .pop-title {
    display: none !important;
  }

  &__attr-host /deep/ .query-attribute .pop-close {
    position: absolute !important;
    top: 6px !important;
    right: 6px !important;
    z-index: 5;
  }

  &__attr-host /deep/ .query-attribute .pop-body {
    width: 100% !important;
    padding: 6px 10px !important;
  }

  &__attr-host /deep/ .ant-input,
  &__attr-host /deep/ textarea.ant-input,
  &__attr-host /deep/ .ant-select-selection {
    background-color: rgba(0, 0, 0, 0.15) !important;
    color: #ffffff !important;
    border-color: #2c6b8a !important;
  }

  &__attr-host /deep/ .ant-select-arrow,
  &__attr-host /deep/ .ant-input::placeholder {
    color: #4a7396 !important;
  }

  // 多条件组合编辑区（插件自带浅灰底），压成暗色
  &__attr-host /deep/ .query-attribute .all-condition {
    background: rgba(0, 0, 0, 0.2) !important;
    border: 1px solid #2c6b8a !important;
    color: #ffffff;
  }

  /* ---------------- 综合查询（插件弹窗容器） ---------------- */
  &__comp-title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__comp-title {
    position: absolute;
    // 与其它右面板标题同一位置：文字右缘距右边界 83px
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

  &__comp-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;

    // 综合查询弹窗原是老工作台的宽版浮层（左查询面板 + 右结果表并排），
    // 400px 面板里放不下：整体铺满面板框、纵向堆叠（查询面板在上、
    // 结果表在下）、整体滚动。内部控件密度按实际渲染再微调。
    /deep/ .comprehensive-pop {
      position: absolute;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      display: flex !important;
      flex-direction: column !important;
      width: 100% !important;
      height: 100% !important;
      min-height: 0 !important;
      overflow-y: hidden !important;
      overflow-x: hidden !important;
      background: transparent !important;
      box-shadow: none !important;
      border: none !important;

      // 旧浮层的左右并排改纵向堆叠
      .pop-left {
        position: relative !important;
        display: flex !important;
        flex: 1 1 0 !important;
        flex-direction: column !important;
        width: 100% !important;
        height: 100% !important;
        min-width: 0 !important;
        min-height: 0 !important;
        left: auto !important;
        top: auto !important;
        background: transparent !important;
        box-shadow: none !important;
      }

      .info-table {
        position: relative !important;
        width: 100% !important;
        left: auto !important;
        margin-top: 8px;
      }
    }

    // 旧标题栏压成零高（关闭钮绝对定位不受影响）、旧标题隐藏
    /deep/ .comprehensive-pop > .pop-left > .pop-header {
      height: 0 !important;
      overflow: visible;
      background: transparent !important;
    }

    /deep/ .comprehensive-pop > .pop-left > .pop-header .pop-title {
      display: none !important;
    }

    /deep/ .comprehensive-pop > .pop-left > .pop-header .pop-close {
      position: absolute !important;
      top: 6px !important;
      right: 6px !important;
      z-index: 5;
    }

    // 保存与重命名窗有独立标题和表单，避免继承主查询窗的零高标题样式。
    /deep/ .comprehensive-pop .BookAdd {
      position: absolute !important;
      top: 12px !important;
      left: 10px !important;
      right: 10px !important;
      width: auto !important;
      max-height: calc(100% - 24px);
      overflow-y: auto;
      padding: 0 8px 16px;
      box-sizing: border-box;
      background: #072d49 !important;
      border: 1px solid #2c6b8a;
      z-index: 20;
      .pop-header { height: 42px !important; position: relative; }
      .pop-title { display: flex !important; }
      .pop-close { top: 12px !important; right: 4px !important; }
      .row-div { min-height: 40px; }
    }

    /deep/ .comprehensive-pop .pop-body {
      flex: 1 1 auto !important;
      min-height: 0 !important;
      width: 100% !important;
      height: auto !important;
      padding: 6px 10px !important;
      box-sizing: border-box !important;
      overflow-y: auto !important;
    }
  }

  /* ---------------- 综合统计（插件弹窗容器） ---------------- */
  &__stat-title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__stat-title {
    position: absolute;
    // 与其它右面板标题同一位置：文字右缘距右边界 83px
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

  &__stat-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;

    // 综合统计弹窗（图层树 + 空间范围 + 属性条件 + 统计配置 + 图表 + 结果表）
    // 与空间查询同款处理：铺满面板框、整体滚动、去旧底色。
    /deep/ .statistic-pop {
      position: absolute;
      top: 0;
      left: 0;
      right: 0;
      bottom: 0;
      width: 100% !important;
      height: 100% !important;
      overflow-y: auto !important;
      overflow-x: hidden !important;
      background: transparent !important;
      box-shadow: none !important;
      border: none !important;

      // 内层 .pop.pop-left 旧卡片（300px 宽、带青色辉光、左侧缩进）
      // 铺满面板框、去底色辉光，否则表单挤在窄卡里、标签折行
      .pop {
        position: relative !important;
        left: 0 !important;
        width: 100% !important;
        min-height: 100% !important;
        background: transparent !important;
        box-shadow: none !important;
        border: none !important;
      }

      // 插件自带的浅灰条件组合区压成暗色
      .all-condition {
        background: rgba(0, 0, 0, 0.2) !important;
        border: 1px solid #2c6b8a !important;
        color: #ffffff;
      }

      // 表单控件压成暗色主题
      .ant-input,
      textarea.ant-input,
      .ant-select-selection {
        background-color: rgba(0, 0, 0, 0.15) !important;
        color: #ffffff !important;
        border-color: #2c6b8a !important;
      }

      .ant-select-arrow,
      .ant-input::placeholder {
        color: #4a7396 !important;
      }

      // 表单标签不折行（原 300px 卡片里「数据类型:」等会折成两行）
      .layer-info-title,
      .query-type-title {
        white-space: nowrap;
      }
    }

    // 旧标题栏压成零高（关闭钮绝对定位不受影响）、旧标题隐藏
    /deep/ .statistic-pop .pop-header {
      height: 0 !important;
      overflow: visible;
      background: transparent !important;
    }

    /deep/ .statistic-pop .pop-title {
      display: none !important;
    }

    /deep/ .statistic-pop .pop-close {
      position: absolute !important;
      top: 6px !important;
      right: 6px !important;
      z-index: 5;
    }

    /deep/ .statistic-pop .pop-body {
      width: 100% !important;
      padding: 6px 10px !important;
    }
  }

  /* ---------------- 通用插件弹窗宿主（书签/动画导航/图层管理/高程/地下/地形透明） ---------------- */
  &__plugin-title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 标题装饰比面板宽 20（设计稿 400 → 420）；面板可拖宽，跟着走
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__plugin-title {
    position: absolute;
    // 与其它右面板标题同一位置：文字右缘距右边界 83px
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

  &__plugin-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由页面根的 --panel-right-w 下发（可拖动 340~720），不再写死 400
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;

    // 各插件弹窗根类名不一（*.pop 结尾或自定义），统一按「根铺满面板 +
    // 内层 .pop 卡片铺满 + 旧标题栏零高 + 关闭钮右上角」处理
    /deep/ [class*='-pop'],
    /deep/ .placename {
      position: absolute !important;
      top: 0 !important;
      left: 0 !important;
      right: 0 !important;
      bottom: 0 !important;
      width: 100% !important;
      height: 100% !important;
      max-height: none !important;
      overflow-y: auto !important;
      overflow-x: hidden !important;
      background: transparent !important;
      box-shadow: none !important;
      border: none !important;

      .pop {
        position: relative !important;
        left: 0 !important;
        top: 0 !important;
        width: 100% !important;
        min-height: 100% !important;
        background: transparent !important;
        box-shadow: none !important;
        border: none !important;
      }

      .pop-header {
        height: 0 !important;
        overflow: visible;
        background: transparent !important;
      }

      .pop-title {
        display: none !important;
      }

      .pop-close {
        position: absolute !important;
        top: 6px !important;
        right: 6px !important;
        z-index: 5;
      }

      .pop-body {
        width: 100% !important;
        padding: 6px 10px !important;
      }

      // 插件自带的浅灰条件区压成暗色
      .all-condition {
        background: rgba(0, 0, 0, 0.2) !important;
        border: 1px solid #2c6b8a !important;
        color: #ffffff;
      }

      // 表单控件压成暗色主题
      .ant-input,
      textarea.ant-input,
      .ant-select-selection {
        background-color: rgba(0, 0, 0, 0.15) !important;
        color: #ffffff !important;
        border-color: #2c6b8a !important;
      }

      .ant-select-arrow,
      .ant-input::placeholder {
        color: #4a7396 !important;
      }

      .layer-info-title,
      .query-type-title {
        white-space: nowrap;
      }

      // 插件弹窗内文字默认亮色（老主题文字色不定，深底上会不可见）
      color: #cfe8ff;

      .ant-tree,
      .ant-tree .ant-tree-node-content-wrapper {
        color: #82c6ff;
      }

      .ant-list {
        color: #cfe8ff;
      }
    }
  }
}
</style>

<style lang="less">
// ★ 插件结果表停靠（非 scoped：浮窗 DOM 由轮询搬进抽屉根，见 startAttrGridDockWatch）。
//   插件 CSS（.system-theme1 .bottom-table）本来就用 absolute 定位 + bottom:-80px
//   故意下探 + min-height:340px + min-width:calc(100%-400px)——这是它溢出抽屉的根因。
//   做法：保留插件习惯的 absolute 定位模式（内部布局不散架），只覆盖坐标与最小
//   尺寸，再按 antd v1 的真实结构做弹性布局：表体内部滚动、分页条固定贴底。
.screen-bottom-dock .pop.bottom-table.info-table.is-docked {
  position: absolute !important;
  left: 10px !important;
  right: 10px !important;
  top: 36px !important;
  bottom: 6px !important;
  min-width: 0 !important;
  width: auto !important;
  min-height: 0 !important;
  max-height: none !important;
  height: auto !important;
  margin: 0 !important;
  transform: none !important;
  // ★ 只在插件自己显示它（v-show 非 none，由 startAttrGridDockWatch 同步到 .is-open）
  //   时才强制 flex；否则它虽然 display:none 却被这里的 !important 顶成可见，
  //   空的透明层会盖住抽屉里的其它内容（如地名定位的要素属性表）。
  display: none !important;
  &.is-open {
    display: flex !important;
  }
  flex-direction: column !important;
  // auto 兜底：万一分页不在弹层直接子级（flex 贴底失效），滚动条仍能到达
  overflow: auto !important;
  color: #9fd4f5 !important;
}
// 插件自带头部（>> 属性表 / 导出 / 关闭）整个隐藏
.screen-bottom-dock .pop.bottom-table.info-table.is-docked > .bottom-table-title { display: none !important; }
// 表格区域弹性撑满。★ a-table 根元素是 .ant-table-wrapper（弹层直接子级），
//   内里还有 ant-spin-nested-loading / ant-spin-container 两级包裹——
//   弹性链必须从 wrapper 起逐层透传，否则无参照的 flex 链会全部塌成 0 高
//   （v9 只接了 .ant-table 一层，结果表格塌没只剩分页）。
.screen-bottom-dock .pop.bottom-table.info-table.is-docked > .ant-table-wrapper,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-spin-nested-loading,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-spin-container {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  display: flex !important;
  flex-direction: column !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-spin-container > .ant-table {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  display: flex !important;
  flex-direction: column !important;
  background: transparent !important;
  color: inherit !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-content {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  display: flex !important;
  flex-direction: column !important;
  overflow: hidden !important;
  border-color: rgba(64, 158, 210, .35) !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-scroll {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  display: flex !important;
  flex-direction: column !important;
  overflow: hidden !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-header {
  flex: 0 0 auto !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-body {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  max-height: none !important;
  overflow-y: auto !important;
  background: transparent !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-body-outer {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  display: flex !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-body-inner {
  flex: 1 1 0 !important;
  min-height: 0 !important;
  max-height: none !important;
  overflow-y: auto !important;
}
// 分页条（antd 内置 pagination，类名 ant-pagination ant-table-pagination）固定贴底
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-pagination {
  flex: 0 0 auto !important;
  margin: 4px 8px 6px !important;
  background: transparent !important;
  white-space: nowrap !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-options,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-options-quick-jumper {
  display: inline-flex !important;
  align-items: center !important;
  flex: 0 0 auto !important;
  white-space: nowrap !important;
}
// ★ 主题对齐大屏（替代插件老蓝绿 #09636e/#002422）：深蓝表头、青色文字、细分割线
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-thead > tr > th {
  background: rgba(9, 36, 60, .92) !important;
  color: #e6f4ff !important;
  border-bottom: 1px solid rgba(0, 229, 194, .45) !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-tbody > tr > td {
  background: transparent !important;
  color: #9fd4f5 !important;
  border-bottom: 1px solid rgba(64, 158, 210, .18) !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-table-tbody > tr:nth-child(even) > td {
  background: rgba(14, 52, 82, .35) !important;
}
// 分页文字/箭头对齐大屏青色系，选中页强调色
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-item a,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-prev,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-next,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-total-text,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-jump-prev,
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-jump-next {
  color: #82c6ff !important;
}
.screen-bottom-dock .pop.bottom-table.info-table.is-docked .ant-pagination-item-active a {
  color: #00e5c9 !important;
}
// 抽屉折叠时表格跟着藏起来
.screen-bottom-dock.is-collapsed .pop.bottom-table.info-table.is-docked { display: none !important; }
// 表格停靠期间隐藏抽屉的空态占位（标题用抽屉原生标题栏）
.map-query-page-size { display: inline-block; width: 110px; margin-right: 8px; vertical-align: middle; }
.map-screen.is-attr-grid-open .screen-bottom-dock__empty { visibility: hidden; }
</style>
