<template>
  <!--
    QuerySplitLayout 查询统计页的「右抽屉 + 底部抽屉」骨架（2026-12-01）
    ==================================================================
    页面由 query/index.vue 负责左二级导航（第三个抽屉在那边），本组件只摆
    另外两块，与首页 / 地图管理 / 配套分析管理 / 数据管理用同一套共用件
    （components/screen/panelLayout.js + ScreenResizeBar + ScreenSideRail
    + ScreenBottomDock，契约见 components/screen/README.md §6.4）：

      右抽屉   检索条件（各页签的 `condition` 插槽）
               贴画布右缘、上下沿固定（top:104 / bottom:50，与左导航齐平，同首页 /
               地图管理 / 配套分析管理的侧面板口径）、宽度可拖（320~620）；
               折叠 = 整块向右滑出屏幕，把手在屏边（ScreenSideRail 由页面渲染，
               不能挂进来 —— 挂进来会跟着面板一起滑走，折叠后就再也点不回来）。
      底抽屉   结果表（各页签的 `result` 插槽）+ 标题行的指标条（`dock-extra`）
               ScreenBottomDock：上沿拖动条改高、标题右侧按钮折叠成 47px 底条，
               左右内缩随左导航 / 右抽屉的宽度与折叠状态联动。

    ★ 为什么三块不写成一整块 `<component :is>` 的内部排版：
      四个页签的条件区与结果区内容完全不同（基础条件 / 条件构造器 / 预警筛选条），
      把「摆在哪、能不能拖、折叠成什么样」留在页签里，四份实现必然漂移。
      这里收口成两个具名插槽，页签只关心「我的条件长什么样、结果长什么样」，
      与 query/index.vue 只管「页签导航放左边」是同一刀切法。

    ★ 右抽屉与底抽屉**互不影响**：右抽屉上下沿写死，底抽屉拖高只改自己的高度
      和左右内缩（left:260 / right:460 天然让开两侧）。2026-12-02 之前这里让
      右抽屉的 bottom 跟着底抽屉算，结果「拖底抽屉，右侧面板被一起压矮」。

    ★ 铺满画布的定位根必须 `pointer-events: none`（AGENTS §3.6 第 4 条）：
      中间空出来的那片要留给地图 —— 查询结果「定位」后要能看见地块高亮，
      这是本页保持地图可见的全部意义。交互由两块面板各自的 stage-hit 打开。
  -->
  <div class="query-split" :style="rootStyle">
    <!--
      右抽屉：检索条件 + 分析结果。
      折叠 = 整块向右滑出屏幕（位移 = 抽屉宽 + 屏边 30），与首页右面板同一口径。
    -->
    <div class="query-split__side stage-hit" :style="sideStyle">
      <slot name="condition" />

      <!-- 拖宽条：贴抽屉内侧竖边（左缘），reverse = 往左拖才是变宽 -->
      <screen-resize-bar
        v-show="!layout.right.collapsed"
        class="query-split__side-resizer stage-hit"
        orientation="vertical"
        reverse
        :value="layout.right.size"
        :min="layout.right.min"
        :max="layout.right.max"
        :aria-label="resizerLabel"
        @input="layout.setSize('right', $event)"
      />
    </div>

    <!--
      底抽屉：结果表。
      ★ keep-content：收起时只隐藏内容、不销毁 —— 结果表里的列设置（自定义列）、
        翻页后的滚动位置都属于「看的时候调好的状态」，收一下再展开不该丢。
    -->
    <screen-bottom-dock
      keep-content
      class="query-split__dock stage-hit"
      :title="dockTitle"
      :height="layout.bottom.size"
      :collapsed="layout.bottom.collapsed"
      :min="layout.bottom.min"
      :max="layout.bottom.max"
      :left-inset="insets.left"
      :right-inset="insets.right"
      @update:height="layout.setSize('bottom', $event)"
      @update:collapsed="layout.setCollapsed('bottom', $event)"
    >
      <!-- 标题行右侧：各页签挂「分析结果」指标条（不占表格高度） -->
      <template v-if="$slots['dock-extra']" #title-extra>
        <slot name="dock-extra" />
      </template>

      <div class="query-split__dock-slot">
        <slot name="result" />
      </div>
    </screen-bottom-dock>

    <!--
      弹窗等「不在版面里」的东西（默认插槽）：ScreenModal 自己会把对话框挂到
      body，这里只是一个零尺寸的占位节点。
      ★ 不能塞进左右两块的插槽里：抽屉折叠时会给包装层加 transform，
        transform 会成为 position: fixed 后代的包含块，弹窗会跟着抽屉跑偏。
    -->
    <div class="query-split__overlays" aria-hidden="true">
      <slot />
    </div>
  </div>
</template>

<script>
import {
  ScreenBottomDock,
  ScreenResizeBar,
  panelInset,
  panelSlideDistance,
  usePanelLayout
} from '@/components/screen'

export default {
  name: 'QuerySplitLayout',
  components: { ScreenBottomDock, ScreenResizeBar },
  props: {
    /** 底抽屉标题（各页签的结果叫法不同：查询结果 / 配套查询结果 / 预警结果） */
    dockTitle: { type: String, default: '查询结果' },
    /** 拖宽条的无障碍标签（读屏用户听到的是「拖动调整什么宽度」） */
    resizerLabel: { type: String, default: '拖动调整右侧条件面板宽度' }
  },
  data () {
    return {
      /**
       * 三块面板的尺寸 / 折叠状态（左导航在 query/index.vue 里读同一份单例）。
       * ★ 放模块级单例而不是本组件 data：页签是 keep-alive 缓存的，
       *   但页面本身由 views/screen/index.vue 用 v-if 切换，切走就销毁；
       *   单例还自带 localStorage 持久化与 [min,max] 夹紧。
       */
      layout: usePanelLayout('query')
    }
  },
  computed: {
    /** 右抽屉宽度写成 CSS 变量下发（子面板的 CSS 用 var(--query-right-w) 跟随） */
    rootStyle () {
      return { '--query-right-w': `${this.layout.right.size}px` }
    },

    /**
     * 右抽屉只负责「折叠位移」——宽高一律走 CSS（top:104 / bottom:50）。
     *
     * ★ 2026-12-02 修正：这里曾经把 bottom 算成「屏边 50 + 底抽屉高度 + 20」，
     *   于是拖高底抽屉时右抽屉跟着变矮（用户实测：拖底抽屉，右侧面板被一起压，
     *   底沿永远贴着底抽屉顶边）。首页 / 地图管理 / 配套分析管理三页的左右面板
     *   都是**固定上下沿**（top:149 / bottom:50），压根不理会下方面板有多高 ——
     *   它们靠 ScreenBottomDock 的 left/right 内缩避让，根本不重叠。
     *   本页同理：底抽屉 left:260 / right:460，右抽屉在 1490..1890，两块天然不冲突。
     */
    sideStyle () {
      if (!this.layout.right.collapsed) return null
      return { transform: `translateX(${panelSlideDistance(this.layout, 'right')}px)` }
    },

    /**
     * 底抽屉的左右内缩：该侧展开 = 面板宽 + 两侧各 30，折叠 = 30
     * （panelInset 的统一口径，与首页属性表 460 → 30 一致）。
     */
    insets () {
      return {
        left: panelInset(this.layout, 'left'),
        right: panelInset(this.layout, 'right')
      }
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

/* 铺满画布的定位根：自身不接事件，中间那片留给地图（AGENTS §3.6 第 4 条） */
.query-split {
  position: absolute;
  inset: 0;
  pointer-events: none;

  /* ---------------- 右抽屉 ---------------- */
  &__side {
    position: absolute;
    /*
     * 上下沿固定：与查询统计左侧页签导航（top:104 / bottom:50）齐平，
     * 也与首页 / 地图管理 / 配套分析管理三页的侧面板同一口径
     * （那三页是 top:149 / bottom:50，多出来的 45 是它们自己的标题条）。
     * ★ 绝对不要改成「跟着底抽屉高度走」：拖高底抽屉时右抽屉会被一起压矮
     *   （2026-12-02 用户实测的严重 bug）。两块本来就不重叠 —— 底抽屉
     *   left:260 / right:460 把两侧让出来了。
     */
    top: 104px;
    bottom: 50px;
    right: 30px;
    width: var(--query-right-w, 400px);
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    gap: 12px;
    min-height: 0;
    // 只有折叠位移要过渡，与面板滑出同一个 320ms
    transition: transform var(--screen-duration-slow) var(--screen-ease);
  }

  /* 拖宽条：贴抽屉内侧竖边，高度跟随抽屉（不参与抽屉内布局） */
  &__side-resizer {
    position: absolute;
    left: -6px;
    top: 0;
    bottom: 0;
    z-index: 4;
  }

  /* ---------------- 底抽屉 ---------------- */
  &__dock {
    /*
     * 结果表铺满底抽屉：ScreenBottomDock 的内容区默认是「居中 + 20px 内边距」
     * （它是给空态占位设计的），装一整块带工具条 / 分页的表就必须改成
     * 满幅容器 —— 上面 47px 让给底抽屉自己的标题行（标题在 top:15、行高 22）。
     */
    /deep/ .screen-bottom-dock__body {
      left: 0;
      right: 0;
      top: 47px;
      bottom: 0;
      display: block;
      padding: 0;
      overflow: hidden;
    }
  }

  /*
   * 结果表槽位：**绝对定位铺满**内容区，不靠「height: 100% 逐层传」。
   *
   * ★ 2026-12-02 修正（用户反馈「表格不能滚动、也翻不了页」）：
   *   原来是 `height: 100%` 逐层百分比的写法（body → slot → 面板），只要链路上任何
   *   一层拿不到「确定高度」（ScreenBottomDock 的 body 默认是 flex 居中、或者哪天
   *   被别的规则改了 display），百分比就失效 —— 面板退回内容高度，表格一直往下长，
   *   分页条被抽屉的 overflow:hidden 裁在可视区外，看起来就是「没有分页、也滚不动」。
   *   改成 inset: 0 之后，面板高度由「铺满这个盒子」决定，与内容多少无关：
   *   面板内部（head / body / footer）自己按 flex 分配，body 滚动、footer 永远在底沿。
   */
  &__dock-slot {
    position: absolute;
    inset: 0;
    min-height: 0;
  }

  /*
   * 弹窗占位（默认插槽）：零尺寸、不接事件。
   * ★ 不写 overflow: hidden —— ScreenModal 在挂到 body 之前那一帧还在这里，
   *   裁掉会让打开弹窗闪一下。
   */
  &__overlays {
    position: absolute;
    left: 0;
    top: 0;
    width: 0;
    height: 0;
    pointer-events: none;
  }
}

/*
 * ⚠ 这里**故意没有**「给槽位里的面板定尺寸」的规则，面板自己铺满（见下）。
 *
 * 2026-12-02 踩过的坑，别再写回去：
 *   原先这里写着 `&__dock-slot > * { position: absolute; inset: 0; ... }`，
 *   想用一条规则管住「槽位里放什么面板」。实测**从未生效**：
 *   插槽内容是页签（StatQueryView / AdvancedQueryView / WarningQueryView）编译出来的
 *   vnode，落进 DOM 只带它自己的作用域标记，**不带 QuerySplitLayout 的 `data-v`**
 *   —— 那条规则编译成 `.query-split__dock-slot > [data-v-本组件]`，永远匹配不上，
 *   浏览器控制台也不会有任何提示。
 *   后果：面板停在 `position: relative` + 内容高度（实测 1155px），而底抽屉内容区
 *   只有 253px —— 表格内部滚动区被撑成 1034px（20 行全展开，滚不动也没有滚动条），
 *   分页条落到抽屉外 814px（看不见、点不到）。这正是「下方面板无法滚动和翻页」。
 *
 * 现在由**面板自己的根节点**铺满槽位（QueryResultPanel / WarningResultPanel 里的
 * `.query-result` / `.warning-result`）：根节点的 class 写在组件自己的模板里，
 * 作用域标记一定在身上，不依赖任何跨组件选择器。
 * 顺带记住：Less **不接受** `.x /deep/ > *` 这种写法（报 Unrecognised input），
 * 所以「用 /deep/ 补一条」这条路在这里也走不通。
 */

/*
 * 拖动尺寸期间关掉过渡：底抽屉高度每帧都在变，右抽屉若还用 320ms 去追，
 * 手指已经停下它还在动，两块之间那条缝会一直抖。
 * （body 上的 .is-resizing-panel 由 ScreenResizeBar 在 pointerdown 挂、pointerup 摘）
 */
body.is-resizing-panel .query-split__side {
  transition: none;
}
</style>
