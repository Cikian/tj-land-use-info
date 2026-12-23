<template>
  <!--
    配套分析管理页
    ==================================================================
    版式与地图管理页同一家族：真实地图保持可见、可交互（容器不开启
    pointer-events、不加 stage-hit，各面板自行开启），画布上叠两块 UI：
      ├─ 左面板  AnalysisToolPanel（工具箱：方案 2.3.1（四）11 项分析工具）
      └─ 底部    「属性表」收起态横条（与首页 / 地图管理同一条底 bar）

    右面板：激活任一工具时显示与地图管理同位的面板壳（标题装饰 + 工具名），
    .analysis-screen__host 是各功能面板的统一接入点。

    三块面板都可调尺寸 + 可折叠（2026-11，与首页 / 地图管理同一套共用件）：
      · 左工具箱 拖动内侧竖条改宽（ScreenResizeBar vertical），屏边把手折叠；
      · 右面板   同上（reverse：往左拖变宽），折叠 = 整块向右滑出屏幕；
      · 底部属性表 ScreenBottomDock：上沿拖动条改高、标题右侧按钮折叠，
                 左右内缩随两侧面板宽度 / 折叠状态联动。
      尺寸与折叠状态存在 src/components/screen/panelLayout.js（localStorage
      持久化，切页 / 刷新后保持），面板宽度以 CSS 变量 --panel-left-w /
      --panel-right-w 下发给整棵子树（含 AnalysisToolPanel 与插件宿主），
      所以这里改宽度只需动根节点的一处 :style。

    已接入功能（模式与地图管理页一致：右面板宿主渲染功能面板）：
      · 管线统计 pipeline —— 引擎 <pipe-statistics> 页面级挂载（查询表单
        在引擎组件内部，用 __engine-host 包裹：闲置藏 / 激活显）；
        五个统计结果弹窗（属性 / 管径 / 材质 / 管径分布 / 埋深分布）在
        __host 内挂载。弹窗是自含组件，内部自行监听以配置键命名的总线事件
        （xzanalyse / gjanalyse / czanalyse / gjfdanalyse / msfdanalyse）
        显隐，宿主只喂 configMin——挂法照抄老工作台 HomePipeBody。
        配置来自中台功能配置 sysConfig['PipeManager']（按 componentname
        摊平），没配置时点卡片只提示不进模式（同地图管理道路定位兜底）。
      · 标注管理 label —— 三枚 road 式引擎隐藏挂载（管线标注 <pipe-mark> /
        坐标标注 <coordinate-label> / 清除标注 <delete-label>，btnClick 进 /
        退），面板里放四枚自绘功能按钮；管线标注 / 坐标标注的表单弹窗
        （PipeMarkPop / CoordinateLabelPop）在 __host 内挂载，由引擎经总线
        拉起。清除标注通过标注对象 windowClose 清理全部标注与渲染监听。
        配置来自 sysConfig['PipeManager'] + sysConfig['Common'] 两个模块
        （坐标标注在 Common 家族），一并摊平。
      · 埋深标注 depthLabel —— **页面自实现**（参照旧系统 soilLabel.js：
        插件这版没打包 DepthLabel 组件，混淆字符串表解码已核实）。进入
        拾取模式后点管线 → 先读 S3M 图层属性里的 QSMS / ZZMS，图层没有内嵌
        属性时按图层树 id 走中台 + JNI 服务查属性行（与管线标注同链路）→
        取折线首末顶点（取不到退化拾取点）画「起点埋深 / 终点埋深」两个
        Cesium 文字标注，实体 id 记入 _depthLabels；「清除标注」按钮先清这批
        自绘标注，再切插件的删除模式删插件标注。
      · 横 / 纵断面 sectionH / sectionV —— 共用 PipeManager 的
        SectionalAnalysis 引擎：卡片弹出插件内嵌模式清单，程序选择对应模式；
        横断面画切线，纵断面点选管线，结果由插件自身生成。
      · 配套估算 estimate —— **页面自实现**（复刻旧版 ptgsAnalysis.html /
        spaceQuery.js 的道路配套费算法）：复用 drawPolygon.js 绘制引擎，沿道路
        画一个闭合范围，所画的每条边当作一条道路（长度 = 边长）列在右面板，
        逐条选等级；按范围识别所在行政区（行政区界图层取自「空间查询」的功能
        配置，查询走地图管理空间查询同一个查询服务），取该区的配套费系数
        （业务库 land_estimate_ptfy，面板可改可存）→ 下限
        Σ(长度×等级单价)×系数×1.1、上限 Σ(长度×55)×系数×1.3（万元），
        算法见 estimateRoadRange。

    已接入（净距 / 覆土 / 流向 / 爆管 / 开挖）：各自的地图引擎与结果弹窗
    由本页按激活工具挂载；结果表按功能停靠到右侧或底部属性表。
    成熟度分析使用本页的图层开关。
  -->
  <div class="analysis-screen" :style="panelStyle" @pointerdown.capture="startSectionResultDrag">
    <!--
      左面板包装：铺满画布、自身不接事件的定位根（内部保持设计稿绝对坐标）。
      折叠 = 整块向左滑出屏幕（位移 = 面板宽 + 屏边 30，随拖宽变化）。
      ★ 铺满画布的容器层必须 pointer-events:none（AGENTS §3.6 第 4 条）：
        透明不等于不接事件，开 auto 会让地图点不到、拖不动；交互由面板
        自身的 .stage-hit 与拖动条的 .stage-hit 重新打开。
    -->
    <div class="analysis-screen__left" :style="leftWrapStyle">
      <analysis-tool-panel :active-tool="activeTool" @toggle-tool="toggleToolByKey" />

      <!-- 左面板拖宽条：贴在面板内侧竖边（折叠时隐藏——滑出屏幕的条没有意义） -->
      <screen-resize-bar
        v-show="!layout.left.collapsed"
        class="analysis-screen__left-resizer stage-hit"
        orientation="vertical"
        :value="layout.left.size"
        :min="layout.left.min"
        :max="layout.left.max"
        aria-label="拖动调整左侧分析工具箱宽度"
        @input="layout.setSize('left', $event)"
      />
    </div>

    <!--
      标注管理的三枚引擎（stargis-function 全局组件，road 式按钮引擎）：
      表单在各自的弹窗组件里（PipeMarkPop / CoordinateLabelPop；清除标注
      无弹窗、直接在地图上点选），因此可以整体 v-show="false" 隐藏。
      btnClick() 进 / 退对应标注模式，checked / cancelChecked() 是状态
      契约；激活前引擎会调 $parent.cancelAll() 做互斥（见本页 cancelAll）。
      没配数据源不挂载（弹窗 created 直读 configMin，缺了会崩）。
    -->
    <pipe-mark
      v-if="pipePopConfig.PipeMark"
      v-show="false"
      ref="pipeMarkEngine"
      :config-min="pipePopConfig.PipeMark"
      aria-hidden="true"
    />
    <coordinate-label
      v-if="pipePopConfig.CoordinateLabel"
      v-show="false"
      ref="coordinateLabelEngine"
      :config-min="pipePopConfig.CoordinateLabel"
      aria-hidden="true"
    />
    <delete-label
      v-if="pipePopConfig.DeleteLabel"
      v-show="false"
      ref="deleteLabelEngine"
      :config-min="pipePopConfig.DeleteLabel"
      aria-hidden="true"
    />
    <!--
      净距分析 = DistanceAnalysis（PipeManager 家族）：road 式引擎 +
      DistanceAnalysisPop 结果弹窗（showDistancePop 总线事件开合），
      拾取两根管线后出净距分析结果。配置键 DistanceAnalysis。
    -->
    <distance-analysis
      v-if="pipePopConfig.DistanceAnalysis"
      v-show="false"
      ref="clearanceEngine"
      :config-min="pipePopConfig.DistanceAnalysis"
      aria-hidden="true"
    />
    <!--
      覆土分析 = CoverageAnalysis（PipeManager 家族）：road 式引擎 +
      CoverageAnalysisPop 结果弹窗（showCoveragePop 总线事件开合），
      拾取管线后出覆土分析结果。配置键 CoverageAnalysis。
    -->
    <coverage-analysis
      v-if="pipePopConfig.CoverageAnalysis"
      v-show="false"
      ref="coverEngine"
      :config-min="pipePopConfig.CoverageAnalysis"
      aria-hidden="true"
    />
    <!--
      流向分析 = FlowDirectionAnalysis（PipeManager 家族）：road 式引擎 +
      FlowDirectionAnalysisPop 结果弹窗（showFlowDirectionAnalysisPop
      总线事件开合），拾取管线后出流向分析结果。配置键 FlowDirectionAnalysis。
    -->
    <flowDirection-analysis
      v-if="pipePopConfig.FlowDirectionAnalysis"
      v-show="false"
      ref="flowEngine"
      :config-min="pipePopConfig.FlowDirectionAnalysis"
      aria-hidden="true"
    />
    <!--
      爆管分析 = BurstAnalysis（PipeManager 家族）：road 式引擎 +
      BurstAnalysisPop 结果弹窗（showBurstPop 总线事件开合），拾取爆管
      点后出关阀方案与影响分析。配置键 BurstAnalysis。结果表与净距 /
      覆土同口径停靠到底部属性表（见 dockBurstResult），右侧只留操作按钮。
    -->
    <burst-analysis
      v-if="pipePopConfig.BurstAnalysis"
      v-show="false"
      ref="burstEngine"
      :config-min="pipePopConfig.BurstAnalysis"
      aria-hidden="true"
    />
    <!--
      开挖分析 = ExcavationAnalysis（PipeManager 家族）：road 式引擎 +
      ExcavationAnalysisPop 结果弹窗（showExcavatePop / showExcatatePop
      两个事件名拼写并存，接入时都发），绘制范围后出受影响管线。结果表
      与爆管同口径停靠到底部属性表（见 dockPopResult），右侧只留深度与
      开挖 / 清除操作。配置键 ExcavationAnalysis。
    -->
    <excavation-analysis
      v-if="pipePopConfig.ExcavationAnalysis"
      v-show="false"
      ref="excavationEngine"
      :config-min="pipePopConfig.ExcavationAnalysis"
      aria-hidden="true"
    />

    <!--
      右面板包装：标题装饰 / 面板壳 / 类型按钮条 / 引擎宿主全在它里面，
      折叠 = 整块向右滑出屏幕（位移 = 面板宽 + 屏边 30）。
      ★ 不加 overflow:hidden —— 断面出图浮层（.pop.bottom-table，1024×720）
        要伸出面板框，裁剪掉就看不到出图；
      ★ 不改任何 v-if / v-show 语义：__type-buttons 里是插件 appendChild
        搬进来的节点（collectTypeButtons），重新挂载会把插件的事件监听一起丢掉。
      ★ __engine-host 是第一个子节点（与改造前的绘制顺序一致）：管线统计
        激活时引擎自己的表单面板在壳下面、五个统计弹窗在壳上面，顺序反了
        弹窗会被表单盖住。
    -->
    <div class="analysis-screen__right" :style="rightWrapStyle">
      <!--
        管线统计引擎（stargis-function 全局组件，老工作台工具栏同款）：
        与 road 类引擎不同，管线统计的查询表单在引擎组件内部（插件清单里
        只有 4 个结果弹窗、没有表单弹窗），因此不能整体 v-show="false"——
        用 __engine-host 包一层：未激活时藏（闲置态只剩按钮壳），激活后
        显示，让引擎自己画的表单/面板落在右面板框里。btnClick() 进 / 退
        统计模式，checked / cancelChecked() 是状态契约；激活前引擎会调
        $parent.cancelAll() 做互斥（见本页 cancelAll）。没配数据源不挂载。
      -->
      <div
        v-if="pipeConfig || sectionConfig"
        ref="engineHost"
        class="analysis-screen__engine-host stage-hit"
        :class="{ 'is-idle': !pipeActive && !activeSectionMode, 'is-front': !!activeSectionMode }"
      >
        <pipe-statistics v-show="pipeActive" v-if="pipeConfig" ref="pipeStatisticsEngine" :config-min="pipeConfig" />
        <sectional-analysis v-show="!!activeSectionMode" v-if="sectionConfig" ref="sectionalEngine" :config-min="sectionConfig" />
      </div>

      <!-- 右面板壳：只负责标题与容器，功能面板由各工具分支填充 -->
      <template v-if="activeToolDef">
        <!-- 管线统计的引擎面板自带标题栏与关闭钮，画布层标题不再重复渲染 -->
        <img v-if="activeTool !== 'pipeline'" class="analysis-screen__title-deco" :src="hf.panelTitleRight" alt="" aria-hidden="true" />
        <h2 v-if="activeTool !== 'pipeline'" class="analysis-screen__title">{{ activeToolDef.label }}</h2>
        <div
          class="analysis-screen__host stage-hit"
          :class="{ 'has-typestrip': (activeTool === 'pipeline' && pipeConfig) || activeTool === 'label' }"
        >
          <!-- ★ 管线统计：五个统计结果弹窗（自含，自行监听总线显隐）。
               弹窗无自己的配置就不挂载（v-if 守卫，同引擎口径）。 -->
          <template v-if="activeTool === 'pipeline'">
            <property-pop
              v-if="pipePopConfig.xzanalyse"
              ref="stat_xzanalyse"
              :config-min="pipePopConfig.xzanalyse"
              @hook:beforeCreate="beginStatisticsListeners('xzanalyse')"
              @hook:created="finishStatisticsListeners('xzanalyse')"
              @hook:mounted="dockStatisticsResult('xzanalyse')"
              @hook:beforeDestroy="releaseStatisticsPlugin('xzanalyse')" />
            <diameter-pop
              v-if="pipePopConfig.gjanalyse"
              ref="stat_gjanalyse"
              :config-min="pipePopConfig.gjanalyse"
              @hook:beforeCreate="beginStatisticsListeners('gjanalyse')"
              @hook:created="finishStatisticsListeners('gjanalyse')"
              @hook:mounted="dockStatisticsResult('gjanalyse')"
              @hook:beforeDestroy="releaseStatisticsPlugin('gjanalyse')" />
            <material-pop
              v-if="pipePopConfig.czanalyse"
              ref="stat_czanalyse"
              :config-min="pipePopConfig.czanalyse"
              @hook:beforeCreate="beginStatisticsListeners('czanalyse')"
              @hook:created="finishStatisticsListeners('czanalyse')"
              @hook:mounted="dockStatisticsResult('czanalyse')"
              @hook:beforeDestroy="releaseStatisticsPlugin('czanalyse')" />
            <diameterSect-pop
              v-if="pipePopConfig.gjfdanalyse"
              ref="stat_gjfdanalyse"
              :config-min="pipePopConfig.gjfdanalyse"
              @hook:beforeCreate="beginStatisticsListeners('gjfdanalyse')"
              @hook:created="finishStatisticsListeners('gjfdanalyse')"
              @hook:mounted="dockStatisticsResult('gjfdanalyse')"
              @hook:beforeDestroy="releaseStatisticsPlugin('gjfdanalyse')" />
            <depthSect-pop
              v-if="pipePopConfig.msfdanalyse"
              ref="stat_msfdanalyse"
              :config-min="pipePopConfig.msfdanalyse"
              @hook:beforeCreate="beginStatisticsListeners('msfdanalyse')"
              @hook:created="finishStatisticsListeners('msfdanalyse')"
              @hook:mounted="dockStatisticsResult('msfdanalyse')"
              @hook:beforeDestroy="releaseStatisticsPlugin('msfdanalyse')" />
          </template>
          <!-- ★ 净距分析：DistanceAnalysisPop 结果弹窗（引擎拾取后经
               showDistancePop 拉起） -->
          <template v-else-if="activeTool === 'clearance'">
            <distance-analysis-pop
              v-if="pipePopConfig.DistanceAnalysis"
              ref="distancePop"
              :config-min="pipePopConfig.DistanceAnalysis"
              @hook:mounted="dockDistanceResult"
              @hook:beforeDestroy="releaseDistanceResult"
            />
          </template>
          <!-- ★ 覆土分析：CoverageAnalysisPop 结果弹窗（引擎拾取后经
               showCoveragePop 拉起） -->
          <template v-else-if="activeTool === 'cover'">
            <coverage-analysis-pop
              v-if="pipePopConfig.CoverageAnalysis"
              ref="coveragePop"
              :config-min="pipePopConfig.CoverageAnalysis"
              @hook:mounted="dockCoverageResult"
              @hook:beforeDestroy="releaseCoverageResult"
            />
          </template>
          <!-- ★ 流向分析：FlowDirectionAnalysisPop 结果弹窗（引擎拾取后经
               showFlowDirectionAnalysisPop 拉起） -->
          <template v-else-if="activeTool === 'flow'">
            <flow-direction-analysis-pop v-if="pipePopConfig.FlowDirectionAnalysis" :config-min="pipePopConfig.FlowDirectionAnalysis" />
          </template>
          <!-- ★ 爆管分析：BurstAnalysisPop 结果弹窗（引擎拾取爆管点后经
               showBurstPop 拉起）；右侧只留爆管 / 清除 / 位置三个操作，
               结果头 + 阀门计数 + 关阀表停靠到底部属性表 -->
          <template v-else-if="activeTool === 'burst'">
            <burst-analysis-pop
              v-if="pipePopConfig.BurstAnalysis"
              ref="burstPop"
              :config-min="pipePopConfig.BurstAnalysis"
              @hook:mounted="dockBurstResult"
              @hook:beforeDestroy="releaseBurstResult"
            />
          </template>
          <!-- ★ 开挖分析：ExcavationAnalysisPop 结果弹窗（引擎拾取后经
               showExcavatePop / showExcatatePop 拉起）；右侧只留开挖深度 /
               开挖 / 清除，结果头 + 面积土方量 + 结果表停靠到底部属性表 -->
          <template v-else-if="activeTool === 'excavation'">
            <excavation-analysis-pop
              v-if="pipePopConfig.ExcavationAnalysis"
              ref="excavationPop"
              :config-min="pipePopConfig.ExcavationAnalysis"
              @hook:mounted="dockExcavationResult"
              @hook:beforeDestroy="releaseExcavationResult"
            />
          </template>
          <!-- ★ 标注管理：管线标注 / 坐标标注的表单弹窗（引擎 btnClick 经
               总线拉起）；清除标注无弹窗，直接在地图上点选删除。 -->
          <template v-else-if="activeTool === 'label'">
            <pipe-mark-pop v-if="pipePopConfig.PipeMark" ref="pipeMarkPop" :config-min="pipePopConfig.PipeMark" />
            <coordinate-label-pop v-if="pipePopConfig.CoordinateLabel" ref="coordinateLabelPop" :config-min="pipePopConfig.CoordinateLabel" />
          </template>
          <!-- ★ 成熟度分析（预留面板）：图层开关列表来自 MATURITY_LAYERS
               配置点，图层显隐调用在 toggleMaturityLayer（TODO 接入点）；
               无图层时显示空态提示。 -->
          <template v-else-if="activeTool === 'maturity'">
            <div v-if="maturityLayers.length" class="analysis-screen__maturity-list">
              <div
                v-for="item in maturityLayers"
                :key="item.label"
                class="analysis-screen__maturity-row"
              >
                <span class="analysis-screen__maturity-label">{{ item.label }}</span>
                <button
                  type="button"
                  class="analysis-screen__type-btn"
                  :class="{ 'is-active': activeMaturityLabel === item.label }"
                  @click="toggleMaturityLayer(item)"
                >{{ activeMaturityLabel === item.label ? '隐藏图层' : '显示图层' }}</button>
              </div>
            </div>
            <div v-else class="analysis-screen__maturity-empty">暂无成熟度图层，待图层服务接入后在此配置</div>
          </template>
          <!-- ★ 配套估算（页面自实现，复刻旧版 ptgsAnalysis 的道路配套费算法）：
               沿道路画一个闭合范围 → 所画的每条边当作一条道路（长度 = 边长）→
               按范围识别所在行政区（行政区界图层取自「空间查询」的功能配置）→ 取该区
               的配套费系数 → 逐条选等级 → 出「预估配套费」区间。 -->
          <template v-else-if="activeTool === 'estimate'">
            <div class="analysis-screen__estimate">
              <div class="analysis-screen__estimate-row">
                <span>行政区划</span>
                <b>{{ estimateDistrict || (estimateRoads.length ? '未识别' : '绘制范围后自动识别') }}</b>
              </div>
              <div class="analysis-screen__estimate-row">
                <span>配套费系数</span>
                <input v-model="estimatePtfy" type="number" min="0" step="any" class="analysis-screen__estimate-input" :disabled="!estimateDistrict">
                <button type="button" class="analysis-screen__estimate-save" :disabled="estimateSaving || !estimateDistrict" @click="saveEstimatePtfy">{{ estimateSaving ? '保存中…' : '保存' }}</button>
              </div>
              <div class="analysis-screen__estimate-actions">
                <button type="button" class="analysis-screen__estimate-btn" @click="startEstimateDraw">绘制图形</button>
                <button type="button" class="analysis-screen__estimate-btn" @click="cancelEstimateDraw">清除</button>
              </div>
              <p class="analysis-screen__estimate-note">{{ estimateDrawing ? '沿道路画一个闭合范围：左键加点，双击或右键结束' : '点「绘制图形」后沿道路画一圈，每条边按一条道路估算' }}</p>
              <p v-if="estimateMessage" class="analysis-screen__estimate-message" role="status">{{ estimateMessage }}</p>
              <table v-if="estimateRoads.length" class="analysis-screen__estimate-table">
                <thead>
                  <tr><th>道路</th><th>长度（米）</th><th>等级</th></tr>
                </thead>
                <tbody>
                  <tr v-for="road in estimateRoads" :key="road.name">
                    <td>{{ road.name }}</td>
                    <td>{{ road.lengthM }}</td>
                    <td>
                      <select v-model="road.grade" class="analysis-screen__estimate-input">
                        <option v-for="grade in roadGrades" :key="grade.label" :value="grade.label">{{ grade.label }}</option>
                      </select>
                    </td>
                  </tr>
                </tbody>
              </table>
              <template v-if="estimateRoads.length && estimateRange.factor > 0">
                <div class="analysis-screen__estimate-interval">
                  <span>预估配套费</span>
                  <b>{{ estimateRange.low }} ~ {{ estimateRange.high }}</b>
                  <i>万元</i>
                </div>
                <p class="analysis-screen__estimate-note">共 {{ estimateRoads.length }} 条道路、{{ estimateRange.totalLength }} 米。算法：下限 = Σ(长度 × 等级单价) × 系数 × 1.1，上限 = Σ(长度 × 55) × 系数 × 1.3；等级单价（万元 / 米）主干路 55、次干路 30、支路 15、配套完善道路 0。</p>
              </template>
              <p v-else-if="estimateRoads.length" class="analysis-screen__estimate-note">请先填写该区的配套费系数</p>
            </div>
          </template>
        </div>
      </template>

      <!--
        管线统计的五个类型入口 + 标注管理的四个功能入口（自绘按钮）。
        ★ 标注子模式进行中（activeLabelTool 非空）时容器隐藏：插件会弹出
          自己的编辑工具条（选管线/管点/管井 → 确定/重置/清扫），占据面板
          顶部同一区域，两套按钮会互相遮挡（真机已复现）；插件流程结束
          （引擎 checked 退 false，轮询感知）后按钮排布自动还原。
        ★ 容器必须 v-show 不能用 v-if：停靠区里的插件节点属于这个容器，
          v-if 切走时会把它们连同插件的事件监听一起销毁。
      -->
      <div
        v-show="(activeTool === 'pipeline' && pipeConfig) || activeTool === 'label'"
        class="analysis-screen__type-buttons stage-hit"
      >
        <!-- 管线统计：五个统计类型（直发总线事件开弹窗） -->
        <template v-if="activeTool === 'pipeline'">
          <button
            v-for="item in pipelineTypeLabels"
            :key="item.label"
            type="button"
            class="analysis-screen__type-btn"
            @click="openTypePop(item)"
          >{{ item.label }}</button>
        </template>
        <!-- 标注管理：四个标注功能（埋深标注组件缺失时点击 toast 说明）；
             激活中的功能高亮（activeLabelTool 跟随），清除标注是即时动作不高亮 -->
        <template v-else-if="activeTool === 'label'">
          <button
            v-for="item in labelToolButtons"
            :key="item.label"
            type="button"
            class="analysis-screen__type-btn"
            :class="{ 'is-active': activeLabelTool === item.key }"
            @click="toggleLabelTool(item)"
          >{{ item.label }}</button>
        </template>
        <div ref="pluginParking" class="analysis-screen__plugin-parking" aria-hidden="true"></div>
      </div>

      <!-- 右面板拖宽条：贴在面板内侧竖边（左缘）；reverse = 往左拖才是变宽 -->
      <screen-resize-bar
        v-show="!layout.right.collapsed"
        class="analysis-screen__right-resizer stage-hit"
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
      屏边折叠把手：★ 必须挂在包装外（页面最外层）—— 左右面板折叠时是整块
      滑出屏幕，把手要留在屏幕边缘；挂进面板会一起滑走，折叠后就再也点不
      回来（首页首版踩过的坑）。
    -->
    <screen-side-rail
      side="left"
      :collapsed="layout.left.collapsed"
      collapse-text="收起左侧分析工具箱"
      expand-text="展开左侧分析工具箱"
      @toggle="layout.toggle('left')"
    />
    <screen-side-rail
      side="right"
      :collapsed="layout.right.collapsed"
      collapse-text="收起右侧面板"
      expand-text="展开右侧面板"
      @toggle="layout.toggle('right')"
    />

    <!--
      底部「属性表」：可拖高 + 可折叠（与地图管理共用 ScreenBottomDock）。
      左右内缩随两侧面板拖宽 / 折叠联动（展开 = 面板宽 + 60、折叠 = 30，
      与首页属性表 460 → 30 同口径）；默认收起成 47px 底条，与改造前逐像素一致。
    -->
    <screen-bottom-dock
      keep-content
      :height="layout.bottom.size"
      :collapsed="layout.bottom.collapsed"
      :min="layout.bottom.min"
      :max="layout.bottom.max"
      :left-inset="bottomInsets.left"
      :right-inset="bottomInsets.right"
      @update:height="layout.setSize('bottom', $event)"
      @update:collapsed="layout.setCollapsed('bottom', $event)"
    >
      <!-- 只停靠插件的结果表，右侧统计操作和单条管线详情仍由原组件显示。 -->
      <div
        v-show="coverageResultVisible"
        ref="coverageResultHost"
        class="analysis-screen__analysis-results"
        :style="{ '--coverage-table-height': `${Math.max(40, layout.bottom.size - 220)}px` }"
      ></div>
      <div
        v-show="distanceResultVisible"
        ref="distanceResultHost"
        class="analysis-screen__analysis-results"
        :style="{ '--coverage-table-height': `${Math.max(40, layout.bottom.size - 220)}px` }"
      ></div>
      <div
        v-show="burstResultVisible"
        ref="burstResultHost"
        class="analysis-screen__analysis-results"
        :style="{ '--coverage-table-height': `${Math.max(40, layout.bottom.size - 140)}px` }"
      ></div>
      <div
        v-show="excavationResultVisible"
        ref="excavationResultHost"
        class="analysis-screen__analysis-results"
        :style="{ '--coverage-table-height': `${Math.max(40, layout.bottom.size - 140)}px` }"
      ></div>
      <div
        v-show="statisticsResultVisible"
        ref="statisticsResultHost"
        class="analysis-screen__analysis-results"
        :style="{ '--coverage-table-height': `${Math.max(40, layout.bottom.size - 220)}px` }"
      ></div>
      <p v-if="!coverageResultVisible && !distanceResultVisible && !burstResultVisible && !excavationResultVisible && !statisticsResultVisible" class="analysis-screen__coverage-empty">暂无数据</p>
    </screen-bottom-dock>
  </div>
</template>

<script>
import AnalysisToolPanel, { ANALYSIS_TOOLS } from './AnalysisToolPanel.vue'
import {
  ROAD_GRADES, ptfyFor, districtLayerId, districtNameField, dominantDistrict,
  roadsFromRing, estimateRoadRange
} from './estimate'
import { loadEstimatePtfyList, saveEstimatePtfyValue } from '@/api/land/estimate'
import { startDraw } from '@/views/screen/drawPolygon'
import { parsePolygons } from '@/views/screen/geoPolygons'
import { clearPluginLabels, readDepth } from './labels'
import { getLayerTreePop } from '@/views/screen/layerTreeBridge'
import { getAction } from '@/api/manage'
import { axios } from '@/utils/request'
import { installStatisticsLegend, captureStatisticsListeners } from './statistics'
import { hf } from '@/assets/screen-blue'
import {
  ScreenResizeBar,
  ScreenSideRail,
  ScreenBottomDock,
  usePanelLayout,
  panelInset,
  panelSlideDistance
} from '@/components/screen'

/**
 * ★ 成熟度分析预留配置点（插件无此组件，面板为页面自实现）：
 * 图层服务接入后，把成熟度分级图层填进这个数组，面板自动渲染开关列表——
 *   { label: '图层显示名', code: '图层服务里的图层标识' }
 * 开关的图层显隐调用在 toggleMaturityLayer（已留 TODO 接入点）。
 * 旧系统语义：成熟度按钮 = 互斥切换按成熟度等级分色的宗地专题图层
 * （showQueryData('11'/'19'/'20'/'21'/'25'/'26'/'28'…)），接入时按此填。
 */
const MATURITY_LAYERS = [
  // 示例：{ label: '成熟度一级地块', code: 'MATURE_LEVEL_1' },
]

/** 请求封装正常返回已解包的 body；若拿到的是 axios 原始响应（带 status/config）则取 data。 */
function unwrapBody (response) {
  return response && response.config && response.status !== undefined ? response.data : response
}

/** 管线标注：按字段代码（大小写不敏感）从属性行取值，空值显示为空串。 */
function pipeMarkFieldValue (row, fieldCode) {
  const key = String(fieldCode === undefined ? '' : fieldCode).toUpperCase()
  const value = row[key]
  return value === undefined || value === null ? '' : String(value)
}

/**
 * 停靠到底部属性表的插件结果弹窗（见 dockPopResult）：
 * popRef / hostRef —— 右侧弹窗与底部宿主的 ref；
 * dataKey —— 插件持有结果行的字段，非空即展开底部；
 * visibleKey —— 本页的停靠显隐状态；groupClass —— 底部结果组容器类名。
 */
const RESULT_DOCKS = {
  burst: {
    popRef: 'burstPop',
    hostRef: 'burstResultHost',
    dataKey: 'burstdata',
    visibleKey: 'burstResultVisible',
    groupClass: 'analysis-screen__burst-result-group'
  },
  excavation: {
    popRef: 'excavationPop',
    hostRef: 'excavationResultHost',
    dataKey: 'excatatedata',
    visibleKey: 'excavationResultVisible',
    groupClass: 'analysis-screen__excavation-result-group'
  }
}

export default {
  name: 'AnalysisScreen',
  components: { AnalysisToolPanel, ScreenResizeBar, ScreenSideRail, ScreenBottomDock },
  data () {
    return {
      hf,
      /**
       * 三块面板的尺寸与折叠状态（左工具箱 / 右面板 / 底部属性表）。
       * ★ 状态放在 panelLayout 的模块级单例里、不是本组件的 data：页面由
       *   views/screen/index.vue 用 v-if 切换，切走就销毁，状态放这里会
       *   丢；同时它自带 localStorage 持久化（key 带版本号）与 [min,max]
       *   夹紧，用户拖过的宽度刷新后还在。
       */
      layout: usePanelLayout('analysis'),
      /**
       * 当前激活的分析工具 key（'' = 无）。
       * 右面板壳跟随它切换；再次点击同一卡片 = 退出（与地图管理一致）。
       */
      activeTool: '',
      /** 与插件结果表开关同步，收起底部面板不销毁已有结果。 */
      coverageResultVisible: false,
      /** 净距分析表格停靠状态，表格数据仍由 DistanceAnalysisPop 持有。 */
      distanceResultVisible: false,
      /** 爆管 / 开挖分析结果表停靠状态，表格数据仍由插件弹窗持有。 */
      burstResultVisible: false,
      excavationResultVisible: false,
      statisticsResultVisible: false,
      /**
       * 管线统计引擎配置（sysConfig['PipeManager'] → PipeStatistics 项）。
       * 没配置时为 null：管线统计卡片点击只提示，不挂载引擎
       * （统计弹窗 created 直读 configMin 字段，缺了会崩）。
       */
      pipeConfig: null,
      /** 管线统计五个弹窗各自的配置（componentname → 配置项），同一次摊平 */
      pipePopConfig: {},
      /** 管线统计是否处于统计模式（= 引擎 checked，随卡片开合同步） */
      pipeActive: false,
      /**
       * 横断面分析引擎配置（sysConfig['PipeManager'] → SectionalAnalysis 项）。
       * 没配置时为 null：横断面卡片点击只提示，不挂载引擎。
       */
      sectionConfig: null,
      /**
       * 断面分析当前模式（'' = 无 / 'horizontal' 横断面 / 'vertical' 纵断面）。
       * 两种模式均由 SectionalAnalysis 内嵌的 PopSectionList 选择。
       */
      activeSectionMode: '',
      /**
       * 当前打开的统计弹窗事件名（'' = 无）。五个弹窗压平后都是面板全幅、
       * 互相不排斥（互斥本来由引擎 checkedALL 管，直发事件绕过了它），
       * 页面自己记这个状态：切弹窗先发 false 收上一枚，关卡片/切工具时
       * 也要发 false 复位，否则下次进入会带着上次的开态直接铺开。
       */
      activePopEvent: '',
      /**
       * 成熟度分析（页面自实现预留面板）：图层开关列表来自
       * MATURITY_LAYERS 配置点（当前为空，图层服务接入后填入）；
       * activeMaturityLabel = 当前显示的图层（互斥，同旧系统按钮语义）。
       */
      maturityLayers: MATURITY_LAYERS,
      activeMaturityLabel: '',
      /**
       * 配套估算（页面自实现，复刻旧版 ptgsAnalysis 的道路配套费算法）：
       * 沿道路画一个范围 → 所画的每条边当作一条道路（长度 = 边长）→ 每条路选等级
       * → 按范围识别所在行政区（行政区界图层取自「空间查询」的功能配置）→ 取该区
       * 的配套费系数（业务库 land_estimate_ptfy）→ Σ(长度×等级单价)×系数×1.1 ~
       * Σ(长度×55)×系数×1.3 万元，见 estimateRoadRange。
       */
      estimateDistrict: '',
      estimatePtfy: null,
      estimatePtfyMap: {},
      estimateSaving: false,
      estimateRoads: [],
      estimateDrawing: false,
      estimateMessage: '',
      roadGrades: ROAD_GRADES,
      /**
       * 五个统计类型入口：label 是界面文案，event 是对应统计弹窗监听的
       * 总线事件（= 中台配置键）。弹窗内部 $on(event, payload)，
       * payload === true 显示 / false 隐藏（UMD 已证实该契约）；
       * 插件浮层按钮的点击最终也是发同一批事件，这里直接发，
       * 绕开对插件按钮节点（混淆、有嵌套包裹）的依赖。
       */
      pipelineTypeLabels: [
        { label: '管径分段统计', event: 'gjfdanalyse' },
        { label: '埋深分段统计', event: 'msfdanalyse' },
        { label: '材质分类统计', event: 'czanalyse' },
        { label: '管径分类统计', event: 'gjanalyse' },
        { label: '点性质分类统计', event: 'xzanalyse' }
      ],
      /**
       * 标注管理当前激活的子功能（'' = 无）。四枚功能按钮里三枚对应
       * road 式引擎（pipeMark / coordinateLabel / deleteLabel），互斥
       * 靠引擎的 $parent.cancelAll() 契约 + 本页 resetEngineStates。
       */
      activeLabelTool: '',
      /**
       * 标注管理的四个功能入口。埋深标注（DepthLabel）当前 stargis-function
       * 包未打包组件（混淆字符串表已全量解码核实：表里没有该名字）——
       * 仍乐观挂载 <depth-label> 并做运行时能力检测（typeof btnClick）：
       * 插件升级带上组件后，按钮无需改代码直接可用。
       */
      labelToolButtons: [
        { label: '管线标注', key: 'pipeMark' },
        { label: '埋深标注', key: 'depthLabel' },
        { label: '坐标标注', key: 'coordinateLabel' },
        { label: '清除标注', key: 'deleteLabel' }
      ]
    }
  },
  computed: {
    /** 配套估算：当前道路列表 + 区划系数下的区间（万元），等级 / 系数变化即重算 */
    estimateRange () {
      return estimateRoadRange(this.estimateRoads, this.estimatePtfy)
    },
    /** 「空间查询」功能配置里的行政区界图层 id（与地图管理的空间查询同一份配置） */
    estimateDistrictLayerId () {
      const item = (this.pipePopConfig || {}).QuerySpatial
      return item ? districtLayerId(item.dataurl || item.dataURL) : ''
    },
    /** 激活工具的定义（右面板标题用）；未激活时为 null */
    activeToolDef () {
      return ANALYSIS_TOOLS.find((tool) => tool.key === this.activeTool) || null
    },

    /**
     * 根节点内联样式：把左右面板宽度写成 CSS 变量下发给整棵子树。
     *
     * ★ 为什么用 CSS 变量而不是逐层传 props：宽度要同时驱动面板底图、
     *   标题装饰、拖动条位置、卡片换行、以及插件弹窗宿主（__host /
     *   __engine-host）。CSS 自定义属性**会自然继承进子组件**（scoped
     *   也拦不住），所以 AnalysisToolPanel 不用改签名就能跟着变宽。
     */
    panelStyle () {
      return {
        '--panel-left-w': `${this.layout.left.size}px`,
        '--panel-right-w': `${this.layout.right.size}px`
      }
    },

    /**
     * 左工具箱折叠位移：整块向左滑出屏幕（面板宽 + 屏边 30）。
     * 折叠时才下发 transform —— 常驻 transform 会让铺满画布的包装层变成
     * 新的包含块，面板内那些 position:fixed 的插件浮层定位会跟着跑偏。
     */
    leftWrapStyle () {
      if (!this.layout.left.collapsed) return null
      return { transform: `translateX(-${panelSlideDistance(this.layout, 'left')}px)` }
    },

    /** 右面板折叠位移：整块向右滑出屏幕（同口径，方向相反） */
    rightWrapStyle () {
      if (!this.layout.right.collapsed) return null
      return { transform: `translateX(${panelSlideDistance(this.layout, 'right')}px)` }
    },

    /**
     * 底部属性表的左右内缩（设计画布像素）：该侧展开 = 面板宽 + 60，
     * 折叠 = 30（与首页属性表 460 → 30 同口径）。
     */
    bottomInsets () {
      return {
        left: panelInset(this.layout, 'left'),
        right: panelInset(this.layout, 'right')
      }
    }
  },
  created () {
    this.loadPipeConfig()
    // 自绘埋深标注的实体 id 列表（非响应式，避免 Vue 深度观察 Cesium 对象）
    this._depthLabels = []
    // 配套估算画完后留在地图上的范围图形（Cesium 实体，非响应式）
    this._estimateEntities = null
    // 行政区识别的请求序号：重画范围后，旧范围的识别结果不能覆盖新的
    this._estimateLocateSequence = 0
  },
  mounted () {
    // 引擎随页面挂载（v-if pipeConfig），按钮可能已经渲染：先搬一次，
    // 没搬到（异步未渲染）再由 startTypeButtonCollector 轮询兜底
    if (this.pipeConfig) this.collectTypeButtons()
    this._sectionPopupObserver = new window.MutationObserver(() => this.syncSectionPopupPosition())
    if (this.$el) {
      this._sectionPopupObserver.observe(this.$el, {
        attributes: true,
        childList: true,
        subtree: true,
        attributeFilter: ['class', 'style']
      })
    }
    this.syncSectionPopupPosition()
  },
  watch: {
    // 引擎激活后五枚类型入口才可能渲染出来，开一次搬运流程
    pipeActive (val) {
      if (val) this.startTypeButtonCollector()
    },
    activePopEvent () {
      this.syncStatisticsResult()
    },
    activeSectionMode () {
      this.endSectionResultDrag()
    }
  },
  beforeDestroy () {
    this.releaseCoverageResult()
    this.releaseDistanceResult()
    this.releaseBurstResult()
    this.releaseExcavationResult()
    this.releaseAllStatisticsResults()
    Object.keys(this._statisticsListeners || {}).forEach(key => this.releaseStatisticsPlugin(key))
    this.endSectionResultDrag()
    if (this._sectionPopupObserver) {
      this._sectionPopupObserver.disconnect()
      this._sectionPopupObserver = null
    }
    if (this._btnCollectTimer) {
      clearInterval(this._btnCollectTimer)
      this._btnCollectTimer = null
    }
    if (this._btnObserver) {
      this._btnObserver.disconnect()
      this._btnObserver = null
    }
    // 埋深标注 / 配套估算的拾取句柄与自绘标注随页面销毁清理（地图是跨页共享的）
    this.stopDepthLabelPick()
    this.clearDepthLabels()
    this.stopEstimateDraw()
    this.clearEstimateDrawing()
  },
  methods: {
    /** 搬动原节点以保留插件的导出、双击定位及详情事件，不复制表格和数据。 */
    dockCoverageResult () {
      this.releaseCoverageResult()
      const plugin = this.$refs.coveragePop
      const host = this.$refs.coverageResultHost
      const table = plugin && plugin.$el.querySelector('.bottom-table.info-table')
      if (!table || !host) return
      this._coverageTable = { node: table, parent: table.parentNode }
      host.appendChild(table)
      this._stopCoverageVisibility = plugin.$watch('pipeCoverageListShow', visible => {
        const wasVisible = this.coverageResultVisible
        this.coverageResultVisible = !!visible
        // 新结果自动展开；用户手动收起后，再次展开仍显示原结果。
        if (visible || wasVisible) this.layout.setCollapsed('bottom', !visible)
      }, { immediate: true })
    },

    /** 工具切换/离页前归还节点，让插件按自己的生命周期销毁。 */
    releaseCoverageResult () {
      if (this._stopCoverageVisibility) this._stopCoverageVisibility()
      this._stopCoverageVisibility = null
      const table = this._coverageTable
      if (table) table.parent.appendChild(table.node)
      this._coverageTable = null
      if (this.coverageResultVisible) this.layout.setCollapsed('bottom', true)
      this.coverageResultVisible = false
    },

    beginStatisticsListeners (key) {
      if (!this._statisticsListeners) this._statisticsListeners = {}
      this._statisticsListeners[key] = { finish: captureStatisticsListeners(this.$bus, key) }
    },

    finishStatisticsListeners (key) {
      const entry = this._statisticsListeners && this._statisticsListeners[key]
      if (entry) entry.remove = entry.finish()
    },

    releaseStatisticsPlugin (key) {
      this.releaseStatisticsResult(key)
      const entry = this._statisticsListeners && this._statisticsListeners[key]
      if (entry) {
        if (entry.remove) entry.remove()
        delete this._statisticsListeners[key]
      }
    },

    /** 原样停靠五类统计结果，保留插件通过 DOM 生成表格及图表、导出事件。 */
    dockStatisticsResult (key) {
      this.$nextTick(() => {
        const plugin = this.$refs[`stat_${key}`]
        const host = this.$refs.statisticsResultHost
        if (!plugin || !host || this._isBeingDestroyed) return
        this.releaseStatisticsResult(key)
        const header = plugin.$el.querySelector('.resultPanel')
        const content = header && header.nextElementSibling
        if (!content) return
        const parent = header.parentNode
        const next = content.nextSibling
        const group = document.createElement('div')
        group.className = 'analysis-screen__statistics-result-group'
        host.appendChild(group)
        group.appendChild(header)
        group.appendChild(content)
        const chart = plugin.$el.querySelector('.pop.bottom-table')
        const chartParent = chart && chart.parentNode
        const chartNext = chart && chart.nextSibling
        const chartViewport = document.createElement('div')
        chartViewport.className = 'analysis-screen__statistics-chart'
        group.appendChild(chartViewport)
        if (chart) chartViewport.appendChild(chart)
        const dataKey = { xzanalyse: 'propertydata', gjanalyse: 'diameterdata', czanalyse: 'materialdata', gjfdanalyse: 'diametersectdata', msfdanalyse: 'depthdata' }[key]
        const chartKey = { xzanalyse: 'pipePropertyAnaShow', gjanalyse: 'pipeDiameterAnaShow', czanalyse: 'pipeMaterialAnaShow', gjfdanalyse: 'pipeDiameterSectAnaShow', msfdanalyse: 'pipeDepthAnaShow' }[key]
        const entry = { plugin, header, content, parent, next, group, chart, chartParent, chartNext, chartViewport, chartKey, hasResult: false }
        // 五类插件在 created 已用 $on 注册，isShow 的 watch 会重复注册同一事件。
        // 保留首次监听，避免每次开合都增加回调，销毁时由实例归属记录解绑。
        const subscribe = plugin.popShowControl
        plugin.popShowControl = () => {}
        entry.restoreSubscription = () => { plugin.popShowControl = subscribe }
        entry.restoreLegend = installStatisticsLegend(plugin, key, window)
        if (!this._statisticsResults) this._statisticsResults = {}
        this._statisticsResults[key] = entry
        const resultPanel = content.querySelector('[id$="Panel"]') || content
        const update = (resultChanged = false) => {
          const data = plugin[dataKey]
          // 分段统计直接写 innerHTML，生成 div/a-row/a-col，不更新 *data，也没有 table。
          const hasResult = (Array.isArray(data) && data.length > 0) ||
            !!resultPanel.textContent.trim() || !!resultPanel.querySelector('table, canvas, svg')
          const wasResult = entry.hasResult
          entry.hasResult = hasResult
          this.syncStatisticsResult(hasResult && (resultChanged || !wasResult) && this.activePopEvent === key)
        }
        // 只监听结果区内容；重算时同步清空再写入会合并为一次通知，也应重新展开。
        entry.observer = new window.MutationObserver(() => update(true))
        entry.observer.observe(resultPanel, { childList: true, subtree: true, characterData: true })
        entry.stopWatch = plugin.$watch(dataKey, () => this.$nextTick(update), { deep: true })
        entry.stopChartWatch = plugin.$watch(chartKey, shown => {
          this.$nextTick(() => this.syncStatisticsResult(shown && this.activePopEvent === key))
        })
        // 插件内置另一份 ECharts，无法从页面获取实例 resize；按原画布比例适配，保留交互。
        entry.resizeObserver = new window.ResizeObserver(() => this.fitStatisticsChart(entry))
        entry.resizeObserver.observe(chartViewport)
        update()
      })
    },

    syncStatisticsResult (open) {
      const entries = this._statisticsResults || {}
      const current = entries[this.activePopEvent]
      Object.keys(entries).forEach(key => {
        const entry = entries[key]
        entry.group.style.display = key === this.activePopEvent ? '' : 'none'
        const chartShown = !!entry.plugin[entry.chartKey]
        entry.content.style.display = chartShown ? 'none' : ''
        entry.chartViewport.style.display = chartShown ? '' : 'none'
      })
      const visible = this.activeTool === 'pipeline' && !!(current && (current.hasResult || current.plugin[current.chartKey]))
      const wasVisible = this.statisticsResultVisible
      this.statisticsResultVisible = visible
      if (visible && (open || !wasVisible)) this.layout.setCollapsed('bottom', false)
      else if (!visible && wasVisible) this.layout.setCollapsed('bottom', true)
      if (visible) this.$nextTick(() => this.fitStatisticsChart(current))
    },

    fitStatisticsChart (entry) {
      if (!entry.chart || !entry.plugin[entry.chartKey]) return
      const canvas = entry.chart.querySelector('[id^="main"]')
      if (!canvas || !entry.chartViewport.clientWidth) return
      const scale = Math.min(1, entry.chartViewport.clientWidth / canvas.offsetWidth)
      canvas.style.transformOrigin = 'left top'
      canvas.style.transform = `scale(${scale})`
      entry.chart.style.setProperty('--statistics-chart-height', `${canvas.offsetHeight * scale + 34}px`)
    },

    releaseStatisticsResult (key) {
      const entries = this._statisticsResults
      const entry = entries && entries[key]
      if (!entry) return
      entry.observer.disconnect()
      entry.stopWatch()
      entry.stopChartWatch()
      entry.resizeObserver.disconnect()
      entry.restoreLegend()
      entry.restoreSubscription()
      entry.content.style.display = ''
      if (entry.chart) {
        const canvas = entry.chart.querySelector('[id^="main"]')
        if (canvas) {
          canvas.style.transform = ''
          canvas.style.transformOrigin = ''
        }
        entry.chart.style.removeProperty('--statistics-chart-height')
        entry.chartParent.insertBefore(entry.chart, entry.chartNext && entry.chartNext.parentNode === entry.chartParent ? entry.chartNext : null)
      }
      if (entry.next && entry.next.parentNode === entry.parent) {
        entry.parent.insertBefore(entry.header, entry.next)
        entry.parent.insertBefore(entry.content, entry.next)
      } else {
        entry.parent.appendChild(entry.header)
        entry.parent.appendChild(entry.content)
      }
      entry.group.remove()
      delete entries[key]
      this.syncStatisticsResult()
    },

    releaseAllStatisticsResults () {
      Object.keys(this._statisticsResults || {}).forEach(key => this.releaseStatisticsResult(key))
    },

    /** 净距结果由 distancedata 驱动，观察插件异步渲染后停靠原表格节点。 */
    dockDistanceResult () {
      this.releaseDistanceResult()
      const plugin = this.$refs.distancePop
      const host = this.$refs.distanceResultHost
      if (!plugin || !host) return
      const syncTable = () => {
        const table = plugin.$el.querySelector('.distance-control.property-panel-color')
        const header = table && table.previousElementSibling
        if (table && header && table.parentNode !== host) {
          const parent = table.parentNode
          const next = table.nextSibling
          const resultGroup = document.createElement('div')
          resultGroup.className = 'analysis-screen__distance-result-group'
          this._distanceTable = { header, table, parent, next, resultGroup }
          host.appendChild(resultGroup)
          resultGroup.appendChild(header)
          resultGroup.appendChild(table)
        }
        const visible = Array.isArray(plugin.distancedata) && plugin.distancedata.length > 0
        this.distanceResultVisible = visible
        if (visible && !this._distanceWasVisible) this.layout.setCollapsed('bottom', false)
        else if (this.layout.bottom.collapsed === false && this._distanceWasVisible) this.layout.setCollapsed('bottom', true)
        this._distanceWasVisible = visible
      }
      this._distanceResultObserver = new window.MutationObserver(syncTable)
      this._distanceResultObserver.observe(plugin.$el, { childList: true, subtree: true })
      this._stopDistanceWatch = plugin.$watch('distancedata', () => this.$nextTick(syncTable), { deep: true })
      syncTable()
    },

    /** 切换工具或离页前归还 Vue 所属节点，避免插件更新时留下脱离组件的弹层。 */
    releaseDistanceResult () {
      if (this._stopDistanceWatch) this._stopDistanceWatch()
      this._stopDistanceWatch = null
      if (this._distanceResultObserver) this._distanceResultObserver.disconnect()
      this._distanceResultObserver = null
      if (this._distanceTable) {
        const { header, table, parent, next, resultGroup } = this._distanceTable
        if (next && next.parentNode === parent) {
          parent.insertBefore(header, next)
          parent.insertBefore(table, next)
        } else {
          parent.appendChild(header)
          parent.appendChild(table)
        }
        resultGroup.remove()
      }
      this._distanceTable = null
      if (this.distanceResultVisible) this.layout.setCollapsed('bottom', true)
      this.distanceResultVisible = false
      this._distanceWasVisible = false
    },

    /**
     * 爆管 / 开挖两家结果弹窗同构（BurstAnalysisPop / ExcavationAnalysisPop）：
     * .pop-body 里操作行之后依次是 .resultPanel 结果头（含导出）、指标行
     * （阀门数 / 开挖面积与土方量）、.property-panel-color 结果表。把这三块
     * 原节点搬到底部属性表，保留插件的导出与表格行事件；操作按钮仍留在
     * 右侧面板。显隐 = isShow 且有结果行：新结果自动展开，清除（插件清空
     * 数据）或关弹窗自动收起。配置见 RESULT_DOCKS。
     */
    dockPopResult (key) {
      const conf = RESULT_DOCKS[key]
      this.releasePopResult(key)
      const plugin = this.$refs[conf.popRef]
      const host = this.$refs[conf.hostRef]
      if (!plugin || !host || this._isBeingDestroyed) return
      const start = plugin.$el.querySelector('.pop-body > .resultPanel')
      if (!start) return
      const parent = start.parentNode
      const next = start.nextSibling
      const nodes = []
      for (let node = start; node; node = node.nextSibling) if (node.nodeType === 1) nodes.push(node)
      const group = document.createElement('div')
      group.className = conf.groupClass
      host.appendChild(group)
      nodes.forEach(node => group.appendChild(node))
      const entry = { nodes, parent, next, group, watchs: [] }
      if (!this._popResults) this._popResults = {}
      this._popResults[key] = entry
      const sync = () => {
        const visible = !!plugin.isShow && Array.isArray(plugin[conf.dataKey]) && plugin[conf.dataKey].length > 0
        if (visible === this[conf.visibleKey]) return
        this[conf.visibleKey] = visible
        this.layout.setCollapsed('bottom', !visible)
      }
      entry.watchs = [
        plugin.$watch('isShow', () => this.$nextTick(sync)),
        plugin.$watch(conf.dataKey, () => this.$nextTick(sync), { deep: true })
      ]
      sync()
    },

    /** 切换工具或离页前归还 Vue 所属节点，让插件按自己的生命周期销毁。 */
    releasePopResult (key) {
      const conf = RESULT_DOCKS[key]
      const entry = this._popResults && this._popResults[key]
      if (entry) {
        entry.watchs.forEach(stop => stop())
        if (entry.next && entry.next.parentNode === entry.parent) {
          entry.nodes.forEach(node => entry.parent.insertBefore(node, entry.next))
        } else {
          entry.nodes.forEach(node => entry.parent.appendChild(node))
        }
        entry.group.remove()
        delete this._popResults[key]
      }
      if (this[conf.visibleKey]) this.layout.setCollapsed('bottom', true)
      this[conf.visibleKey] = false
    },

    dockBurstResult () { this.dockPopResult('burst') },
    releaseBurstResult () { this.releasePopResult('burst') },
    dockExcavationResult () { this.dockPopResult('excavation') },
    releaseExcavationResult () { this.releasePopResult('excavation') },

    /** 插件异步显示出图时将结果窗居中；同一显示周期只定位一次，用户拖动不受影响。 */
    syncSectionPopupPosition () {
      const root = this.$el
      const popups = root && this.activeSectionMode ? Array.from(root.querySelectorAll('.pop')) : []
      const isVisible = popup => popup.getClientRects().length && window.getComputedStyle(popup).display !== 'none'
      const popup = popups.find(item => item.classList.contains('bottom-table') && isVisible(item)) || popups.find(isVisible)
      const visible = !!popup
      if (!visible) {
        this._sectionPopupWasVisible = false
        return
      }
      if (this._sectionPopupWasVisible) return
      this._sectionPopupWasVisible = true
      this.$nextTick(() => {
        if (popup.isConnected && popup.getClientRects().length) this.centerSectionResultPopup(popup)
      })
    },

    centerSectionResultPopup (popup) {
      const rect = popup.getBoundingClientRect()
      const pageRect = this.$el.getBoundingClientRect()
      const style = window.getComputedStyle(popup)
      const scaleX = rect.width / popup.offsetWidth
      const scaleY = rect.height / popup.offsetHeight
      if (!scaleX || !scaleY) return
      const dx = pageRect.left + (pageRect.width - rect.width) / 2 - rect.left
      const dy = pageRect.top + (pageRect.height - rect.height) / 2 - rect.top
      const right = parseFloat(style.right) || 0
      const bottom = parseFloat(style.bottom) || 0
      popup.style.setProperty('right', `${right - dx / scaleX}px`, 'important')
      popup.style.setProperty('bottom', `${bottom - dy / scaleY}px`, 'important')
    },

    /** 插件没有开放拖动配置，宿主委托标题栏事件，兼容异步出图和重新出图。 */
    startSectionResultDrag (event) {
      if (event.button !== 0 || this._sectionResultDrag) return
      const target = event.target
      if (!target || !target.closest) return
      const title = target.closest('.bottom-table-title, .pop-header, .pop-title, .pop-title-bar')
      const resultPopup = title && title.closest('.pop')
      if (!resultPopup || !this.$el.contains(resultPopup) || !this.activeSectionMode) return
      if (target.closest('.pop-title-btn, button, a, input, select, textarea, [role="button"]')) return

      const dragPopup = resultPopup
      const dragRect = dragPopup.getBoundingClientRect()
      if (!dragPopup.offsetWidth || !dragPopup.offsetHeight) return
      const style = window.getComputedStyle(dragPopup)
      const pageRect = this.$el.getBoundingClientRect()
      const bounds = {
        left: Math.max(0, pageRect.left),
        top: Math.max(0, pageRect.top),
        right: Math.min(window.innerWidth, pageRect.right),
        bottom: Math.min(window.innerHeight, pageRect.bottom)
      }
      this._sectionResultDrag = {
        popup: dragPopup,
        title,
        pointerId: event.pointerId,
        startX: event.clientX,
        startY: event.clientY,
        right: parseFloat(style.right) || 0,
        bottom: parseFloat(style.bottom) || 0,
        rect: dragRect,
        bounds,
        // client 坐标是屏幕像素，right / bottom 是画布像素，必须按轴换算。
        scaleX: dragRect.width / dragPopup.offsetWidth,
        scaleY: dragRect.height / dragPopup.offsetHeight,
        titleHeight: title.getBoundingClientRect().height
      }
      event.preventDefault()
      event.stopPropagation()
      try { title.setPointerCapture(event.pointerId) } catch (error) { /* window 监听兜底 */ }
      window.addEventListener('pointermove', this.moveSectionResultDrag, { passive: false })
      window.addEventListener('pointerup', this.endSectionResultDrag)
      window.addEventListener('pointercancel', this.endSectionResultDrag)
      window.addEventListener('blur', this.endSectionResultDrag)
      window.addEventListener('resize', this.endSectionResultDrag)
    },

    moveSectionResultDrag (event) {
      const state = this._sectionResultDrag
      if (!state || event.pointerId !== state.pointerId) return
      if (!state.popup.isConnected) return this.endSectionResultDrag()
      event.preventDefault()
      const { rect, bounds } = state
      // 放得下时保留完整窗口；窗口大于视口时，至少保留可抓取的标题栏。
      const visibleWidth = Math.min(rect.width, bounds.right - bounds.left, 80)
      const fitsWidth = rect.width <= bounds.right - bounds.left
      const minX = fitsWidth ? bounds.left - rect.left : bounds.left + visibleWidth - rect.right
      const maxX = fitsWidth ? bounds.right - rect.right : bounds.right - visibleWidth - rect.left
      const visibleHeight = rect.height <= bounds.bottom - bounds.top ? rect.height : state.titleHeight
      const minY = bounds.top - rect.top
      const maxY = Math.max(minY, bounds.bottom - visibleHeight - rect.top)
      const dx = Math.min(Math.max(event.clientX - state.startX, minX), maxX)
      const dy = Math.min(Math.max(event.clientY - state.startY, minY), maxY)
      // 原定位带 !important，内联也需同优先级；只移动锚点，保留插件原生图幅。
      state.popup.style.setProperty('right', `${state.right - dx / state.scaleX}px`, 'important')
      state.popup.style.setProperty('bottom', `${state.bottom - dy / state.scaleY}px`, 'important')
    },

    endSectionResultDrag (event) {
      const state = this._sectionResultDrag
      if (!state) return
      if (event && event.type.indexOf('pointer') === 0 && event.pointerId !== state.pointerId) return
      this._sectionResultDrag = null
      window.removeEventListener('pointermove', this.moveSectionResultDrag)
      window.removeEventListener('pointerup', this.endSectionResultDrag)
      window.removeEventListener('pointercancel', this.endSectionResultDrag)
      window.removeEventListener('blur', this.endSectionResultDrag)
      window.removeEventListener('resize', this.endSectionResultDrag)
      try { state.title.releasePointerCapture(state.pointerId) } catch (error) { /* 捕获可能已自动释放 */ }
    },

    /**
     * 把插件渲染的五枚统计类型入口（.analyse-pipe）搬进 __plugin-parking
     * 停靠区隐藏保存：浮层入口不再出现在页头 / 面板里。搬移前只清停靠区
     * （不能清整个容器——容器里还有本组件自己渲染的类型按钮）。
     * ★ 引擎重渲染会重新生成按钮：由 MutationObserver 触发本方法重搬。
     */
    collectTypeButtons () {
      const engineHost = this.$refs.engineHost
      const parking = this.$refs.pluginParking
      if (!engineHost || !parking) return false
      const buttons = engineHost.querySelectorAll('.analyse-pipe')
      if (!buttons.length) return false
      parking.innerHTML = ''
      buttons.forEach((btn) => parking.appendChild(btn))
      return true
    },

    /** 轮询 + MutationObserver 双保险：引擎异步渲染 / 重渲染出新按钮时再搬 */
    startTypeButtonCollector () {
      if (this._btnCollectTimer || this._btnObserver) return
      let tries = 0
      this._btnCollectTimer = setInterval(() => {
        if (this.collectTypeButtons() || ++tries > 20) {
          clearInterval(this._btnCollectTimer)
          this._btnCollectTimer = null
        }
      }, 300)
      const engineHost = this.$refs.engineHost
      if (engineHost && window.MutationObserver) {
        this._btnObserver = new window.MutationObserver(() => this.collectTypeButtons())
        this._btnObserver.observe(engineHost, { childList: true, subtree: true })
      }
    },

    /**
     * 自绘类型按钮 → 直接走插件的总线契约打开对应统计弹窗：
     * 五个弹窗各自 $on 以配置键命名的事件（gjfdanalyse / msfdanalyse /
     * czanalyse / gjanalyse / xzanalyse），payload === true 显示、false 隐藏
     * （UMD 已证实）。插件浮层按钮的点击最终也是发同一批事件，这里直接发，
     * 绕开对插件按钮节点（混淆、有嵌套包裹）的依赖。
     * ★ 五个弹窗压平后都是面板全幅且互不排斥，先收上一枚再开当前这枚；
     *   再点同一枚 = 收起。
     */
    openTypePop (item) {
      if (this.activePopEvent === item.event) {
        this.$bus.$emit(item.event, false)
        this.activePopEvent = ''
        return
      }
      if (this.activePopEvent) {
        this.$bus.$emit(this.activePopEvent, false)
      }
      this.$bus.$emit(item.event, true)
      this.activePopEvent = item.event
    },

    /**
     * GIS 配置接口返回的是场景功能树，业务组可能多层嵌套、也可能没有
     * nodetype 标记。整树按 componentname 摊平，避免只扫固定模块名时漏掉
     * 插件配置，导致对应引擎和结果弹窗被 v-if 一起挡掉。
     */
    loadPipeConfig () {
      const sysConfig = this.$store.getters.sysConfig || {}
      const map = {}
      const walk = (nodes) => {
        const items = Array.isArray(nodes)
          ? nodes
          : (nodes && typeof nodes === 'object' ? Object.keys(nodes).map((key) => nodes[key]) : [])
        items.forEach((item) => {
          if (!item || typeof item !== 'object') return
          const componentName = item.componentname || item.componentName
          if (componentName) map[String(componentName)] = item
          if (item.children) walk(item.children)
        })
      }
      walk(sysConfig)

      // 有些旧配置的 componentname 仅大小写不同，统一补成页面使用的标准键。
      const findComponent = (name) => {
        const target = name.toLowerCase()
        const key = Object.keys(map).find((item) => item.toLowerCase() === target)
        return key ? map[key] : null
      }
      ;[
        'PipeStatistics', 'SectionalAnalysis', 'PipeMark',
        'CoordinateLabel', 'DeleteLabel', 'DistanceAnalysis', 'CoverageAnalysis',
        'FlowDirectionAnalysis', 'BurstAnalysis', 'ExcavationAnalysis',
        'xzanalyse', 'gjanalyse', 'czanalyse', 'gjfdanalyse', 'msfdanalyse'
      ].forEach((name) => {
        const config = findComponent(name)
        if (config) map[name] = config
      })
      if (map.deletelable && !map.DeleteLabel) map.DeleteLabel = map.deletelable
      // ★ 标注三件套兜底（用户实测：配置树里这三个键常对不上，标注管理整个哑火）。
      //   GIS 配置里这三个节点的 ServerURL/DataURL 本来就是空（库里实测 {} / null），
      //   插件表单的接口全走 window._CONFIG.VUE_DATA_JAVA_URL（backend-service）——
      //   配置节点只是引擎/弹窗的「挂载门票」，缺了就用最小配置补齐。
      //   另：库里「删除标注」的组件名是小写 deletelable，前端按 DeleteLabel 取，补别名。
      const labelFallbacks = ['PipeMark', 'CoordinateLabel', 'DeleteLabel']
      labelFallbacks.forEach((key) => {
        if (!map[key]) {
          map[key] = { componentname: key, name: key === 'PipeMark' ? '管线标注' : key === 'CoordinateLabel' ? '坐标标注' : '删除标注', ServerURL: '', DataURL: '', children: [] }
        }
      })
      this.pipePopConfig = map
      this.pipeConfig = map.PipeStatistics || null
      this.sectionConfig = map.SectionalAnalysis || null
    },

    /**
     * 复位全部已接引擎的 checked 与子状态（keepKey 对应的引擎 / 工具保留）。
     * 不动 activeTool——右面板的挂载由各 toggle 流程自己管理。
     */
    resetEngineStates (keepKey) {
      // 管线统计的对话框强收（不 gated 在 pipeActive 上——开态失真时会漏收，
      // 真机复现过统计标题叠在断面对话框上）
      if (keepKey !== 'pipeline') {
        const engine = this.$refs.pipeStatisticsEngine
        try { if (engine && engine.checked) engine.cancelChecked() } catch (error) { /* 地图未就绪时复位失败可忽略 */ }
        this.pipeActive = false
        this.hidePluginFloat('管线统计')
      }
      ;['pipeMark', 'coordinateLabel', 'deleteLabel', 'sectional', 'cover', 'flow', 'burst', 'excavation'].forEach((key) => {
        if (key === keepKey) return
        const engine = this.$refs[key + 'Engine']
        try { if (engine && engine.checked) engine.cancelChecked() } catch (error) { /* 地图未就绪时复位失败可忽略 */ }
        // 插件使用 $once 接总线，重复关闭会消耗尚未打开的监听，直接同步公开弹窗状态。
        if (key === 'pipeMark' || key === 'coordinateLabel') this.syncLabelPopup(key, false)
      })
      // 埋深标注 / 配套估算的拾取模式（页面自实现）随其它引擎一起复位
      if (keepKey !== 'depthLabel' && this._depthLabelHandler) this.stopDepthLabelPick()
      if (keepKey !== 'estimate' && this._estimateDrawer) {
        this.stopEstimateDraw()
        this.clearEstimateDrawing()
      }
      this.activeLabelTool = ''
      // 断面已画的剖面随其它引擎一起清掉
      if (keepKey !== 'sectional') {
        const sectional = this.$refs.sectionalEngine
        try { if (sectional && typeof sectional.cleanProfile === 'function') sectional.cleanProfile() } catch (error) { /* 忽略 */ }
      }
      // 断面模式（横 / 纵）随其它引擎一起复位
      if (keepKey !== 'sectional') this.activeSectionMode = ''
      // 打开中的统计弹窗发 false 复位：弹窗宿主随 v-if 卸载，但内部开态
      // 还在，不复位下次进入会直接铺开
      if (this.activePopEvent) {
        this.$bus.$emit(this.activePopEvent, false)
        this.activePopEvent = ''
      }
    },

    /** 插件引擎激活契约：btnClick() 激活前会调 $parent.cancelAll()。
     *  只复位引擎与子状态，不动 activeTool——右面板挂载/收起由
     *  toggle 流程自己管理（先挂宿主再 btnClick 的顺序不能反，见
     *  地图管理页同名注释）。 */
    cancelAll () {
      this.resetEngineStates(null)
    },

    /** 复位除指定工具外的全部已接引擎 + 收起其它工具的面板 */
    closeOtherTools (keepKey) {
      this.resetEngineStates(keepKey)
      if (keepKey !== 'pipeline' && this.activeTool === 'pipeline') this.activeTool = ''
      if (keepKey !== 'label' && this.activeTool === 'label') this.activeTool = ''
    },

    /**
     * 标注管理的四枚功能按钮：
     *   管线标注 / 坐标标注 —— road 式引擎（btnClick 进 / 退地图标注模式），
     *   再点同一枚 = 退出；表单弹窗由引擎经总线拉起；
     *   埋深标注 —— 页面自实现（toggleDepthLabel，插件无此组件）；
     *   清除标注 —— 一键清空全部标注（旧系统 labelManager.clearLabel 的
     *   语义），通过各标注对象 windowClose 同时清理浮层和渲染监听。
     */
    toggleLabelTool (item) {
      if (item.key === 'depthLabel') {
        this.toggleDepthLabel()
        return
      }
      if (item.key === 'deleteLabel') {
        // 删除引擎是逐个点选删除模式，全量清除应调用标注对象自己的关闭方法。
        this.resetEngineStates('')
        const cleared = this.clearDepthLabels() + this.clearPluginLabelOverlays()
        this.$bus.$emit('showPipeMarkPop', false)
        this.$bus.$emit('showLabelPop', false)
        if (cleared) this.$screenToast.success('已清除标注 ' + cleared + ' 处')
        else this.$screenToast.info('当前没有可清除的标注')
        return
      }
      // 管线标注 / 坐标标注：road 式引擎（表单弹窗由引擎经总线拉起）
      const engine = this.$refs[item.key + 'Engine']
      if (!engine) {
        this.$screenToast.info('「' + item.label + '」未配置数据源，请在 GIS 功能配置「管线管理」里配置后使用')
        return
      }
      if (typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含「' + item.label + '」组件，待插件升级后接入')
        return
      }
      if (this.activeLabelTool === item.key) {
        // 再点同一枚 = 退出标注模式
        try { engine.btnClick() } catch (error) { /* 与开启同款兜底 */ }
        this.syncLabelPopup(item.key, false)
        this.activeLabelTool = ''
        return
      }
      this.resetEngineStates(item.key)
      if (item.key === 'pipeMark') {
        this.patchPipeMarkUrls()
        this.wrapPipeMarkSureButton()
      }
      try {
        engine.btnClick()
      } catch (error) {
        // 引擎进标注模式要访问 window.viewer.scene：?map=0 预览或
        // Cesium 未就绪时会抛错，兜住并复位，避免卡片亮着但实际没生效
        try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
        this.$screenToast.info('地图未就绪，暂不可用')
        return
      }
      this.activeLabelTool = engine.checked ? item.key : ''
      this.$nextTick(() => {
        if (this.activeLabelTool === item.key) this.syncLabelPopup(item.key, true)
      })
    },

    /**
     * 管线标注弹窗打开时按 dataurl（格式「[名称_]图层树id_FeatureClassID」）取
     * 树 id 去中台 metaJsonByTreeId 查该图层的库表连接，再据此拉字段表。
     * GIS 功能配置里存的树 id（e9a523d0…）是旧场景的，中台查不到会返回
     * Index: 0, Size: 0，字段表出不来；弹窗自带的接口路径还少了 ByTreeId。
     * 这里按当前图层树把 line / point / well 换成真实的「管线 / 管点」节点
     * id（各类管线库表结构相同，字段表只取一次做模板），并修正接口路径。
     */
    patchPipeMarkUrls () {
      const popup = this.$refs.pipeMarkPop
      const tree = getLayerTreePop()
      if (!popup || !popup.url || !tree || !Array.isArray(tree.treeData) || !tree.treeData.length) return
      // 节点名形如「线上-管线-中水管线 / 线上-管线-中水管点」，都带「管线-」前缀，
      // 按结尾匹配才能区分管线 / 管点 / 管井
      const findNode = (suffixWord) => {
        let hit = null
        const walk = (nodes) => {
          (nodes || []).some((node) => {
            if (node.nodetype !== 'group' && typeof node.name === 'string' && node.name.slice(-suffixWord.length) === suffixWord) { hit = node; return true }
            if (node.children) walk(node.children)
            return !!hit
          })
        }
        walk(tree.treeData)
        return hit
      }
      const line = findNode('管线')
      const point = findNode('管点')
      if (!line && !point) return
      // 插件按最后一个「_」切出树 id，没有下划线会切成空串，所以始终带上 FeatureClassID 后缀
      const suffix = (url) => { const s = String(url || ''); const i = s.lastIndexOf('_'); return i >= 0 ? s.slice(i) : '' }
      popup.url.sourceurl = '/app/basicinfo/metaJsonByTreeId'
      if (line) popup.url.line = line.id + (suffix(popup.url.line) || '_' + line.id)
      if (point) {
        popup.url.point = point.id + (suffix(popup.url.point) || '_' + point.id)
        // 图层树里没有单独的管井图层时，管井页签复用管点表
        const well = findNode('管井') || point
        popup.url.well = well.id + (suffix(popup.url.well) || '_' + well.id)
      }
    },

    /** 通过公开方法补齐一次性总线监听已消耗的情况，保留插件的标注实现。 */
    syncLabelPopup (key, shown) {
      const popup = this.$refs[key + 'Pop']
      if (!popup) return
      if (shown) {
        if (!popup.isShow && typeof popup.showPop === 'function') popup.showPop()
      } else {
        if (typeof popup.closeLabel === 'function') popup.closeLabel()
        popup.isShow = false
      }
    },

    toggleToolByKey (key) {
      if (key === 'pipeline') {
        this.togglePipeline()
        return
      }
      if (key === 'sectionH' || key === 'sectionV') {
        // 横 / 纵断面：同一枚 SectionalAnalysis 引擎的两种 startDraw 模式
        this.toggleSectional(key === 'sectionH' ? 'horizontal' : 'vertical')
        return
      }
      if (key === 'clearance') {
        this.toggleClearance()
        return
      }
      if (key === 'cover') {
        this.toggleCover()
        return
      }
      if (key === 'flow') {
        this.toggleFlow()
        return
      }
      if (key === 'burst') {
        this.toggleBurst()
        return
      }
      if (key === 'excavation') {
        this.toggleExcavation()
        return
      }
      if (key === 'estimate') {
        this.toggleEstimate()
        return
      }
      this.closeOtherTools(key)
      this.activeTool = this.activeTool === key ? '' : key
    },

    /** 横 / 纵断面共用插件引擎，卡片负责自动选择内嵌模式项；再点退出。 */
    toggleSectional (mode) {
      if (mode === 'vertical') {
        this.toggleVerticalProfile()
        return
      }
      this.toggleHorizontalSection()
    },

    /** 横断面分析：SectionalAnalysis，右侧无面板，直接在地图上画切线 */
    toggleHorizontalSection () {
      const engine = this.$refs.sectionalEngine
      if (!engine) {
        this.$screenToast.info('「横断面分析」未配置数据源，请在 GIS 功能配置「管线管理 → 断面分析」里配置后使用')
        return
      }
      if (typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含断面分析组件，待插件升级后接入')
        return
      }
      if (this.activeSectionMode && this.activeSectionMode !== 'horizontal') {
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeSectionMode = ''
      }
      if (this.activeSectionMode === 'horizontal') {
        // 再点同一枚 = 退出：复位引擎
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeSectionMode = ''
        this.activeTool = ''
        return
      }
      this.resetEngineStates('sectional')
      try {
        // 从插件模式清单选择横断面。结果浮层保留，右侧旧操作面板由样式隐藏。
        engine.btnClick()
        let tries = 0
        const timer = setInterval(() => {
          const btn = this.findSectionalModeButton(engine, '横断面分析')
          if (btn || ++tries > 25) {
            clearInterval(timer)
            if (btn) {
              btn.click()
              this.$screenToast.info('横断面分析：请在地图上画一条切线（点两个点）')
            } else {
              this.$screenToast.info('已进入断面分析，如未开始绘制请稍候重试')
            }
            this.hidePluginFloat('断面分析')
            this.activeSectionMode = 'horizontal'
            this.activeTool = 'sectionH'
          }
        }, 200)
      } catch (error) {
        this.$screenToast.info('地图未就绪，暂不可用')
      }
    },

    /** 纵断面分析：复用断面分析插件，自动点击其「纵断面分析」模式项。 */
    toggleVerticalProfile () {
      const engine = this.$refs.sectionalEngine
      if (!engine || !this.sectionConfig) {
        this.$screenToast.info('「纵断面分析」未配置数据源，请在 GIS 功能配置「管线管理 → 断面分析」里配置后使用')
        return
      }
      if (typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含断面分析组件，待插件升级后接入')
        return
      }
      if (this.activeSectionMode && this.activeSectionMode !== 'vertical') {
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeSectionMode = ''
      }
      if (this.activeSectionMode === 'vertical') {
        // 再点同一枚 = 退出：复位纵断面引擎并收面板
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeSectionMode = ''
        this.activeTool = ''
        return
      }
      this.resetEngineStates('sectional')
      try {
        engine.btnClick()
        let tries = 0
        const timer = setInterval(() => {
          const btn = this.findSectionalModeButton(engine, '纵断面分析')
          if (btn || ++tries > 25) {
            clearInterval(timer)
            if (btn) {
              btn.click()
              this.$screenToast.info('纵断面分析：请在地图上点击一条管线')
            } else {
              this.$screenToast.info('已打开断面分析，如未进入纵断面请稍候重试')
            }
            this.hidePluginFloat('断面分析')
            this.activeSectionMode = 'vertical'
            this.activeTool = 'sectionV'
          }
        }, 200)
      } catch (error) {
        this.$screenToast.info('地图未就绪，暂不可用')
      }
    },

    /**
     * 埋深标注（页面自实现，参照旧系统 soilLabel.js 的逻辑）：
     * 进拾取模式 → 点管线 → 读 QSMS / ZZMS 属性 → 在管线首末端点各画一个
     * 文字标注。旧系统用点号查管点层拿起止坐标；新系统管线本身就是折线，
     * 直接取折线首末顶点（取不到时退化到拾取点）。再点一次按钮 = 退出。
     */
    toggleDepthLabel () {
      if (this.activeLabelTool === 'depthLabel') {
        this.stopDepthLabelPick()
        this.activeLabelTool = ''
        return
      }
      this.resetEngineStates('depthLabel')
      try {
        this.startDepthLabelPick()
      } catch (error) {
        this.$screenToast.info('地图未就绪，暂不可用')
        return
      }
      this.activeLabelTool = 'depthLabel'
      this.$screenToast.info('埋深标注：请在地图上点击一条管线')
    },

    startDepthLabelPick () {
      const Cesium = window.Cesium
      const viewer = window.viewer
      if (!Cesium || !viewer || !viewer.scene) throw new Error('map not ready')
      if (this._depthLabelHandler) this.stopDepthLabelPick()
      // S3M 图层加载时 selectEnabled=false，pickPosition 不会产生选中集；
      // 插件各分析弹窗 showPop 时都会打开它，这里同款（退出时关回去）
      if (window.localDataManager) window.localDataManager.setLayersIfSelected(true)
      this._depthLabelHandler = new Cesium.ScreenSpaceEventHandler(viewer.scene.canvas)
      this._depthLabelHandler.setInputAction((movement) => {
        this.handleDepthPick(movement.position)
      }, Cesium.ScreenSpaceEventType.LEFT_CLICK)
    },

    stopDepthLabelPick () {
      this._depthPickSequence = (this._depthPickSequence || 0) + 1
      if (window.localDataManager) window.localDataManager.setLayersIfSelected(false)
      if (this._depthLabelHandler) {
        try { this._depthLabelHandler.destroy() } catch (error) { /* 已销毁则忽略 */ }
        this._depthLabelHandler = null
      }
    },

    async handleDepthPick (position) {
      const viewer = window.viewer
      const requestId = this._depthPickSequence = (this._depthPickSequence || 0) + 1
      const current = () => requestId === this._depthPickSequence && this.activeLabelTool === 'depthLabel' && !this._isBeingDestroyed
      try {
        let picked3 = null
        // 与插件管线标注同样的顺序：pickPosition 触发 SuperMap 的选择更新，再读选中图层 / 选中集；
        // scene.pick 只在没有 S3M 选中集时用来读普通实体的 properties / 折线顶点
        try { picked3 = viewer.scene.pickPosition(position) } catch (error) { /* 继续检查普通实体 */ }
        const layers = viewer.scene.layers || viewer.scene._layers
        const layer = layers && typeof layers.getSelectedLayer === 'function' && layers.getSelectedLayer()
        const selection = layer && typeof layer.getSelection === 'function' && layer.getSelection()
        let info = { props: null, endpoints: null }
        if (!selection || !selection.length) {
          let picked = null
          try { picked = viewer.scene.pick(position) } catch (error) { /* 非实体对象 */ }
          info = this.extractPickInfo(picked)
        }
        let depth = readDepth(info.props)
        let row = null
        // S3M 图层属性 + 中台 / JNI 服务属性行合并取值（queryPipeMarkRow），本场景图层没有内嵌属性
        if (depth.start === null && depth.end === null && selection && selection.length) {
          row = await this.queryPipeMarkRow(layer, Number(selection[0]))
          if (!current()) return
          depth = readDepth(row)
        }
        if (depth.start === null && depth.end === null && depth.single === null) {
          if (!selection || !selection.length) {
            this.$screenToast.info('未选中管线对象，请点击管线本体')
            return
          }
          const keys = row ? Object.keys(row) : []
          this.$screenToast.info('图层「' + (layer.name || '') + '」的属性里没有 QSMS / ZZMS 字段' +
            (keys.length ? '（已有字段：' + keys.slice(0, 10).join(', ') + (keys.length > 10 ? '…' : '') + '）' : '（未取到属性）'))
          return
        }
        // 管点只有单一埋深字段：在拾取点标一条「埋深：X」
        if (depth.start === null && depth.end === null) {
          if (!picked3) picked3 = viewer.camera.pickEllipsoid(position, viewer.scene.globe.ellipsoid)
          if (!picked3) {
            this.$screenToast.info('未能读取对象坐标，埋深标注失败')
            return
          }
          this.addDepthLabelEntity(picked3, '埋深：' + depth.single + '米')
          return
        }
        if (info.endpoints) {
          if (depth.start !== null) this.addDepthLabelEntity(info.endpoints[0], '起点埋深：' + depth.start + '米')
          if (depth.end !== null) this.addDepthLabelEntity(info.endpoints[1], '终点埋深：' + depth.end + '米')
          return
        }
        if (!picked3) picked3 = viewer.camera.pickEllipsoid(position, viewer.scene.globe.ellipsoid)
        if (!picked3) {
          this.$screenToast.info('未能读取管线坐标，埋深标注失败')
          return
        }
        // S3M 没有暴露折线顶点时合并为一条，避免两段文字在同一位置互相遮盖。
        const text = []
        if (depth.start !== null) text.push('起点埋深：' + depth.start + '米')
        if (depth.end !== null) text.push('终点埋深：' + depth.end + '米')
        this.addDepthLabelEntity(picked3, text.join('\n'))
      } catch (error) {
        if (current()) this.$screenToast.info('管线属性读取失败：' + ((error && error.message) || '请检查分析服务是否启动'))
      }
    },

    /**
     * 从拾取结果里读属性与折线首末顶点：
     *   属性 —— entity.properties（PropertyBag）优先，3D Tiles 要素走
     *           getProperty；字段名做大小写 / 中文名兜底；
     *   顶点 —— entity.polyline.positions（其它渲染方式拿不到则 null）。
     */
    extractPickInfo (picked) {
      const Cesium = window.Cesium
      const target = picked && typeof picked.getProperty === 'function'
        ? picked : (picked && (picked.id || picked.primitive)) || picked
      let props = null
      if (target && typeof target.getProperty === 'function') {
        props = {}
        const names = ['QSMS', 'qsms', 'ZZMS', 'zzms', 'QSDH', 'ZZDH', '起点埋深', '终点埋深',
          'crzdbh', 'CRZDBH', '出让宗地编号', '宗地编号', 'dkmc', 'DKMC', '地块名称',
          'crj', 'CRJ', 'crzj', 'CRZJ', '出让金', '出让金（亿元）', '出让金(亿元)']
        if (typeof target.getPropertyNames === 'function') {
          try { names.push(...target.getPropertyNames()) } catch (error) { /* 旧版插件只支持按名读取 */ }
        }
        ;[...new Set(names)].forEach((n) => {
          try { props[n] = target.getProperty(n) } catch (error) { /* 忽略 */ }
        })
      } else if (target && target.properties) {
        try {
          const bag = typeof target.properties.getValue === 'function'
            ? target.properties.getValue(Cesium.JulianDate.now())
            : target.properties
          props = bag && typeof bag === 'object' ? bag : null
        } catch (error) { props = null }
      }
      let endpoints = null
      if (target && target.polyline && target.polyline.positions && typeof target.polyline.positions.getValue === 'function') {
        try {
          const v = target.polyline.positions.getValue(Cesium.JulianDate.now())
          if (v && v.length >= 2) endpoints = [v[0], v[v.length - 1]]
        } catch (error) { endpoints = null }
      }
      return { props, endpoints }
    },

    /** 画一枚地图文字标注（Cesium Entity，禁深度测试保证不被管线盖住），返回实体 */
    addMapLabel (cartesian, text) {
      const Cesium = window.Cesium
      const viewer = window.viewer
      return viewer.entities.add({
        position: cartesian,
        label: {
          text: text,
          font: '16pt "Microsoft YaHei"',
          fillColor: Cesium.Color.fromCssColorString('#00c0ff'),
          outlineColor: Cesium.Color.BLACK,
          outlineWidth: 2,
          style: Cesium.LabelStyle.FILL_AND_OUTLINE,
          verticalOrigin: Cesium.VerticalOrigin.BOTTOM,
          pixelOffset: new Cesium.Cartesian2(0, -6),
          showBackground: true,
          backgroundColor: Cesium.Color.fromCssColorString('#001432'),
          backgroundPadding: new Cesium.Cartesian2(8, 6),
          // 旧实现把标注点 Z 抬高 4 米避免贴地；Cesium 里等价做法是禁深度测试
          disableDepthTestDistance: Number.POSITIVE_INFINITY
        }
      })
    },

    /** 画一枚埋深文字标注，实体 id 记入 _depthLabels 供「清除标注」清理 */
    addDepthLabelEntity (cartesian, text) {
      this._depthLabels.push(this.addMapLabel(cartesian, text).id)
    },

    /**
     * 管线标注拾取接管。插件的拾取分两条路：S3M 图层自带属性时直接拼文字；
     * 没有属性时兜底从**图层名**按「名称_树id_要素类id」切树 id 去中台查库表
     * 连接。本场景图层名是「oldid_树id」，切出来的是 oldid，中台查不到，插件就
     * 给 JNI 分析服务发了空请求体（500），标注永远出不来。
     * 这里包一层弹窗的「确定」：插件原逻辑照常注册监听，随后把 LEFT_CLICK 换成
     * 页面自己的拾取——按图层对象上的 treeid 查中台连接，再查属性行，按勾选
     * 字段出标注（标注登记到 window.labelCus，插件「清扫」与本页「清除标注」都能清）。
     */
    wrapPipeMarkSureButton () {
      const popup = this.$refs.pipeMarkPop
      if (!popup || popup.__pipeMarkSureWrapped) return
      popup.__pipeMarkSureWrapped = true
      const original = popup.sureButton
      popup.sureButton = () => {
        original.call(popup)
        this.$nextTick(() => this.replacePipeMarkPickHandler())
      }
    },

    replacePipeMarkPickHandler () {
      const Cesium = window.Cesium
      const handler = window.screenSpaceEventHandler
      if (!Cesium || !handler) return
      handler.removeInputAction(Cesium.ScreenSpaceEventType.LEFT_CLICK)
      handler.setInputAction(movement => this.handlePipeMarkPick(movement.position), Cesium.ScreenSpaceEventType.LEFT_CLICK)
    },

    async handlePipeMarkPick (position) {
      const popup = this.$refs.pipeMarkPop
      const scene = window.viewer && window.viewer.scene
      if (!popup || !scene) return
      const point = scene.pickPosition(position)
      const layers = scene._layers
      const layer = layers && typeof layers.getSelectedLayer === 'function' && layers.getSelectedLayer()
      const selection = layer && typeof layer.getSelection === 'function' && layer.getSelection()
      if (!layer || !selection || !selection.length) return
      const keysByType = { 0: popup.selectedRowKeys, 1: popup.selectedRowKeysGuandian, 2: popup.selectedRowKeysGuanjing }
      const keys = keysByType[String(layer.tiletype)] || popup.selectedRowKeys
      if (!keys || !keys.length) {
        this.$screenToast.info('请先勾选要标注的字段')
        return
      }
      try {
        const row = await this.queryPipeMarkRow(layer, Number(selection[0]))
        const text = keys
          .map((field) => field.name + '：' + pipeMarkFieldValue(row, field.value))
          .join('\n')
        if (!text) {
          this.$screenToast.info('未读取到管线属性')
          return
        }
        this.addPipeMarkOverlay(point, text)
      } catch (error) {
        this.$screenToast.info('管线属性读取失败：' + ((error && error.message) || '请检查分析服务是否启动'))
      }
    },

    /**
     * 管线标注浮框：与坐标标注同款（插件 CoordinateLabelPop 的「mylables pop2」
     * 结构 + 内联样式），并带上它的 scoped 属性让插件样式（含主题色、× 图标）
     * 直接生效；每帧把世界坐标投影到窗口坐标定位，相机拉远时隐藏。
     * 登记到 window.labelCus，插件「清扫」与本页「清除标注」都走 windowClose。
     */
    addPipeMarkOverlay (cartesian, text) {
      const Cesium = window.Cesium
      const viewer = window.viewer
      const scene = viewer.scene
      const SCOPE = 'data-v-610a94a8'
      const el = (className, cssText, parent) => {
        const node = document.createElement('div')
        if (className) node.className = className
        node.setAttribute(SCOPE, '')
        if (cssText) node.style.cssText = cssText
        if (parent) parent.appendChild(node)
        return node
      }
      const root = el('mylables pop2', '', viewer.cesiumWidget.container)
      // 配色取自运行时插件坐标标注（主题橙 #f39451）
      const theme = 'rgb(243, 148, 81)'
      const box = el('', `border:3px solid ${theme};border-radius:10px;overflow:hidden;background:linear-gradient(rgba(28, 67, 91, 0.9) 50%, rgba(43, 51, 91, 0.72) 80%)`, root)
      const close = el('pop-close', '', box)
      const body = el('pop-body2', 'min-height:10px;text-align:left;padding-right:30px', box)
      const span = document.createElement('span')
      span.setAttribute(SCOPE, '')
      span.textContent = text
      body.appendChild(span)
      el('', `background:${theme};width:3px;height:100px;margin-top:-15px`, root)
      const dot = el('', `width:28px;height:28px;border-radius:14px;border:2px solid ${theme};background:rgba(243, 148, 81, 0.3);margin-left:-14px;padding-top:5px`, root)
      el('', `width:14px;height:14px;border-radius:7px;background:${theme};margin-left:5px`, dot)

      const scratch = new Cesium.Cartesian2()
      const postRender = () => {
        if (!root.style) return
        Cesium.SceneTransforms.wgs84ToWindowCoordinates(scene, cartesian, scratch)
        root.style.bottom = (scene.canvas.height - scratch.y - 14) + 'px'
        root.style.left = scratch.x + 'px'
        root.style.display = viewer.camera.positionCartographic.height > 20000 ? 'none' : 'block'
      }
      scene.postRender.addEventListener(postRender)
      postRender()

      const entry = { obj: { windowClose: () => {
        root.remove()
        scene.postRender.removeEventListener(postRender)
        const list = window.labelCus
        const index = Array.isArray(list) ? list.indexOf(entry) : -1
        if (index >= 0) list.splice(index, 1)
      } } }
      if (!Array.isArray(window.labelCus)) window.labelCus = []
      window.labelCus.push(entry)
      close.addEventListener('click', () => entry.obj.windowClose())
      return entry
    },

    /**
     * 取一根管线/管点的属性行（键统一大写）。S3M 自带属性与后端查询合并：
     * 本场景图层没有内嵌属性或字段不全，所以两边都查，后端结果优先；
     * 都拿不到时返回已取到的部分（可能为空对象），由调用方判断字段。
     */
    async queryPipeMarkRow (layer, oid) {
      let row = {}
      try {
        const attributes = await layer.getAttributesById([oid])
        const values = attributes && (Array.isArray(attributes.values) ? attributes.values : (Array.isArray(attributes) ? attributes : null))
        if (values && values.length) {
          values.forEach((item) => { if (item && item.name !== undefined) row[String(item.name).toUpperCase()] = item.value })
        }
      } catch (error) { /* S3M 无属性，走后端查询 */ }
      if (!layer.treeid) {
        if (Object.keys(row).length) return row
        throw new Error('当前图层缺少树 id，无法定位库表')
      }
      const meta = unwrapBody(await getAction('/app/basicinfo/metaJsonByTreeId', { id: layer.treeid, flag: false }))
      if (!meta || Number(meta.code) !== 200 || !meta.result) {
        if (Object.keys(row).length) return row
        throw new Error('中台未找到该图层的库表信息')
      }
      const dataset = meta.result.Datasets && meta.result.Datasets[0]
      const featureClass = dataset && dataset.FeatureClasses && dataset.FeatureClasses[0]
      const conn = meta.result.DBConectionString || {}
      if (!featureClass || !conn.Database) {
        if (Object.keys(row).length) return row
        throw new Error('中台返回的图层库表信息不完整')
      }
      const stripGuid = (value) => String(value || '').replace(/[{}]/g, '').toLowerCase()
      const body = unwrapBody(await axios({
        url: '/bussQuery/getPropValueByCondition',
        method: 'post',
        baseURL: window._CONFIG.VUE_DATA_JAVA_URL,
        data: {
          database: conn.Database,
          datasetName: dataset.DatasetName,
          datasourceID: stripGuid(meta.result.DatasourceID),
          datasourceType: conn.DatasourceType,
          featureClassID: stripGuid(featureClass.FeatureClassID),
          oid,
          port: conn.Port,
          pwd: conn.Pwd,
          server: conn.Server,
          tableName: String(featureClass.TableName || '').replace(/_[^_]*$/, ''),
          user: conn.User,
          sqlString: 'OID=' + oid,
          pipeType: String(layer.tiletype === undefined ? '0' : layer.tiletype)
        }
      }))
      const rows = body && body.data && body.data.rows
      if (!body || Number(body.code) !== 200 || !Array.isArray(rows) || !rows.length) {
        if (Object.keys(row).length) return row
        throw new Error('分析服务未返回该对象的属性')
      }
      Object.keys(rows[0]).forEach((key) => { row[key.toUpperCase()] = rows[0][key] })
      return row
    },

    /** 清除全部自绘埋深标注，返回数量（供「清除标注」按钮 toast） */
    clearDepthLabels () {
      const viewer = window.viewer
      const count = this._depthLabels.length
      if (viewer) {
        this._depthLabels.forEach((id) => {
          try { viewer.entities.removeById(id) } catch (error) { /* 忽略 */ }
        })
      }
      this._depthLabels = []
      return count
    },

    /**
     * 按标题隐藏插件手动挂到 body 层的浮层（断面模式面板 / 管线统计
     * 对话框等）：插件浮层的根节点是 body 直接子级（或浅层挂载），
     * 引擎宿主的 display:none 管不到它们。查找规则：body 子级里含目标
     * 标题、且**不含 .analysis-screen**（排除本页自己的卡片文案）的
     * 元素置 display:none。
     */
    hidePluginFloat (label) {
      let hidden = 0
      Array.prototype.forEach.call(document.body.children, (el) => {
        if ((el.textContent || '').indexOf(label) === -1) return
        if (el.querySelector && el.querySelector('.analysis-screen')) return
        if (el.style.display !== 'none') {
          el.style.display = 'none'
          hidden++
        }
      })
      return hidden
    },
    clearPluginLabelOverlays () {
      return clearPluginLabels(window)
    },

    /**
     * 开挖分析（ExcavationAnalysis 引擎 + ExcavationAnalysisPop 结果
     * 弹窗）：点卡片 → 引擎 btnClick 进入开挖拾取模式 → 在地图上拾取 →
     * 结果弹窗展示。再点同一枚卡片 = 退出（关弹窗 + 复位引擎）。
     * ★ 事件名双拼写并存（showExcavatePop / showExcatatePop，插件历史
     *   拼写变体），开合都双发，命中其一即可。
     */
    toggleExcavation () {
      if (!this.pipePopConfig.ExcavationAnalysis) {
        this.$screenToast.info('「开挖分析」未配置数据源，请在 GIS 功能配置「管线管理 → 开挖分析」里配置后使用')
        return
      }
      const engine = this.$refs.excavationEngine
      if (!engine || typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含开挖分析组件，待插件升级后接入')
        return
      }
      if (this.activeTool === 'excavation') {
        // 再点同一枚 = 退出：关结果弹窗并复位引擎
        this.$bus.$emit('showExcavatePop', false)
        this.$bus.$emit('showExcatatePop', false)
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeTool = ''
        return
      }
      this.resetEngineStates('excavation')
      // 先切 activeTool 挂载结果弹窗，下一拍再让引擎进拾取模式
      this.activeTool = 'excavation'
      this.$nextTick(() => {
        try {
          engine.btnClick()
        } catch (error) {
          // 引擎进开挖模式要访问 window.viewer.scene：?map=0 预览或
          // Cesium 未就绪时会抛错，兜住并复位，避免卡片亮着但实际没生效
          try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
          if (this.activeTool === 'excavation') this.activeTool = ''
          this.$screenToast.info('地图未就绪，暂不可用')
        }
      })
    },

    /**
     * 爆管分析（BurstAnalysis 引擎 + BurstAnalysisPop 结果弹窗）：
     * 点卡片 → 引擎 btnClick 进入爆管拾取模式 → 在地图上拾取爆管点 →
     * 关阀方案与影响分析经 showBurstPop 总线事件拉起弹窗展示。
     * 再点同一枚卡片 = 退出（关弹窗 + 复位引擎）。
     */
    toggleBurst () {
      if (!this.pipePopConfig.BurstAnalysis) {
        this.$screenToast.info('「爆管分析」未配置数据源，请在 GIS 功能配置「管线管理 → 爆管分析」里配置后使用')
        return
      }
      const engine = this.$refs.burstEngine
      if (!engine || typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含爆管分析组件，待插件升级后接入')
        return
      }
      if (this.activeTool === 'burst') {
        // 再点同一枚 = 退出：关结果弹窗并复位引擎
        this.$bus.$emit('showBurstPop', false)
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeTool = ''
        return
      }
      this.resetEngineStates('burst')
      // 先切 activeTool 挂载结果弹窗，下一拍再让引擎进拾取模式
      this.activeTool = 'burst'
      this.$nextTick(() => {
        try {
          engine.btnClick()
        } catch (error) {
          // 引擎进爆管模式要访问 window.viewer.scene：?map=0 预览或
          // Cesium 未就绪时会抛错，兜住并复位，避免卡片亮着但实际没生效
          try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
          if (this.activeTool === 'burst') this.activeTool = ''
          this.$screenToast.info('地图未就绪，暂不可用')
        }
      })
    },

    /**
     * 流向分析（FlowDirectionAnalysis 引擎 + FlowDirectionAnalysisPop
     * 结果弹窗）：点卡片 → 引擎 btnClick 进入流向拾取模式 → 在地图上
     * 拾取管线 → 结果经 showFlowDirectionAnalysisPop 总线事件拉起弹窗
     * 展示。再点同一枚卡片 = 退出（关弹窗 + 复位引擎）。
     */
    toggleFlow () {
      if (!this.pipePopConfig.FlowDirectionAnalysis) {
        this.$screenToast.info('「流向分析」未配置数据源，请在 GIS 功能配置「管线管理 → 流向分析」里配置后使用')
        return
      }
      const engine = this.$refs.flowEngine
      if (!engine || typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含流向分析组件，待插件升级后接入')
        return
      }
      if (this.activeTool === 'flow') {
        // 再点同一枚 = 退出：关结果弹窗并复位引擎
        this.$bus.$emit('showFlowDirectionAnalysisPop', false)
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeTool = ''
        return
      }
      this.resetEngineStates('flow')
      // 先切 activeTool 挂载结果弹窗，下一拍再让引擎进拾取模式
      this.activeTool = 'flow'
      this.$nextTick(() => {
        try {
          engine.btnClick()
        } catch (error) {
          // 引擎进流向模式要访问 window.viewer.scene：?map=0 预览或
          // Cesium 未就绪时会抛错，兜住并复位，避免卡片亮着但实际没生效
          try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
          if (this.activeTool === 'flow') this.activeTool = ''
          this.$screenToast.info('地图未就绪，暂不可用')
        }
      })
    },

    /**
     * 覆土分析（CoverageAnalysis 引擎 + CoverageAnalysisPop 结果弹窗）：
     * 点卡片 → 引擎 btnClick 进入覆土拾取模式 → 在地图上拾取管线 →
     * 结果经 showCoveragePop 总线事件拉起弹窗展示。再点同一枚卡片 =
     * 退出（关弹窗 + 复位引擎）。
     */
    toggleCover () {
      if (!this.pipePopConfig.CoverageAnalysis) {
        this.$screenToast.info('「覆土分析」未配置数据源，请在 GIS 功能配置「管线管理 → 覆土分析」里配置后使用')
        return
      }
      const engine = this.$refs.coverEngine
      if (!engine || typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含覆土分析组件，待插件升级后接入')
        return
      }
      if (this.activeTool === 'cover') {
        // 再点同一枚 = 退出：关结果弹窗并复位引擎
        this.$bus.$emit('showCoveragePop', false)
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeTool = ''
        return
      }
      this.resetEngineStates('cover')
      // 先切 activeTool 挂载结果弹窗，下一拍再让引擎进拾取模式
      this.activeTool = 'cover'
      this.$nextTick(() => {
        try {
          engine.btnClick()
        } catch (error) {
          // 引擎进覆土模式要访问 window.viewer.scene：?map=0 预览或
          // Cesium 未就绪时会抛错，兜住并复位，避免卡片亮着但实际没生效
          try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
          if (this.activeTool === 'cover') this.activeTool = ''
          this.$screenToast.info('地图未就绪，暂不可用')
        }
      })
    },

    /**
     * 净距分析（DistanceAnalysis 引擎 + DistanceAnalysisPop 结果弹窗）：
     * 点卡片 → 引擎 btnClick 进入净距拾取模式 → 在地图上拾取管线 →
     * 结果经 showDistancePop 总线事件拉起弹窗展示。再点同一枚卡片 =
     * 退出（关弹窗 + 复位引擎）。
     */
    toggleClearance () {
      if (!this.pipePopConfig.DistanceAnalysis) {
        this.$screenToast.info('「净距分析」未配置数据源，请在 GIS 功能配置「管线管理 → 净距分析」里配置后使用')
        return
      }
      const engine = this.$refs.clearanceEngine
      if (!engine || typeof engine.btnClick !== 'function') {
        this.$screenToast.info('当前 stargis-function 包未包含净距分析组件，待插件升级后接入')
        return
      }
      if (this.activeTool === 'clearance') {
        // 再点同一枚 = 退出：关结果弹窗并复位引擎
        this.$bus.$emit('showDistancePop', false)
        try { if (engine.checked) engine.cancelChecked() } catch (error) { /* 忽略 */ }
        this.activeTool = ''
        return
      }
      this.resetEngineStates('clearance')
      // 先切 activeTool 挂载结果弹窗，下一拍再让引擎进拾取模式
      this.activeTool = 'clearance'
      this.$nextTick(() => {
        try {
          engine.btnClick()
        } catch (error) {
          // 引擎进净距模式要访问 window.viewer.scene：?map=0 预览或
          // Cesium 未就绪时会抛错，兜住并复位，避免卡片亮着但实际没生效
          try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
          if (this.activeTool === 'clearance') this.activeTool = ''
          this.$screenToast.info('地图未就绪，暂不可用')
        }
      })
    },

    /**
     * 成熟度图层开关（互斥，同旧系统按钮语义）：点一层 = 显示它并隐藏
     * 其它成熟度图层；再点同一枚 = 全部隐藏。
     * ★ 图层显隐调用接入点（TODO）：图层服务接入后，在此调用地图的
     *   图层显隐 API 传入 item.code（参照 HomeLayerTree 的图层勾选 /
     *   插件 LayerTree 的显隐接口），下方 UI 状态翻转保持不变。
     */
    toggleMaturityLayer (item) {
      this.activeMaturityLabel = this.activeMaturityLabel === item.label ? '' : item.label
      // TODO：图层显隐 API 接入点——
      //   this.activeMaturityLabel 即当前应显示的图层标识（'' = 全隐藏）
    },

    /**
     * 配套估算（页面自实现，复刻旧版 ptgsAnalysis.html / spaceQuery.js 的道路配套费
     * 算法）：点卡片进入绘制，沿道路画一个闭合范围 → 所画的每条边当作一条道路
     * （长度 = 边长）列在右面板 → 识别范围所在行政区并取该区的配套费系数 →
     * 出「预估配套费」区间（改等级 / 改系数即时重算，系数可保存到业务库）；
     * 再点卡片 = 退出并清掉图形与结果。
     * 绘制交互复用 drawPolygon.js（「添加地块」的绘制引擎）。
     */
    toggleEstimate () {
      if (this.activeTool === 'estimate') {
        this.cancelEstimateDraw()
        this.activeTool = ''
        return
      }
      this.resetEngineStates('estimate')
      this.activeTool = 'estimate'
      this.loadEstimatePtfy()
      if (!this.estimateDistrictLayerId) {
        this.$screenToast.info('未配置行政区界：请在 GIS 功能配置「查询统计 → 空间查询」里配置后使用')
      }
      try {
        this.startEstimateDraw()
      } catch (error) {
        this.$screenToast.info('地图未就绪，暂不可用')
      }
    },

    startEstimateDraw () {
      const viewer = window.viewer
      if (!viewer || !viewer.scene) throw new Error('map not ready')
      this.stopEstimateDraw()
      this.clearEstimateDrawing()
      this.estimateRoads = []
      this.estimateDistrict = ''
      this.estimatePtfy = null
      this.estimateMessage = ''
      this.estimateDrawing = true
      this._estimateDrawer = startDraw(viewer, { onFinish: () => this.finishEstimateDraw() })
    },

    stopEstimateDraw () {
      this.estimateDrawing = false
      if (this._estimateDrawer) {
        // 引擎 stop 只收回自己绘制中的预览面与监听（幂等）
        this._estimateDrawer.stop()
        this._estimateDrawer = null
      }
    },

    /** 「清除」：结束绘制并清掉图形与结果，停留在配套估算面板。 */
    cancelEstimateDraw () {
      this.stopEstimateDraw()
      this.clearEstimateDrawing()
      this.estimateRoads = []
      this.estimateDistrict = ''
      this.estimatePtfy = null
      this.estimateMessage = ''
    },

    /** 各行政区划的配套费系数（业务库 land_estimate_ptfy），进入工具时读一次。 */
    async loadEstimatePtfy () {
      try {
        const res = await loadEstimatePtfyList()
        if (!res || !res.success) throw new Error((res && res.message) || '读取失败')
        const map = {}
        ;(res.result || []).forEach((row) => { if (row && row.xzqh) map[row.xzqh] = row.ptfy })
        this.estimatePtfyMap = map
        // 系数读取比识别行政区慢时，按已经识别出的行政区补上
        if (this.estimateDistrict && this.estimatePtfy === null) this.estimatePtfy = ptfyFor(map, this.estimateDistrict)
      } catch (error) {
        this.$screenToast.info('配套费系数读取失败：' + ((error && error.message) || '请检查业务服务'))
      }
    },

    /** 面板上的「保存」：把当前行政区划的系数存到业务库，各处共用。 */
    async saveEstimatePtfy () {
      const factor = Number(this.estimatePtfy)
      if (!this.estimateDistrict) {
        this.$screenToast.info('请先绘制范围，识别出行政区划后再保存')
        return
      }
      if (this.estimatePtfy === '' || this.estimatePtfy === null || !Number.isFinite(factor) || factor < 0) {
        this.$screenToast.info('请填写配套费系数（不能为负数）')
        return
      }
      this.estimateSaving = true
      try {
        const res = await saveEstimatePtfyValue({ xzqh: this.estimateDistrict, ptfy: factor })
        if (!res || !res.success) throw new Error((res && res.message) || '保存失败')
        this.$set(this.estimatePtfyMap, this.estimateDistrict, factor)
        this.$screenToast.info('已保存「' + this.estimateDistrict + '」的配套费系数')
      } catch (error) {
        this.$screenToast.info('配套费系数保存失败：' + ((error && error.message) || '请检查业务服务'))
      } finally {
        this.estimateSaving = false
      }
    },

    /**
     * 按所画范围识别行政区：行政区界图层取自「空间查询」的功能配置，
     * 查询走与地图管理空间查询同一个查询服务（VUE_DATA_SERVER_URL）。
     */
    async locateEstimateDistrict (ring) {
      const request = this._estimateLocateSequence = (this._estimateLocateSequence || 0) + 1
      const current = () => request === this._estimateLocateSequence && this.activeTool === 'estimate'
      this.estimateDistrict = ''
      this.estimatePtfy = null
      const layerId = this.estimateDistrictLayerId
      if (!layerId) {
        this.estimateMessage = '未配置行政区界，无法识别行政区划：请在 GIS 功能配置「查询统计 → 空间查询」里配置'
        return
      }
      this.estimateMessage = '正在识别所在行政区…'
      try {
        const meta = (await getAction('/app/basicinfo/metaJsonByClassId', { id: layerId, flag: true })).result
        const dataset = meta && meta.Datasets && meta.Datasets[0]
        const featureClass = dataset && dataset.FeatureClasses && dataset.FeatureClasses[0]
        if (!meta || !meta.DBConectionString || !featureClass) throw new Error('行政区界图层的库表信息不可用')
        const field = districtNameField(featureClass.FeatureFields)
        if (!field) throw new Error('行政区界图层没有行政区名称字段')
        const features = await this.queryDistrictFeatures(meta, ring)
        if (!current()) return
        const name = dominantDistrict(features, ring, field)
        if (!name) throw new Error('范围内没有识别到行政区，请确认行政区界图层覆盖该范围')
        this.estimateDistrict = name
        this.estimatePtfy = ptfyFor(this.estimatePtfyMap, name)
        this.estimateMessage = ''
      } catch (error) {
        if (current()) this.estimateMessage = '行政区识别失败：' + ((error && error.message) || '请检查查询服务')
      }
    },

    /** 查与范围相交的行政区要素（请求体与空间查询插件的数据源查询同款）。 */
    async queryDistrictFeatures (meta, ring) {
      const conn = meta.DBConectionString
      const dataset = meta.Datasets[0]
      const featureClass = dataset.FeatureClasses[0]
      const response = await fetch(window._CONFIG.VUE_DATA_SERVER_URL + '/stargis/rest/tasks/test/query', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          task: 'test',
          synchronize: true,
          inprocess: false,
          param: {
            subtask: 'query',
            datasource: {
              type: this.getDataBaseType(String(conn.DatasourceType)),
              database: conn.Database,
              instance: conn.Instance,
              host: conn.Server,
              port: parseInt(conn.Port),
              user: conn.User,
              pwd: conn.Pwd
            },
            dataset: dataset.DatasetName,
            featureclass: featureClass.TableName,
            where: '',
            returnCountOnly: false,
            returnGeometry: true,
            spatialRel: '',
            geometry: { rings: [ring] },
            inSR: { EPSG: 4326 },
            outSR: { EPSG: 4326 },
            resultOffset: 0,
            maxReturnCount: 50
          }
        })
      }).then(res => res.json())
      if (!response || response.vrcode !== 0) throw new Error((response && response.vrmsg) || '查询服务无响应')
      return (response.result && response.result.features) || []
    },

    /**
     * 画完（双击 / 右键）：所画图形的每条边当作一条道路（旧版对所画图形
     * GetSegment 逐段取长度），长度取两顶点间的地面长度。
     */
    finishEstimateDraw () {
      const drawer = this._estimateDrawer
      const geojson = drawer ? drawer.getGeoJSON() : null
      if (!geojson) return
      this.stopEstimateDraw()
      const Cesium = window.Cesium
      const groundDistance = (a, b) => new Cesium.EllipsoidGeodesic(
        Cesium.Cartographic.fromDegrees(a[0], a[1]),
        Cesium.Cartographic.fromDegrees(b[0], b[1])
      ).surfaceDistance
      const ring = parsePolygons(geojson.geojson)[0] || []
      this.renderEstimateDrawing(ring)
      this.estimateRoads = roadsFromRing(ring, groundDistance)
      this.locateEstimateDistrict(ring)
    },

    /**
     * 画完的范围留在地图上直到重新绘制 / 退出（绘制引擎 stop 时会收走自己
     * 绘制中的预览面）。样式同绘制中的预览面（drawPolygon.js：AQUA + 贴地，
     * clampToS3M 是定制构建的扩展，让图形同时贴在 3D Tiles 上）。
     */
    renderEstimateDrawing (ring) {
      const Cesium = window.Cesium
      const viewer = window.viewer
      if (!Cesium || !viewer || ring.length < 3) return
      const positions = ring.map(point => Cesium.Cartesian3.fromDegrees(point[0], point[1], 0))
      const drape = { clampToGround: true, clampToS3M: true }
      this._estimateEntities = [
        viewer.entities.add({
          polygon: Object.assign({
            hierarchy: new Cesium.PolygonHierarchy(positions),
            material: Cesium.Color.AQUA.withAlpha(0.35),
            perPositionHeight: false
          }, drape)
        }),
        viewer.entities.add({
          polyline: Object.assign({ positions: positions.concat([positions[0]]), width: 2, material: Cesium.Color.AQUA }, drape)
        })
      ]
    },

    clearEstimateDrawing () {
      const viewer = window.viewer
      if (viewer) (this._estimateEntities || []).forEach(entity => viewer.entities.remove(entity))
      this._estimateEntities = null
    },

    /**
     * 在 SectionalAnalysis 引擎的 DOM（及 body 层兜底）里找文案精确等于
     * 目标模式的叶子节点——模式面板里那两枚按钮的文本层；click 冒泡到
     * 绑定处理器的任意祖先。document 兜底搜索时排除本页子树（左面板
     * 的卡片文案与按钮同名，不能点错）。
     */
    findSectionalModeButton (engine, label) {
      // 模式按钮带图标（按钮内有 img/span 子元素），不能用「纯文本叶子」
      // 条件找——收集文案精确等于目标的所有元素，取**最内层**（没有任何
      // 匹配后代的）即按钮本体，click 冒泡触发绑定处理器。
      const collect = (root) => {
        const out = []
        if (!root || !root.querySelectorAll) return out
        root.querySelectorAll('button, div, span, a, p, li').forEach((node) => {
          if ((node.textContent || '').trim() === label) out.push(node)
        })
        return out
      }
      const pick = (matches, excludeMyPage) => {
        const scoped = excludeMyPage
          ? matches.filter((el) => {
            let p = el
            let mine = false
            while (p) {
              if (p.classList && (('' + p.className).indexOf('analysis-screen') > -1)) { mine = true; break }
              p = p.parentNode
            }
            return !mine
          })
          : matches
        const innermost = scoped.filter((el) => !scoped.some((m) => m !== el && el.contains(m)))
        return innermost[0] || null
      }
      const inEngine = pick(collect(engine && engine.$el), false)
      if (inEngine) return inEngine
      return pick(collect(document), true)
    },

    /**
     * 「管线统计」卡片 → 切换插件统计模式，并把状态同步回卡片。
     * 顺序遵循地图管理页的坑：先切 activeTool 挂载弹窗（弹窗的 $on
     * 监听在挂载后才注册），下一拍再让引擎发「开」事件。
     */
    togglePipeline () {
      if (!this.pipeConfig) {
        this.$screenToast.info('管线统计未配置数据源，请在 GIS 功能配置「管线管理 → 管线统计」里配置后使用')
        return
      }
      const engine = this.$refs.pipeStatisticsEngine
      if (!engine) {
        this.$screenToast.info('管线统计组件未就绪，请稍后再试')
        return
      }
      const turningOn = this.activeTool !== 'pipeline'
      this.closeOtherTools(turningOn ? 'pipeline' : null)
      if (!turningOn) {
        // 关闭：再走一次 btnClick（引擎内部走 cancelChecked 并发 false 收起弹窗）
        try { engine.btnClick() } catch (error) { /* 与开启同款兜底，见下 */ }
        this.pipeActive = false
        this.activeTool = ''
        return
      }
      this.activeTool = 'pipeline'
      this.$nextTick(() => {
        try {
          engine.btnClick()
        } catch (error) {
          // 引擎进入统计模式要访问 window.viewer.scene：?map=0 预览或
          // Cesium 还没就绪时会抛错，兜住并复位，避免「卡片亮着但实际没生效」
          try { if (engine.checked) engine.cancelChecked() } catch (ignored) { /* 复位失败不必再处理 */ }
          if (this.activeTool === 'pipeline') this.activeTool = ''
          this.$screenToast.info('地图未就绪，管线统计暂不可用')
          return
        }
        this.pipeActive = !!engine.checked
        if (!this.pipeActive && this.activeTool === 'pipeline') this.activeTool = ''
      })
    }
  }
}
</script>

<style scoped lang="less">
.analysis-screen {
  position: absolute;
  inset: 0;
  // 整页容器不拦截鼠标：地图必须保持可交互，各面板自己 stage-hit
  pointer-events: none;

  /* ---------------- 左右面板的定位包装（折叠 = 整块滑出屏幕） ----------------
   * 包装层铺满画布、内部保持设计稿绝对坐标不变；折叠时只位移这一层，
   * 里面几十条 absolute 规则一条都不用改。
   * ★ 必须 pointer-events:none（铺满画布的容器开 auto 会让地图点不到，
   *   AGENTS §3.6 第 4 条）；交互由面板与拖动条的 .stage-hit 重新打开。
   * ★ 位移是内联 transform（距离随面板宽度变），过渡写在这里。
   */
  &__left,
  &__right {
    position: absolute;
    inset: 0;
    pointer-events: none;
    transition: transform var(--screen-duration-slow) var(--screen-ease);
  }

  /* 左右面板的拖宽条：贴在面板内侧竖边（上下与面板对齐）
   * ★ 选择器带上 .stage-hit 提高优先级：ScreenResizeBar 自己的 scoped 规则
   *   写着 position: relative，两条同权重规则谁后生效取决于样式注入顺序，
   *   定位会被打回 relative（条会跑到包装层左上角）。多带一个类避免赌顺序。
   */
  &__left-resizer.stage-hit,
  &__right-resizer.stage-hit {
    position: absolute;
    top: 149px;
    bottom: 50px;
    z-index: 3;
  }

  &__left-resizer.stage-hit {
    // 30（面板左留白）+ 面板宽 − 6：条的 12px 中线正落在面板右边缘
    left: calc(30px + var(--panel-left-w, 400px) - 6px);
  }

  &__right-resizer.stage-hit {
    // 同理贴在面板左边缘（右面板贴的是屏幕右缘）
    right: calc(30px + var(--panel-right-w, 400px) - 6px);
  }

  /* ---------------- 右面板壳（与地图管理插件弹窗外壳同位） ---------------- */
  &__title-deco {
    position: absolute;
    right: 9px;
    top: 95px;
    // 设计稿 420 = 面板 400 + 20（面板 right 30、装饰 right 9）：
    // 面板可拖宽，装饰跟着伸缩，否则变宽后外侧会空一条
    width: calc(var(--panel-right-w, 400px) + 20px);
    height: 46px;
    pointer-events: none;
  }

  &__title {
    position: absolute;
    // 与地图管理右面板标题同一位置：文字右缘距右边界 83px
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

  // ★ 功能面板接入点：面板框（400×881，panel-right-bg 切图底）。
  //   接入时功能组件渲染在本容器内（引擎弹窗的深度覆盖适配照抄
  //   map/index.vue 的 __road-host / __spatial-host 写法）。
  &__host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 宽度由 panelLayout 下发（拖动内侧拖动条改变），底图随宽度拉伸
    width: var(--panel-right-w, 400px);
    background-image: url('~@/assets/screen-blue/panel-right-bg.png');
    background-repeat: no-repeat;
    background-size: 100% 100%;
  }

  // 插件结果表脱离右侧宿主后，填满底部属性表；滚动高度随面板拖高变化。
  &__analysis-results {
    position: relative;
    width: 100%;
    height: 100%;
    min-width: 0;
    pointer-events: auto;

    /deep/ .pop.bottom-table {
      position: absolute !important;
      top: 0 !important;
      right: 0 !important;
      bottom: 0 !important;
      left: 0 !important;
      width: 100% !important;
      height: 100% !important;
      min-width: 0 !important;
      min-height: 0 !important;
      padding: 0 0 28px !important;
      background: transparent !important;
      border: none !important;
      box-shadow: none !important;
      overflow: hidden;
    }

    // 外壳已有「属性表」标题，原标题栏仅保留导出和关闭操作。
    /deep/ .bottom-table-title {
      height: 30px !important;
      margin-bottom: 4px;
      background: transparent !important;
      font-size: 0;
      cursor: default;
      touch-action: auto;

      .pop-title-logo { display: none; }
      .pop-title-btn { font-size: 14px; }
    }

    /deep/ .ant-table-body {
      max-height: var(--coverage-table-height) !important;
      overflow: auto !important;
    }

    /deep/ .analysis-screen__statistics-result-group {
      display: flex;
      flex-direction: column;
      width: 100%;
      height: 100%;
      min-width: 0;
      overflow: hidden;

      // 去掉标题与空栅格，操作按钮按实际文字宽度靠右排列。
      > .resultPanel {
        display: flex;
        flex: 0 0 34px;
        justify-content: flex-end;
        align-items: center;
        gap: 12px;
        width: 100%;
        margin: 0;

        > .ant-col { width: auto !important; }
        > .ant-col:first-child,
        > .ant-col:empty { display: none; }
        .export-btn { width: auto; padding: 0 14px; white-space: nowrap; }
      }
      .resultPanel + div { flex: 1; min-height: 0; width: 100%; overflow: hidden; }
      .resultPanel + div > [id$="Panel"] {
        width: 100%;
        height: 100% !important;
        overflow: auto !important;

        .material-control { width: 100%; margin-top: 0 !important; }
        .row-div {
          display: flex;
          width: 100%;
          height: auto !important;
          min-height: 30px;
          margin: 0 !important;
        }
        .row-div > a-col,
        .row-div > .ant-col {
          display: block;
          flex: 1 1 0;
          width: auto !important;
          min-width: 0;
          float: none;
        }
        .row-div > a-col:empty { display: none; }
        .row-div .option-btn {
          width: 100% !important;
          height: auto;
          min-height: 30px;
          line-height: 30px;
        }
      }
      table { width: 100% !important; }
    }

    /deep/ .analysis-screen__statistics-chart {
      flex: 1;
      min-height: 0;
      width: 100%;
      overflow-x: hidden;
      overflow-y: auto;

      .pop.bottom-table {
        position: relative !important;
        height: var(--statistics-chart-height, 584px) !important;
        padding: 0 !important;
      }
      .bottom-table-title {
        cursor: default;
        touch-action: auto;
        .pop-title-btn { position: absolute; right: 8px; top: 6px; }
      }
    }

    /deep/ .analysis-screen__distance-result-group {
      width: 100%;
      height: 100%;
      overflow: hidden;
    }

    // 隐藏重复标题，保留右侧导出操作。
    /deep/ .analysis-screen__distance-result-group > .resultPanel > .ant-col-9 {
      visibility: hidden;
    }

    /deep/ .distance-control.property-panel-color {
      height: calc(100% - 34px) !important;
      overflow: hidden;
    }

    // 插件为右侧窄面板设置了固定列宽和空列，底部表格按四列均分宽度。
    /deep/ .distance-control.property-panel-color table {
      width: 100% !important;
    }

    /deep/ .distance-control.property-panel-color colgroup col:nth-child(-n+4) {
      width: 25% !important;
      min-width: 0 !important;
    }

    /deep/ .distance-control.property-panel-color colgroup col:nth-child(n+5) {
      display: none;
    }

    /deep/ .distance-control.property-panel-color .ant-table-body {
      max-height: var(--coverage-table-height) !important;
    }

    /* ---- 爆管 / 开挖分析：工具条 + 结果表 ----
     * 两家弹窗同构，分别把规则挂在 .burst-pop / .excatate-pop 下，节点搬出
     * 弹窗后失效，这里按原值复刻（stargis-function.css：.burst-pop
     * .burst-control … / .excatate-pop .excatate-control …）。
     * 布局用两行 grid：第一行 = 指标（靠左）+ 导出（靠右）同一条 34px
     * 工具条，第二行 = 结果表吃掉剩余全部高度。两个节点仍是插件原节点，
     * 只靠 grid-area 排位，不再搬 DOM。 */
    /deep/ .analysis-screen__burst-result-group,
    /deep/ .analysis-screen__excavation-result-group {
      display: grid;
      grid-template-rows: 34px minmax(0, 1fr);
      grid-template-columns: minmax(0, 1fr) auto;
      width: 100%;
      height: 100%;
      min-width: 0;
      overflow: hidden;

      > .burst-control,
      > .excatate-control {
        padding: 6px;
        background: rgba(0, 0, 0, 0.2);
        .textColor { color: #fff; }
        .result-btn { line-height: 22px; margin-left: -5px; }
        .resultbtn-this { margin-top: -5px; line-height: 28px; border: none; margin-left: -5px; }
        .imgresbtn { margin-top: -5px; }
      }

      // 导出：去「分析结果」标题与空栅格，贴工具条右端（同管线统计口径）
      > .resultPanel {
        grid-row: 1;
        grid-column: 2;
        display: flex;
        justify-content: flex-end;
        align-items: center;
        gap: 12px;
        height: 34px;
        margin: 0;
        padding: 0 10px 0 0;
        background: transparent;

        > .ant-col {
          flex: 0 0 auto !important;
          width: auto !important;
          max-width: none !important;
          float: none;
        }
        > .ant-col-9 { display: none; }
        .export-btn { width: auto; padding: 0 14px; white-space: nowrap; }
      }

      // 指标（阀门计数 / 开挖面积与土方量）：插件为窄面板写了负边距、
      // 行内高和一列空栅格；工具条里各条指标横向排开、整体靠左
      > .burst-control:not(.resultPanel):not(.property-panel-color),
      > .excatate-control:not(.resultPanel):not(.property-panel-color) {
        grid-row: 1;
        grid-column: 1;
        display: flex;
        align-items: center;
        gap: 28px;
        min-width: 0;
        height: 34px;
        padding: 0 10px;
        background: transparent;

        .row-div {
          display: flex;
          align-items: center;
          width: auto !important;
          height: 34px !important;
          margin: 0 !important;
          white-space: nowrap;
        }
        // antd 栅格列带 flex-basis / max-width / float，只改 width 压不住，
        // 要整列改成按内容自适应
        .row-div > .ant-col {
          flex: 0 0 auto !important;
          width: auto !important;
          max-width: none !important;
          float: none;
        }
        .row-div > .ant-col:empty { display: none; }
        .option-btn {
          margin: 0 !important;
          line-height: 34px !important;
          border: none;
          cursor: default;
        }
      }

      // 结果表：吃掉剩余高度；插件内联 450px 固定高，滚动交给 .ant-table-body
      // （跨两列用 longhand 写：Less 会把 "1 / -1" 当除法算成 -1）
      > .property-panel-color {
        grid-row: 2;
        grid-column-start: 1;
        grid-column-end: -1;
        height: auto !important;
        min-height: 0;
        padding: 0 6px 6px;
        overflow: hidden;

        table { width: 100% !important; }
        .ant-table-body { max-height: var(--coverage-table-height) !important; }
        .ant-table-thead > tr > th,
        .ant-table-tbody > tr > td { white-space: nowrap; }
      }
    }

    // 关阀表三列均分；第 4 列「中心点 X_Y」是插件定位用的 colSpan=0 隐藏辅助列
    /deep/ .analysis-screen__burst-result-group > .property-panel-color {
      colgroup col:nth-child(-n+3) { width: 33.33% !important; min-width: 0 !important; }
      colgroup col:nth-child(n+4),
      .ant-table-thead > tr > th:nth-child(n+4),
      .ant-table-tbody > tr > td:nth-child(n+4) { display: none; }
    }

    // 开挖结果表四列均分；第 5/6 列「中心点 X_Y / 图层名称」是隐藏辅助列
    /deep/ .analysis-screen__excavation-result-group > .property-panel-color {
      colgroup col:nth-child(-n+4) { width: 25% !important; min-width: 0 !important; }
      colgroup col:nth-child(n+5),
      .ant-table-thead > tr > th:nth-child(n+5),
      .ant-table-tbody > tr > td:nth-child(n+5) { display: none; }
    }
  }

  &__coverage-empty {
    margin: 0;
    color: var(--screen-text-mute);
    font-size: var(--screen-font-sm);
  }

  /* ---------------- 管线统计：引擎宿主 + 老式浮层壳压平 ----------------
   * 引擎闲置时只剩一个老工具栏按钮壳，整块藏掉（is-idle）；激活后引擎
   * 自画的表单/面板与五个统计结果弹窗都在本面板框内。
   * 五类弹窗（property / diameter / material / diameterSect / depthSect）
   * 的根元素都是老工作台 .pop 壳（300px 宽、青色内辉光、旧标题栏、
   * .pop-left/.pop-right 绝对定位），与右面板完全不搭——统一改成：
   * 铺满面板框、去自带底色和辉光、旧标题栏零高、关闭钮挪到面板右上角。
   * 写法与 map/index.vue 的 __road-host / __spatial-host 一致，必须
   * !important 压制 stargis-function.css 的同名规则。 */
  &__engine-host {
    position: absolute;
    right: 30px;
    top: 149px;
    bottom: 50px;
    // 与 __host 同一个宽度变量：引擎表单与结果弹窗要一起跟着变宽
    width: var(--panel-right-w, 400px);
    pointer-events: none;

    &.is-idle {
      display: none;
    }

    // 断面模式激活时提到面板壳（__host）之上：断面对话框要在空壳上方可见
    &.is-front {
      z-index: 5;
    }

    // 出图浮层挂在引擎子树里；断面绘制期间隐藏旧操作窗和模式清单，保留结果图。
    &.is-front /deep/ .list-section {
      display: none !important;
    }

    // 引擎自带的老工具栏按钮壳（.measure-line-btn：「断面分析」+ 图标），
    // 在右面板里与画布层标题重复，断面模式下同样隐藏；出图浮层不在它内部。
    &.is-front /deep/ .measure-line-btn {
      display: none !important;
    }

    &.is-front /deep/ .pop:not(.bottom-table) {
      display: none !important;
    }
  }

  // ★ 断面出图浮层（.pop.bottom-table）专属定位：保持插件原生尺寸
  //   （1024×720 结果面板），锚到 __engine-host（面板框）右下、属性条
  //   上方——与旧工作台「视口右下 bottom:100 / right:50」同位；本宿主
  //   右缘在视口右-30、下缘在视口下-50，故 right/bottom 各补 30/50。
  //   压平规则已按 :not(.bottom-table) 豁免它。
  &__engine-host /deep/ .pop.bottom-table {
    top: auto !important;
    left: auto !important;
    right: 20px !important;
    bottom: 50px !important;
    width: auto !important;
    height: auto !important;
    pointer-events: auto !important;
  }

  /deep/ .pop .bottom-table-title,
  /deep/ .pop .pop-header,
  /deep/ .pop .pop-title,
  /deep/ .pop .pop-title-bar {
    cursor: move;
    touch-action: none;
    user-select: none;

    .pop-title-btn {
      cursor: pointer;
    }
  }

  // ★ 断面模式清单（PopSectionList 弹层的 .list-section，横断 / 纵断
  //   两个模式项）：插件锚 top:-80px 到老工具栏按钮上方，本页引擎宿主
  //   顶在 149 → 清单会顶进页头（与统计类型入口同类坑，真机已复现过）
  //   ——改锚到面板框内部、标题装饰下方。
  &__engine-host /deep/ .list-section {
    top: 60px !important;
    right: 8px !important;
  }

  // ★ 断面出图浮层（.pop.bottom-table，1024×720 结果面板 + 导出/关闭）
  //   也带 .pop 类——下面的压平规则把它按 :not(.bottom-table) 豁免：
  //   400px 面板装不下 1024px 出图，压平会把图片挤爆。专属定位规则见
  //   本段之后。
  &__host /deep/ .pop:not(.bottom-table),
  &__engine-host /deep/ .pop:not(.bottom-table) {
    position: absolute !important;
    top: 0 !important;
    left: 0 !important;
    right: 0 !important;
    bottom: 0 !important;
    width: 100% !important;
    height: 100% !important;
    min-height: 0 !important;
    background: transparent !important;
    box-shadow: none !important;
    border: none !important;
  }

  // 旧标题栏压成零高（不是 display:none——关闭钮是它的子元素且自身
  // 绝对定位，压缩 header 不影响它的位置）
  &__host /deep/ .pop-header,
  &__engine-host /deep/ .pop:not(.bottom-table) .pop-header {
    height: 0 !important;
    overflow: visible;
    background: transparent !important;
  }

  // 旧标题（logo 图 + 文字）与画布层「管线统计」标题重复，隐藏
  &__host /deep/ .pop-title,
  &__engine-host /deep/ .pop:not(.bottom-table) .pop-title {
    display: none !important;
  }

  // 关闭钮保留：贴面板右上角（点它经弹窗内部逻辑同步回卡片状态）
  &__host /deep/ .pop-close,
  &__engine-host /deep/ .pop:not(.bottom-table) .pop-close {
    position: absolute !important;
    top: 6px !important;
    right: 6px !important;
    z-index: 5;
  }

  // 内容区铺满面板剩余高度；插件原样式把 .pop-body 写死 min-height:354px，
  // 统计内容一多只能在固定高度里滚，这里改成纵向吃满剩余空间
  // __host 的弹窗内容区顶部让出功能按钮条的高度：__type-buttons 在
  // top:198（面板顶 149 + 49），管线统计三行 / 标注管理两行，底缘约在
  // 面板内 173px 处——插件工具条（管线/管点/管井…）与统计表单都从
  // 按钮条下方开始排，互不遮挡；内容超高走 .pop-body 自身的纵向滚动。
  // __engine-host 的对话框（管线统计工作台）不加让位，保持原生排布。
  &__host /deep/ .pop-body {
    width: 100% !important;
    min-height: 0 !important;
    max-height: 100% !important;
    overflow-y: auto !important;
    padding: 6px 10px !important;
  }

  // 有类型按钮条的模式（管线统计 / 标注管理）：弹窗内容从按钮条下方
  // 开始（按钮条 top:198、高约 173px）；净距等无按钮条的模式内容顶格
  &__host.has-typestrip /deep/ .pop-body {
    padding-top: 174px !important;
  }

  &__engine-host /deep/ .pop-body {
    width: 100% !important;
    min-height: 0 !important;
    max-height: 100% !important;
    overflow-y: auto !important;
    padding: 6px 10px !important;
  }

  // 图层树/控制面板辅助类（.diameter-layertree-pop 等）只带 z-index，
  // 跟随上面的 .pop 压平规则即可，无需单独覆盖

  // 五个统计弹窗的「收起态入口按钮」壳（.analyse-pipe，带标题的浮层按钮）：
  // 弹窗就挂在本面板子树里，若其收起壳用 fixed 行内定位会顶到页头（真机
  // 已复现）。这里只藏 __host 内不带 .pop 的 .analyse-pipe——弹窗打开后的
  // 面板根带 .pop（走上面的压平规则正常显示），引擎内容在 __engine-host
  // 不受影响；body 层浮层入口由文件末尾的全局规则负责。
  &__host /deep/ .analyse-pipe:not(.pop) {
    display: none !important;
  }

  // ★ 五个统计类型入口（.analyse-pipe：管径分段 / 埋深分段 / 材质分类 /
  //   管径分类 / 点性质分类）由插件手动挂到 body 层——真机验证它们落在
  //   视口右上角页头区，scoped /deep/ 够不着，本文件末尾的全局样式块负责
  //   收敛（见文件底部说明）。

  // ★ 五枚统计类型入口：本组件自绘按钮（栅格两列、宽度占满），点击经
  //   openTypePop 直接发总线事件打开对应统计弹窗；容器自身穿透点击，
  //   按钮本体恢复 pointer-events。
  &__type-buttons {
    position: absolute;
    top: 198px;
    right: 44px;
    // 面板内缩进 14×2 → 宽度 = 面板宽 − 28（400 → 372，与设计稿一致）；
    // right:44 保持不变，面板拖宽时按钮条跟着一起变宽
    width: calc(var(--panel-right-w, 400px) - 28px);
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 8px;
    pointer-events: none;
  }

  &__type-btn {
    height: 36px;
    padding: 0 10px;
    font-size: var(--screen-font-sm);
    line-height: 34px;
    color: #ffffff;
    text-align: left;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    background: linear-gradient(180deg, rgba(0, 120, 220, 0.55), rgba(0, 50, 120, 0.65));
    border: 1px solid rgba(0, 216, 255, 0.45);
    cursor: pointer;
    pointer-events: auto;
  }

  &__type-btn:hover {
    border-color: #00d8ff;
    box-shadow: 0 0 8px rgba(0, 216, 255, 0.4);
  }

  // 成熟度分析（预留面板）：图层开关列表
  &__maturity-list {
    padding: 4px 2px;
  }

  &__maturity-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8px 2px;
  }

  &__maturity-label {
    font-size: var(--screen-font-sm);
    color: var(--screen-text-sub, #82c6ff);
  }

  &__maturity-empty {
    padding: 20px 4px;
    font-size: var(--screen-font-sm);
    color: var(--screen-text-mute, #4a7396);
    text-align: center;
  }

  // 配套估算（预留面板 → 已实现）：结果展示
  &__estimate {
    padding: 4px 2px;
  }

  &__estimate-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8px 2px;
    font-size: var(--screen-font-sm);

    span {
      color: var(--screen-text-sub, #82c6ff);
    }

    b {
      color: #ffffff;
      font-weight: 500;
      text-align: right;
    }
  }

  &__estimate-interval {
    margin-top: 10px;
    padding: 12px 10px;
    text-align: center;
    background: linear-gradient(180deg, rgba(0, 120, 220, 0.4), rgba(0, 50, 120, 0.5));
    border: 1px solid rgba(0, 216, 255, 0.5);

    span {
      display: block;
      font-size: var(--screen-font-sm);
      color: var(--screen-text-sub, #82c6ff);
    }

    b {
      display: block;
      margin-top: 6px;
      font-size: 20px;
      font-weight: 500;
      color: #ffffff;
      text-shadow: 0 0 10px rgba(0, 216, 255, 0.6);
    }

    i {
      font-style: normal;
      font-size: var(--screen-font-sm);
      color: var(--screen-text-sub, #82c6ff);
      margin-left: 4px;
    }
  }

  &__estimate-note {
    margin: 10px 2px 0;
    font-size: 12px;
    color: var(--screen-text-mute, #4a7396);
  }

  // 配套估算：原生下拉 / 数字输入换成面板同款深底亮字，占满标签右侧
  &__estimate-input {
    flex: 1;
    min-width: 0;
    margin-left: 10px;
    padding: 4px 8px;
    font-size: var(--screen-font-sm);
    color: #ffffff;
    background: rgba(0, 50, 120, 0.65);
    border: 1px solid rgba(0, 216, 255, 0.45);
    border-radius: 0;
    outline: none;

    &:focus {
      border-color: #00d8ff;
    }

    // 没识别出行政区划前不能填系数（不知道要存到哪个区）
    &:disabled {
      opacity: 0.5;
    }

    // 数字输入的上下微调钮是浅灰小方块，在深色面板上很突兀，去掉（系数直接键入）
    &::-webkit-outer-spin-button,
    &::-webkit-inner-spin-button {
      margin: 0;
      -webkit-appearance: none;
    }

    // 展开后的选项列表不继承深色底（Windows 下是白底），需单独指定
    option {
      color: #ffffff;
      background: #062a55;
    }
  }

  // 「绘制图形」「清除」并排
  &__estimate-actions {
    display: flex;
    gap: 8px;
    margin-top: 8px;
  }

  &__estimate-btn {
    flex: 1;
    min-width: 0;
    padding: 7px 0;
    font-size: var(--screen-font-sm);
    color: #ffffff;
    background: linear-gradient(180deg, rgba(0, 120, 220, 0.55), rgba(0, 50, 120, 0.65));
    border: 1px solid rgba(0, 216, 255, 0.45);
    cursor: pointer;

    &:hover {
      border-color: #00d8ff;
      box-shadow: 0 0 8px rgba(0, 216, 255, 0.4);
    }
  }

  // 系数右侧的「保存」：不占满，紧贴输入框
  &__estimate-save {
    flex: none;
    margin-left: 8px;
    padding: 4px 10px;
    font-size: var(--screen-font-sm);
    color: #ffffff;
    background: linear-gradient(180deg, rgba(0, 120, 220, 0.55), rgba(0, 50, 120, 0.65));
    border: 1px solid rgba(0, 216, 255, 0.45);
    cursor: pointer;

    &:hover {
      border-color: #00d8ff;
    }
  }

  &__estimate-btn:disabled,
  &__estimate-save:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }

  // 识别状态 / 失败原因（如未配置行政区界）
  &__estimate-message {
    margin: 8px 2px 0;
    font-size: var(--screen-font-sm);
    color: rgb(243, 148, 81);
  }

  // 所画范围的各条边 = 道路列表：名称 / 长度 / 等级下拉
  &__estimate-table {
    width: 100%;
    margin-top: 10px;
    font-size: var(--screen-font-sm);
    border-collapse: collapse;

    th,
    td {
      padding: 4px 4px;
      text-align: left;
      white-space: nowrap;
      border-bottom: 1px solid rgba(0, 216, 255, 0.2);
    }

    th {
      font-weight: 500;
      color: var(--screen-text-sub, #82c6ff);
    }

    td {
      color: #ffffff;
    }
  }

  &__estimate-table &__estimate-input {
    width: 100%;
    margin-left: 0;
  }

  // 激活中的标注功能：与工具卡片选中态同款的高亮
  &__type-btn.is-active {
    color: #ffffff;
    background: linear-gradient(180deg, rgba(0, 150, 230, 0.75), rgba(0, 60, 140, 0.8));
    border-color: #00d8ff;
    box-shadow: 0 0 10px rgba(0, 216, 255, 0.45), 0 0 10px rgba(0, 216, 255, 0.25) inset;
  }

  // 插件原按钮的停靠区：隐藏保存（引擎重渲染时由 MutationObserver 重搬，
  // 防止浮层入口再次出现在页头上）
  &__plugin-parking {
    display: none !important;
  }
}
</style>

<style lang="less">
/* ★ 全局规则（非 scoped）——五个统计类型入口按钮的收敛
 * ------------------------------------------------------------------
 * .analyse-pipe（管径分段 / 埋深分段 / 材质分类 / 管径分类 / 点性质分类）
 * 的浮层入口是 stargis-function 插件手动挂到 body 层的：组件树不在
 * .analysis-screen 子树里，scoped /deep/ 够不着，只能全局覆盖。
 * 老工作台把它们浮在画布右上角，在本页会顶到页头导航上（真机已复现）。
 *
 * ★ 不能一刀切 display:none：引擎对话框的内容包裹层同样带 .analyse-pipe
 *   类（UMD 里有 .analyse-pipe .analyse-pipe 嵌套规则），一刀切会把面板
 *   里的统计表单一起藏掉（真机已复现——面板只剩标题条）。因此用 :not()
 *   限定「只藏不在本页面子树内的」：body 层浮层入口隐藏，面板内引擎
 *   内容与五个结果弹窗不受影响。
 *
 * 影响面：.analyse-pipe 只存在于管线分析插件家族；老工作台页面
 * （views/maps）未注册路由，当前所有页面均不受影响。:not() 内复杂
 * 选择器需要 Chrome 88+，不支持时整条规则失效，退回浮层入口可见。
 */

.analyse-pipe:not(.analysis-screen .analyse-pipe) {
  display: none !important;
}

/* ★ 断面分析的模式面板（含「横断面分析 / 纵断面分析」两枚 pipecard
 *   按钮 + 「断面分析」标题）——插件手动挂到 body 层的浮层，横/纵断面
 *   模式都由代码程序化驱动（按钮在隐藏 DOM 里照常可点），面板本身
 *   不需要展示，全局隐藏。
 * 根类名从插件 CSS 反查（.pipecard 同 data-v 哈希的组件类：
 * police-iot-pop / iotcontainer），:has(.pipecard) 确保只隐藏「装着
 * 断面模式按钮」的这层，避免误伤同名类的其它插件弹窗。
 * :has() 需要 Chrome 105+；不支持时规则失效、面板退回可见。
 * 已知取舍：统计/出图结果若渲染在这块面板里，会一起被隐藏——
 * 真机出图后如需查看，反馈后改成「出结果时显示」。 */
.police-iot-pop:has(.pipecard),
.iotcontainer:has(.pipecard) {
  display: none !important;
}
</style>
