<template>
  <!--
    AttachmentUploadModal 附件上传
    --------------------------------
    ★ 界面结构（2026-10-10 按要求重做）：
      第一段：选归属 —— 归属类型 + 所属对象（两个下拉并排）
      第二段：**材料类型目录树** —— 选完归属对象后立刻展示，
              每个材料类型就是一个目录节点，节点右侧有「上传」按钮，
              节点下面是该类型已有的文件。

      用户的操作只有两件事：① 选归属；② 在某个类型上点「上传」。
      **不需要选材料类型** —— 点哪个类型的上传，文件就归到那个类型。

    ★ 为什么树要在弹窗里而不是只放在管理页：
      用户传附件时心里想的是「给这个项目的这一类材料补文件」，
      在弹窗里直接看到「这个项目有哪些材料、哪类还空着」才顺；
      让他先关掉弹窗去管理页看结构、再回来选类型，是把一件事拆成两处。

    ★ 为什么树里要显示**已有文件**：
      上传前先看到已有什么，才能判断该补哪一类；否则用户会重复上传。

    ★ 为什么选文件夹上传时内部文件**拉平**到该类型目录：
      旧系统的存储结构就只有「项目/材料类型/文件」两层，没有更深层级；
      按目录层级重建会造出旧系统从来没有的结构，历史对照也就无从谈起。

    ★ 上传分两步（职责必须分清，这是旧系统出问题最多的地方）：
      第一步（文件字节）：ScreenUpload → POST `/sys/common/upload` 落盘。
      第二步（元数据）：本弹窗 → POST `/land/data/attachment/save` 落库。

    公开方法：
      open(preset)  preset 可预置 { bizType, bizId, bizKey, bizName }
    事件：
      ok  至少有一个文件保存成功后抛出，父组件据此刷新列表
  -->
  <screen-modal
    :visible="visible"
    @update:visible="handleVisibilityChange"
    title="上传附件"
    :width="920"
    :show-footer="false"
    :body-max-height="'calc(100vh - 190px)'"
    @cancel="handleClose"
  >
    <div class="attachment-upload">
      <!-- ============ 第一段：选择归属 ============ -->
      <section class="attachment-upload__section">
        <div class="attachment-upload__grid">
          <screen-field label="归属类型" required :error="errors.bizType" label-width="88px">
            <screen-select
              v-model="form.bizType"
              :options="bizTypeOptions"
              :disabled="busy"
              :invalid="!!errors.bizType"
              placeholder="请选择"
              aria-label="归属类型"
              @change="handleBizTypeChange"
            />
          </screen-field>

          <screen-field v-if="form.bizType === 'process'" label="所属宗地" required label-width="88px">
            <screen-select
              v-model="processLandId"
              :options="landOptions"
              :disabled="busy"
              :searchable="true"
              :filter-local="false"
              placeholder="输入宗地编号或地块名称"
              :empty-text="objectSearching ? '查询中…' : '没有匹配的宗地'"
              aria-label="环节所属宗地"
              @search="handleProcessLandSearch"
              @change="handleProcessLandChange"
            />
          </screen-field>

          <screen-field v-if="form.bizType === 'process'" label="所属配套" required label-width="88px">
            <screen-select
              v-model="processFacilityId"
              :options="facilityOptions"
              :disabled="busy || (!processLandId && !processFacilityId)"
              :searchable="true"
              placeholder="请选择配套项目"
              :empty-text="facilityEmptyText"
              aria-label="环节所属配套"
              @change="handleProcessFacilityChange"
            />
          </screen-field>

          <screen-field :label="form.bizType === 'process' ? '所属环节' : '所属对象'" required :error="errors.bizId" label-width="88px">
            <screen-select
              v-model="form.bizId"
              :options="objectOptions"
              :invalid="!!errors.bizId"
              :disabled="busy || !form.bizType || (form.bizType === 'process' && !processFacilityId)"
              :searchable="true"
              :filter-local="form.bizType === 'process'"
              :placeholder="objectPlaceholder"
              :empty-text="objectEmptyText"
              aria-label="所属对象"
              @search="handleObjectSearch"
              @change="handleObjectChange"
            />
            <!--
              ★ 必须走 message 插槽（渲染在控件**下方**），不能直接写默认插槽：
                默认插槽在 ScreenField 的 `__control` 里，那是个横向 flex ——
                塞一段文字进去会和下拉并排，把下拉压成一条缝（真机截图就是这个）。
            -->
            <template #message>
              <!-- 已带出归属、但下拉候选里还没有这条记录时（从别的页面跳进来），
                   把名称显示出来，用户才知道这些附件会挂到哪里去 -->
              <p v-if="pickedName && !objectOptionShowsPicked" class="attachment-upload__picked">
                已选择：<b>{{ pickedName }}</b>
              </p>
            </template>
          </screen-field>
        </div>

        <!--
          环节候选全部不可选时的唯一出路说明。
          ★ 为什么放在网格**之外**：它解释的是「这一整段归属为什么走不通」，不是某一个
            字段的提示；放进两列网格的某个格子里会被压成三行小字，还挤掉同行下拉的宽度。
            占满整行才是它该有的位置（一行说完，不改变任何控件的宽度）。
          ★ 为什么顺带提「先传到配套项目下」：两套材料类型完全一样（都是那 13 类），
            配套层级随时可传，是旧系统一直以来的做法（见 @/api/land/attachment 的说明）。
        -->
        <p v-if="processAllUnregistered" class="attachment-upload__notice">
          <screen-icon name="alert-triangle" :size="14" class="attachment-upload__notice-icon" />
          <span>该配套还没录入环节进度 —— 可先传到「配套项目」下（材料类型相同），或先录入进度</span>
          <button type="button" class="attachment-upload__inline-action" :disabled="busy" @click="switchToFacilityUpload">
            改传到该配套项目
          </button>
        </p>
      </section>

      <!-- ============ 第二段：材料类型目录树 ============ -->
      <section class="attachment-upload__section attachment-upload__section--tree">
        <div class="attachment-upload__tree-head">
          <h4 class="attachment-upload__section-title">
            <screen-icon name="folder-open" :size="14" />
            材料目录
          </h4>
          <span class="attachment-upload__tree-hint">
            {{ treeHint }}
          </span>
          <!--
            ★ 压缩包解压开关：默认**关**（需求口径「解压与否在上传时可选，默认不解压」）。
              勾上后上传 zip / rar / 7z 会把包里的文件摊到所点的那个材料类型下；
              压缩包本身不留（解压失败或一个文件都没解出来时才按普通文件保留）。
          -->
          <label
            class="attachment-upload__unzip"
            :title="'勾选后，上传 zip / rar / 7z 会解压到所点的材料类型下；不勾选则按普通文件保存'"
          >
            <input
              type="checkbox"
              class="attachment-upload__unzip-check"
              :checked="unzipArchive"
              :disabled="busy"
              @change="handleUnzipChange"
            />
            解压压缩包
          </label>
        </div>

        <!-- 未选归属对象：树没有主体，明确告诉他先选 -->
        <p v-if="!form.bizId" class="attachment-upload__placeholder">
          请先选择归属类型与所属对象，然后在这里按材料类型上传文件
        </p>

        <div v-else-if="treeLoading && !treeReady" class="attachment-upload__placeholder">加载中…</div>

        <template v-else>
          <div
            v-for="group in groups"
            :key="group.key"
            class="attachment-upload__group"
            :class="{ 'is-uploading': uploadingType === group.fileType }"
          >
            <!-- 材料类型节点 -->
            <div class="attachment-upload__group-head">
              <button
                type="button"
                class="attachment-upload__group-toggle"
                :aria-expanded="isExpanded(group.key) ? 'true' : 'false'"
                @click="toggle(group.key)"
              >
                <screen-icon :name="isExpanded(group.key) ? 'chevron-down' : 'chevron-right'" :size="12" />
                <screen-icon
                  :name="isExpanded(group.key) ? 'folder-open' : 'folder'"
                  :size="14"
                  class="attachment-upload__folder"
                />
                <span class="attachment-upload__group-name">{{ group.fileTypeName }}</span>
              </button>

              <span class="attachment-upload__group-badge">
                {{ group.fileCount }} 个 · {{ formatSize(group.totalSize) }}
              </span>

              <!--
                ★ 两个独立的触发点，对应两种选择器 —— 这是「不想要浏览器确认弹窗」的正解：
                  · 选择文件：普通多选文件框（**不加** webkitdirectory）
                    → 不触发任何浏览器弹窗，可选单个或 Ctrl 多选
                  · 选择文件夹：加 webkitdirectory → 只能选目录，
                    且浏览器**必然**弹出一次「是否将 N 个文件上传到此站点？」
                    的确认（Chromium 的 folder_upload_confirmation_view）——
                    这是浏览器的安全机制，页面侧无法关闭、也无法绕过，
                    所以只能把两种入口分清，让用户只在真的要传整个目录时才看到它。
              -->
              <span class="attachment-upload__group-ops">
                <button
                  type="button"
                  class="attachment-upload__op"
                  :disabled="busy"
                  :title="`选择文件上传到「${group.fileTypeName}」（可多选；不会触发浏览器确认弹窗）`"
                  @click="triggerPick('file', group)"
                >
                  <screen-icon name="file-plus" :size="13" />
                  选择文件
                </button>
                <button
                  type="button"
                  class="attachment-upload__op"
                  :disabled="busy"
                  :title="`选择文件夹上传到「${group.fileTypeName}」（浏览器会先确认一次「是否上传此文件夹」，这是浏览器行为，无法关闭）`"
                  @click="triggerPick('folder', group)"
                >
                  <screen-icon name="folder" :size="13" />
                  选择文件夹
                </button>
              </span>
            </div>

            <!-- 收起时连进度与文件一起隐藏 -->
            <template v-if="isExpanded(group.key)">
              <!--
                正在传这个类型时显示该实例的进度。
                ★ 进度跟着「哪个类型在传」走，否则用户看不出传的是哪一类。
              -->
              <div v-if="uploadingType === group.fileType" class="attachment-upload__progress">
                <div class="attachment-upload__track" aria-hidden="true">
                  <i class="attachment-upload__fill" :style="{ width: percent + '%' }" />
                </div>
                <span class="attachment-upload__percent">{{ percent }}%</span>
              </div>
              <ul v-if="rejected.length" class="attachment-upload__rejects">
                <li v-for="(item, index) in rejected" :key="`${item.name}-${index}`">
                  {{ item.name }} —— {{ item.reason }}
                </li>
              </ul>

              <!--
                该类型下的文件：**已有文件与刚上传的合并成一份列表**。
                ★ 合并是必须的：分开渲染时同一条附件会出现两次
                  （服务端刷新回来一次、「刚刚上传」本地记一次），
                  而且两处的体积来源不同（服务端存的字节 vs 浏览器报的 file.size），
                  显示出来就是「两个文件、大小还不一样」。
                  合并规则见 visibleFilesOf：按文件名去重，服务端记录优先，
                  本地记录只补「还没有对应服务端行」的那些。
              -->
              <ul class="attachment-upload__files">
                <li
                  v-for="file in visibleFilesOf(group)"
                  :key="file.id || file.key"
                  class="attachment-upload__file"
                  :class="{ 'is-new': file.local }"
                >
                  <screen-icon
                    :name="file.local ? 'check-circle' : 'file-text'"
                    :size="13"
                    class="attachment-upload__file-icon"
                    :class="{ 'is-new': file.local }"
                  />
                  <span class="attachment-upload__file-name" :title="file.fileName">{{ file.fileName }}</span>
                  <span class="attachment-upload__file-size">
                    {{ file.readableSize || formatSize(file.fileSize) }}
                  </span>
                  <span class="attachment-upload__file-tag" :class="{ 'is-new': file.local }">
                    {{ file.local ? '刚刚上传' : '已上传' }}
                  </span>
                </li>
                <li v-if="!visibleFilesOf(group).length" class="attachment-upload__file is-empty">
                  <span>该类型还没有文件</span>
                </li>
              </ul>
            </template>
          </div>

          <p v-if="!groups.length" class="attachment-upload__placeholder">
            该对象还没有任何附件；上传第一份文件后，这里会按材料类型列出目录
          </p>
        </template>
      </section>

      <!-- ============ 结果反馈 ============ -->
      <p v-if="closeBlocked && busy" class="attachment-upload__alert" role="status">
        文件上传或登记中，请完成后关闭
      </p>

      <p v-if="errorMessage" class="attachment-upload__alert is-error" role="alert">
        <screen-icon name="alert-triangle" :size="14" />
        {{ errorMessage }}
      </p>

      <p v-if="doneCount" class="attachment-upload__alert is-success" role="status">
        <screen-icon name="check-circle" :size="14" />
        本次已上传 {{ doneCount }} 个文件
      </p>

      <footer class="attachment-upload__foot">
        <span class="attachment-upload__foot-hint">

        </span>
        <screen-button type="primary" @click="handleClose">
          {{ doneCount ? '完成' : '关闭' }}
        </screen-button>
      </footer>
    </div>

    <!--
      ★ 上传控件复用 ScreenUpload，而不是自己写 XMLHttpRequest。
        理由：jeecg 通用上传接口的 multipart 约定（字段名 file、响应里
        storePath 放在 message 而非 result）、令牌头名、进度聚合、abort，
        ScreenUpload 已经踩过一遍且线上在用；自己重写一份等于把这些坑再踩一次。
        这里用它的 trigger 插槽把按钮外观换成树里的小按钮，
        并把它的 bar / 进度 / 校验清单隐藏（改为由本弹窗按类型渲染）。

      ★ 两个实例 = 两种选择器：
        · fileInputRef  普通多选文件框（不加 webkitdirectory）→ 不触发浏览器确认弹窗
        · 目录模式加 webkitdirectory → 一次拿到整个目录
        一个输入框加不加 webkitdirectory 是二选一的，所以要两个实例。
    -->
    <div class="attachment-upload__uploaders" aria-hidden="true">
      <screen-upload
        ref="fileUploader"
        :action="uploadAction"
        :headers="uploadHeaders"
        :data="{ biz: bizPath }"
        :multiple="true"
        :directory="false"
        :allowed-ext="ALLOWED_EXT"
        :max-size-mb="MAX_SIZE_MB"
        button-text="选择文件"
        @success="handleUploaded"
        @reject="handleRejected"
        @error="handleUploadError"
        @progress="handleProgress"
        @uploading-change="handleUploadingChange"
        @picker-cancel="handlePickerCancel"
      >
        <template #trigger="{ trigger }">
          <button ref="fileTrigger" type="button" class="attachment-upload__hidden-trigger" @click="trigger">选择文件</button>
        </template>
      </screen-upload>

      <screen-upload
        ref="folderUploader"
        :action="uploadAction"
        :headers="uploadHeaders"
        :data="{ biz: bizPath }"
        :directory="true"
        :max-files="MAX_FILES"
        :allowed-ext="ALLOWED_EXT"
        :max-size-mb="MAX_SIZE_MB"
        button-text="选择文件夹"
        @success="handleUploaded"
        @reject="handleRejected"
        @error="handleUploadError"
        @progress="handleProgress"
        @uploading-change="handleUploadingChange"
        @picker-cancel="handlePickerCancel"
      >
        <template #trigger="{ trigger }">
          <button ref="folderTrigger" type="button" class="attachment-upload__hidden-trigger" @click="trigger">选择文件夹</button>
        </template>
      </screen-upload>
    </div>
  </screen-modal>
</template>

<script>
import {
  ScreenModal,
  ScreenField,
  ScreenSelect,
  ScreenButton,
  ScreenIcon,
  ScreenUpload
} from '@/components/screen'
import {
  saveAttachment,
  queryAttachmentTree,
  queryAllowedAttachmentTypes,
  queryAttachmentObjectOptions,
  attachmentUploadAction,
  attachmentUploadHeaders,
  ATTACHMENT_BIZ_TYPES
} from '@/api/land/attachment'
import { extractArchive, isArchiveFile, describeSkipped } from '@/api/land/archiveExtract'
import { buildBizPath, formatSize, dictToOptions, resolveExt } from '../constants'

/**
 * 本地兜底的材料类型清单，**按归属类型给对应那套**（唯一基准：P1-08 报告图 3）。
 * ★ 兜底也要分两套：宗地 4 类与配套 13 类是不同的清单，而且两套的 01~04 重号
 *   （宗地 01=土地整理计划、配套 01=核定用地与地籍调查），
 *   合并成一份平铺下拉会出现两条 value='01'，选中的名字永远错一半。
 * ★ 与后端 `LandAttachmentServiceImpl` 的白名单逐字一致；环节进度跟随挂靠侧
 *   （环节挂在配套项目下），所以也用配套那 13 类。
 */
const LAND_TYPE_FALLBACK = [
  { value: '01', text: '土地整理计划' },
  { value: '02', text: '配套情况函' },
  { value: '03', text: '配套筹备函' },
  { value: '04', text: '出让宗地图形数据（shp）' }
]

const FACILITY_TYPE_FALLBACK = [
  { value: '01', text: '配套项目核定用地与地籍调查' },
  { value: '02', text: '项建批复' },
  { value: '03', text: '可研批复' },
  { value: '04', text: '初设及概算批复' },
  { value: '05', text: '道路规划' },
  { value: '06', text: '规划工程许可' },
  { value: '07', text: '专业配套方案' },
  { value: '08', text: '专业管理意见' },
  { value: '09', text: '规划用地许可与划拨手续办理' },
  { value: '10', text: '施工许可' },
  { value: '11', text: '不动产登记' },
  { value: '12', text: '竣工文件' },
  { value: '13', text: '移交文件' }
]

function fallbackTypesOf (bizType) {
  // 与后端 typeNamesOf 同一条规则：facility / process 用配套那套，其余（含未选）用宗地那套
  const list = (bizType === 'facility' || bizType === 'process')
    ? FACILITY_TYPE_FALLBACK
    : LAND_TYPE_FALLBACK
  return list.map(item => ({ value: item.value, label: item.text }))
}

/**
 * 允许的扩展名（小写、不含点）。
 * 与档案模块同一份口径：办公文档 / 图片 / 文本 / 压缩包 / CAD / GIS 矢量 / 视频。
 * 配套附件里 dwg / shp 很常见，必须包含。
 */
const ALLOWED_EXT = [
  'gif', 'jpg', 'jpeg', 'png', 'bmp', 'webp',
  'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'pdf', 'txt', 'xml', 'md', 'csv', 'ofd',
  'wps', 'wpt', 'et', 'ett', 'dps', 'dpt',
  'rar', 'zip', '7z',
  'dwg', 'dxf', 'shp', 'dbf', 'shx', 'prj', 'kml', 'kmz',
  'mp4', 'avi', 'mov', 'wmv'
]

const MAX_SIZE_MB = 200
/** 单次选择的文件数上限：上传是串行的，几千个文件会让用户以为界面卡死 */
const MAX_FILES = 300

function emptyForm () {
  return {
    bizType: 'facility',
    bizId: ''
  }
}

export default {
  name: 'AttachmentUploadModal',
  components: {
    ScreenModal,
    ScreenField,
    ScreenSelect,
    ScreenButton,
    ScreenIcon,
    ScreenUpload
  },
  data () {
    return {
      visible: false,
      form: emptyForm(),
      errors: {},
      bizTypeOptions: ATTACHMENT_BIZ_TYPES,
      /** 「所属对象」下拉的候选（值=真实 id，label=用户看得懂的名称） */
      objectOptions: [],
      objectSearching: false,
      /** 环节归属的级联状态：最终 bizId 只接受 t_facility_process.id */
      processLandId: '',
      processFacilityId: '',
      landOptions: [],
      facilityOptions: [],
      /** 配套候选是否在请求中（决定「所属配套」下拉里显示「查询中…」还是「该宗地还没有配套项目」） */
      facilitySearching: false,
      /**
       * 级联候选的请求序号（键 → 最新一次请求的序号）。
       * ★ 为什么需要：宗地 → 配套 → 环节 每一跳都是「清空 + 异步拉」，
       *   用户连点两个宗地时，前一个请求的响应可能后到，把后一个宗地的配套
       *   覆盖掉 —— 现象正是「有时候选了宗地，配套下拉却是空的（或不是这宗地的配套）」。
       *   有了序号，只有**最后一次**请求的响应会被采纳（见 beginRequest / isLatest）。
       */
      requestSeq: {},
      /** 当前归属对象的显示名称 */
      pickedName: '',
      /** 材料类型目录树：{ groups:[...], totalFiles, totalSize, typeCount } */
      tree: { groups: [] },
      treeLoading: false,
      /** 本对象是否已经成功取过一次树（决定首次是否显示「加载中…」） */
      treeReady: false,
      /** 本地兜底的材料类型（接口不可用时仍能显示出树的结构） */
      typeOptions: fallbackTypesOf('facility'),
      /** 当前正在上传的材料类型码（'' = 没有在上传） */
      uploadingType: '',
      /**
       * 上传压缩包时是否解压（默认关 —— 需求口径「可选，默认不解压」）。
       * 勾上后 zip / rar / 7z 会被摊成单个文件挂到所点的材料类型下。
       */
      unzipArchive: false,
      /** 已点开选择器但尚未开始上传的目标类型；取消选择时只清它，不进入 busy */
      pendingType: '',
      /** 整批进度 0-100（由 ScreenUpload 的 progress 事件给出） */
      percent: 0,
      /** 是否有一批正在跑 */
      batchRunning: false,
      // 字节上传结束后，解压及元数据登记仍可能在途，归属应保持到全部登记完成。
      savingCount: 0,
      closeBlocked: false,
      uploadTarget: null,
      /** 校验未通过的文件（ScreenUpload 内部也有清单，这里汇总到弹窗级别） */
      rejected: [],
      /** 展开的材料类型 key 集合（收起的在里面） */
      collapsed: [],
      /**
       * 本次上传要聚焦的材料类型码（来自 open 的 preset.fileType，空 = 不聚焦）。
       * ★ 「上传到该类型」的入口（附件树分组头）已经把类型定死了，弹窗里再让用户
       *   在 13 个类型里找一遍，等于把刚做完的选择又作废一次。聚焦的做法是
       *   **收起其它类型**，只留目标类型展开 —— 不额外加任何说明文字。
       */
      focusFileType: '',
      /** 聚焦是否已经应用过（只应用一次：之后用户自己展开/收起不再被抢） */
      focusApplied: false,
      /** 本次会话刚上传成功的（按材料类型分组），用于即时反馈 */
      justUploaded: {},
      /** 本次会话刚上传成功的附件 id（用于在服务端返回的记录上标「刚刚上传」） */
      recentIds: {},
      /** 本次会话成功总数 */
      doneCount: 0,
      errorMessage: '',
      ALLOWED_EXT,
      MAX_SIZE_MB,
      MAX_FILES
    }
  },
  computed: {
    /** 上传子目录：/{归属}/attachment/yyyy/MM */
    bizPath () {
      const module = this.form.bizType === 'land' ? 'land' : this.form.bizType === 'process' ? 'process' : 'facility'
      return buildBizPath(module)
    },
    uploadAction () {
      return attachmentUploadAction()
    },
    /** 每次渲染都重新取：用户长时间开着弹窗时令牌可能已被滑动续期 */
    uploadHeaders () {
      return attachmentUploadHeaders()
    },
    /** 是否正在上传（两个 ScreenUpload 任一个在传都算） */
    busy () {
      return !!this.uploadingType || this.savingCount > 0
    },
    /**
     * 树上要显示的材料类型：**以材料清单为准，而不是只看已有附件**。
     *
     * ★ 这是与「管理页树」的关键差别：管理页只显示有文件的类型（空目录不显示），
     *   而上传弹窗必须把**所有类型都列出来**，否则用户没法给「还没有文件的类型」
     *   传第一份文件 —— 而那恰恰是上传弹窗最常见的用途。
     */
    groups () {
      const treeGroups = (this.tree && this.tree.groups) || []
      const byCode = {}
      treeGroups.forEach(group => { byCode[group.fileType] = group })
      const listed = (this.typeOptions || []).map(option => {
        const hit = byCode[option.value]
        if (hit) {
          return hit
        }
        // 清单里有、但还没有文件的类型：造一个空节点
        return {
          key: 'empty:' + option.value,
          fileType: option.value,
          fileTypeName: option.label,
          files: [],
          fileCount: 0,
          totalSize: 0
        }
      })
      // ★ 清单之外的码值（迁移遗留的 99「其他（历史）」）追加在末尾：
      //   不追加的话历史附件在这个弹窗里「凭空消失」，用户会以为文件丢了。
      //   与后端 buildTree 的处置一致，不影响现行目录顺序。
      const listedCodes = {}
      listed.forEach(group => { listedCodes[group.fileType] = true })
      treeGroups.forEach(group => {
        if (!listedCodes[group.fileType]) {
          listed.push(group)
        }
      })
      return listed
    },
    treeHint () {
      if (!this.form.bizId) {
        return '选好归属对象后，这里会按材料类型列出目录'
      }
      const total = Number((this.tree && this.tree.totalFiles) || 0)
      return total > 0
        ? `该对象已有 ${total} 个附件，按材料类型分布如下`
        : '该对象还没有附件，可在任意材料类型下上传第一份'
    },
    objectPlaceholder () {
      if (!this.form.bizType) return '请先选择归属类型'
      if (this.form.bizType === 'process') return '请选择已登记进度的环节'
      return this.form.bizType === 'land' ? '输入编号或地块名称搜索' : '输入名称搜索'
    },
    objectOptionShowsPicked () {
      if (!this.form.bizId) return false
      return this.objectOptions.some(item => item.value === this.form.bizId)
    },
    /**
     * 「所属配套」下拉的空态文案。
     * ★ 空下拉不给理由，用户只会以为「系统坏了」：宗地没有配套、正在查、
     *   还没选宗地，三种情况的下一步完全不同，必须分开说。
     */
    facilityEmptyText () {
      if (this.facilitySearching) return '查询中…'
      if (!this.processLandId) return '请先选择所属宗地'
      return '该宗地还没有配套项目（到「配套地块数据录入」新增后再回来）'
    },
    /** 「所属环节 / 所属对象」下拉的空态文案（同样按上下文说清原因） */
    objectEmptyText () {
      if (this.objectSearching) return '查询中…'
      if (this.form.bizType === 'process') {
        return this.processFacilityId ? '该配套没有可选的环节' : '请先选择所属配套'
      }
      return '没有匹配的记录'
    },
    /**
     * 环节候选是否**全部不可选**（该配套一条进度都没录）。
     *
     * ★ 为什么需要这个判断：`t_land_attachment.biz_id` 对环节必须是
     *   `t_facility_process.id`，没录进度的环节没有这个 id，后端也会拒（「环节进度不存在」）。
     *   所以下拉里只能禁选；但禁选而不解释，用户看到的就是「全是灰的、点不动」。
     *   这里把它变成一句可见的出路说明（模板里紧跟在下拉下方）。
     */
    processAllUnregistered () {
      if (this.form.bizType !== 'process' || !this.processFacilityId) return false
      const rows = this.objectOptions || []
      if (!rows.length) return false
      return rows.every(item => item.disabled)
    }
  },
  methods: {
    formatSize,

    /* ---------------- 对外入口 ---------------- */

    open (preset) {
      if (this.busy) return
      const record = preset || {}
      this.form = Object.assign(emptyForm(), {
        bizType: record.bizType || 'facility',
        bizId: record.bizId || record.processId || record.progressId || ''
      })
      this.errors = {}
      this.tree = { groups: [] }
      this.treeReady = false
      this.justUploaded = {}
      this.recentIds = {}
      this.doneCount = 0
      this.errorMessage = ''
      this.closeBlocked = false
      this.collapsed = []
      this.focusFileType = record.fileType ? String(record.fileType) : ''
      this.focusApplied = false
      // 解压开关每次打开都回到「不解压」：上一次的勾选不该被静默带进这一批
      this.unzipArchive = false
      this.uploadingType = ''
      this.pendingType = ''
      this.uploadTarget = null
      this.percent = 0
      this.batchRunning = false
      this.rejected = []
      this.processLandId = record.landId || ''
      this.processFacilityId = record.ptId || record.facilityId || ''
      this.landOptions = []
      this.facilityOptions = []
      this.facilitySearching = false
      this.pickedName = record.bizName || record.lcName || record.bizKey || ''
      this.objectOptions = []
      this.visible = true
      // 上一轮可能还有候选请求在飞：作废它们，否则会把旧对象的候选填进本次弹窗
      this.invalidateRequests()
      // 两个上传控件复位：清队列、清进度、清校验清单
      this.$nextTick(() => {
        if (this.$refs.fileUploader) this.$refs.fileUploader.clear()
        if (this.$refs.folderUploader) this.$refs.folderUploader.clear()
      })
      this.loadTypes()
      if (this.form.bizType) {
        this.loadObjectOptions(record.crzdbh || '')
      }
      if (this.form.bizType === 'process') {
        if (record.crzdbh) this.loadProcessFacilities(record.crzdbh)
        if (this.processFacilityId) this.loadProcessOptions()
      }
      // 已带出归属对象：直接展示该对象的材料目录（这是本次改动的核心）
      if (this.form.bizId) {
        this.loadTree()
      }
    },

    handleClose () {
      if (this.busy) {
        // 关闭提示随忙碌状态消失，避免登记成功后仍显示旧提示或覆盖真正的上传错误。
        this.closeBlocked = true
        return
      }
      this.invalidateRequests()
      this.visible = false
      if (this.doneCount > 0) {
        this.$emit('ok')
      }
    },

    handleVisibilityChange (visible) {
      if (!visible) this.handleClose()
    },

    /* ---------------- 材料类型清单 ---------------- */

    /**
     * 材料类型清单（决定树上列哪些类型）。
     * ★ 必须带 bizType：宗地与配套是两套不同的清单。
     */
    loadTypes () {
      const bizType = this.form.bizType || 'facility'
      const seq = this.beginRequest('types')
      this.typeOptions = fallbackTypesOf(bizType)
      return queryAllowedAttachmentTypes(bizType).then((res) => {
        if (!this.isLatest('types', seq) || bizType !== this.form.bizType) return
        if (res && res.success && res.result && res.result.length) {
          // 后端给的是 {value,text}，统一成 {value,label} 供树渲染
          this.typeOptions = dictToOptions(res.result)
        }
      }).catch(() => {
        // 接口不可用时保留本地兜底清单（它按归属分两套，与字典逐字一致）
      })
    },

    /* ---------------- 所属对象 ---------------- */

    handleBizTypeChange () {
      this.form.bizId = ''
      this.pickedName = ''
      this.objectOptions = []
      this.tree = { groups: [] }
      this.treeReady = false
      this.justUploaded = {}
      this.recentIds = {}
      this.errors = {}
      this.uploadingType = ''
      this.pendingType = ''
      this.batchRunning = false
      this.processLandId = ''
      this.processFacilityId = ''
      this.landOptions = []
      this.facilityOptions = []
      this.facilitySearching = false
      this.rejected = []
      // 换了归属类型，上一类还在飞的候选请求一并作废（宗地 / 配套 / 环节都不再相关）
      this.invalidateRequests()
      this.loadTypes()
      this.loadObjectOptions('')
    },

    /**
     * 把「按环节上传」改成「按配套项目上传」，并**沿用已经选好的那条配套**。
     *
     * ★ 为什么需要它：环节候选全不可选时（该配套没录进度），唯一的出路是改归属类型 ——
     *   但用户刚已经走完「选宗地 → 选配套」两步，让他为了换个挂靠点再走一遍是白费力气。
     *   这里直接把 `form.bizType` 换成 facility、`bizId` 定为那条配套，
     *   材料目录立刻按该配套展开，用户只需要重选材料类型。
     * ★ 与 handleBizTypeChange 的区别：那个是「用户手选类型」，必须把级联状态全清；
     *   这个是「带着配套换挂靠点」，所以要先取走 processFacilityId 再清。
     */
    switchToFacilityUpload () {
      const facilityId = this.processFacilityId
      if (!facilityId) {
        return
      }
      const option = (this.facilityOptions || []).filter(item => item && item.value === facilityId)[0]
      this.form.bizType = 'facility'
      this.form.bizId = facilityId
      // 配套下拉的 label 就是「名称（编号）」，与后端 withCode 同口径，直接当归属名称用
      this.pickedName = (option && option.label) || ''
      // 环节级联状态不再相关（用户已换到配套层级）
      this.processLandId = ''
      this.processFacilityId = ''
      this.landOptions = []
      this.facilityOptions = []
      this.facilitySearching = false
      this.objectOptions = []
      this.errors = {}
      this.justUploaded = {}
      this.recentIds = {}
      this.tree = { groups: [] }
      this.treeReady = false
      // 在飞的环节 / 宗地候选请求全部作废
      this.invalidateRequests()
      this.loadTypes()
      // 重新拉该配套的候选，让「所属对象」下拉能显示已选中的这一条
      this.loadObjectOptions('')
      this.loadTree()
    },

    /**
     * 竞态守卫之一：登记「这一路候选又发起了一次请求」，返回本次的序号。
     *
     * ★ 级联的每一跳都是「先清空、再异步拉」。用户连着换两个宗地 / 两个配套时，
     *   前一次请求的响应可能后到，把后一次的结果覆盖掉 —— 表现是
     *   「有时候选了宗地，配套下拉却是空的（或者列的其实是上一个宗地的配套）」。
     *   序号是每路候选独立递增的，只有最后一次的响应会被采纳。
     *
     * @param {string} key 候选的种类：land / facility / process / object
     * @returns {number} 本次请求的序号
     */
    beginRequest (key) {
      const next = (this.requestSeq[key] || 0) + 1
      this.$set(this.requestSeq, key, next)
      return next
    },

    /** 竞态守卫之二：这次响应还是不是最新的（不是就整段丢弃，连错误提示一起丢） */
    isLatest (key, seq) {
      return this.requestSeq[key] === seq
    },

    /** 把四路候选的序号一起推进一格：在飞的那批响应全部过期（打开弹窗 / 换归属类型时用） */
    invalidateRequests () {
      const keys = ['land', 'facility', 'process', 'object', 'types', 'tree']
      keys.forEach(key => this.beginRequest(key))
      this.treeLoading = false
    },

    /**
     * 取选项背后的**业务行**（宗地 / 配套 / 环节那一行原始数据）。
     *
     * ★ 为什么不能直接用 change 事件抛回的 raw：ScreenSelect 的 change 第二个参数
     *   是**整个选项对象**（`{ value, label, disabled, raw }`），而不是选项里的 raw 字段
     *   （见 ScreenSelect#normalizedOptions 的 `raw: item` 与 handleSelect 的
     *   `$emit('change', option.value, option.raw)`）。
     *   本弹窗的选项把业务行放在 `raw` 上（`{ value: row.id, label, raw: row }`），
     *   所以 `raw.crzdbh` 永远是 undefined —— 后果是「选完宗地，配套候选一次都没去拉」，
     *   用户只看到空下拉：环节选不到 → 文件传不了（大屏端「环节进度无法上传」的根因）。
     *   ★ 优先按 value 回查本地 options（最稳，服务端补位的占位项也能命中），
     *   查不到再退回事件参数里的那一层。
     *
     * @param {Array} options 当前下拉的候选
     * @param {string} value  选中的值
     * @param {object} [raw]  ScreenSelect change 抛回的选项对象
     * @returns {object|null} 业务行；占位项（raw 为 null）返回 null
     */
    rowOfOption (options, value, raw) {
      const hit = (options || []).filter(item => item && item.value === value)[0]
      if (hit) {
        return hit.raw || null
      }
      return (raw && raw.raw) || null
    },

    /** 选项上显示给用户的名称（业务行缺失时用它兜底，别让归属名称变成空白） */
    labelOfOption (value) {
      const hit = (this.objectOptions || []).filter(item => item && item.value === value)[0]
      return (hit && hit.label) || ''
    },

    /**
     * 拉「所属对象」候选：值为真实 id、label 为可读名称。
     * ★ 这是「用户看到名称、系统存 id」的实现点：form.bizId 始终是 id。
     */
    loadObjectOptions (keyword) {
      const type = this.form.bizType
      if (!type) {
        this.objectOptions = []
        return
      }
      if (type === 'process') {
        this.loadProcessLandOptions(keyword)
        return
      }
      this.objectSearching = true
      const seq = this.beginRequest('object')
      const request = queryAttachmentObjectOptions(type, { keyword, limit: 50 })
      request.then((res) => {
        if (!this.isLatest('object', seq)) return
        if (!res || !res.success) throw new Error((res && res.message) || '归属对象候选加载失败')
        const rows = res.result || []
        const options = rows.map((row) => (type === 'land'
          ? { value: row.id, label: `${row.crzdbh || ''}${row.dkmc ? '　' + row.dkmc : ''}`, raw: row }
          : { value: row.id, label: `${row.ptxmmc || ''}${row.crzdbh ? '（' + row.crzdbh + '）' : ''}`, raw: row }
        ))
        // 已选中的那条若不在结果里就补进去，否则用户会以为选择被清掉了
        if (this.form.bizId && !options.some(item => item.value === this.form.bizId)) {
          options.unshift({ value: this.form.bizId, label: this.pickedName || this.form.bizId, raw: null })
        }
        this.objectOptions = options
      }).catch((e) => {
        if (!this.isLatest('object', seq)) return
        this.objectOptions = this.form.bizId
          ? [{ value: this.form.bizId, label: this.pickedName || this.form.bizId, raw: null }]
          : []
        this.errorMessage = `归属对象候选加载失败：${(e && e.message) || '未知错误'}`
      }).finally(() => {
        if (this.isLatest('object', seq)) {
          this.objectSearching = false
        }
      })
    },

    handleProcessLandSearch (keyword) {
      this.loadProcessLandOptions(String(keyword || '').trim())
    },

    loadProcessLandOptions (keyword) {
      this.objectSearching = true
      const seq = this.beginRequest('land')
      return queryAttachmentObjectOptions('land', { keyword, limit: 50 }).then((res) => {
        if (!this.isLatest('land', seq)) return
        if (!res || !res.success) throw new Error((res && res.message) || '宗地候选加载失败')
        const rows = res.result || []
        const options = rows.map((row) => ({
          value: row.id,
          label: `${row.crzdbh || ''}${row.dkmc ? '　' + row.dkmc : ''}`,
          raw: row
        }))
        if (this.processLandId && !options.some(item => item.value === this.processLandId)) {
          options.unshift({ value: this.processLandId, label: keyword || this.processLandId, raw: null })
        }
        this.landOptions = options
      }).catch((e) => {
        if (!this.isLatest('land', seq)) return
        this.landOptions = []
        this.errorMessage = `宗地候选加载失败：${(e && e.message) || '未知错误'}`
      }).finally(() => {
        if (this.isLatest('land', seq)) {
          this.objectSearching = false
        }
      })
    },

    handleProcessLandChange (value, raw) {
      this.processLandId = value || ''
      this.processFacilityId = ''
      this.form.bizId = ''
      this.pickedName = ''
      this.facilityOptions = []
      this.objectOptions = []
      this.tree = { groups: [] }
      this.treeReady = false
      // ★ 取业务行必须走 rowOfOption：change 的 raw 是选项对象，raw.crzdbh 取不到
      //   （见 rowOfOption 的注释）。这里拿不到 crzdbh 就拉不到配套候选，
      //   整条「宗地 → 配套 → 环节」的级联就断在第一步。
      const row = this.rowOfOption(this.landOptions, value, raw)
      if (row && row.crzdbh) {
        this.loadProcessFacilities(row.crzdbh)
      }
    },

    loadProcessFacilities (crzdbh) {
      if (!crzdbh) {
        this.facilityOptions = []
        this.facilitySearching = false
        return Promise.resolve()
      }
      const seq = this.beginRequest('facility')
      this.facilitySearching = true
      return queryAttachmentObjectOptions('processFacility', { crzdbh }).then((res) => {
        if (!this.isLatest('facility', seq)) return
        if (!res || !res.success) throw new Error((res && res.message) || '配套候选加载失败')
        const rows = res.result || []
        const options = rows.map((row) => ({
          value: row.id,
          label: `${row.ptxmmc || ''}${row.crzdbh ? '（' + row.crzdbh + '）' : ''}`,
          raw: row
        }))
        if (this.processFacilityId && !options.some(item => item.value === this.processFacilityId)) {
          options.unshift({ value: this.processFacilityId, label: this.processFacilityId, raw: null })
        }
        this.facilityOptions = options
      }).catch((e) => {
        if (!this.isLatest('facility', seq)) return
        this.facilityOptions = []
        this.errorMessage = `配套候选加载失败：${(e && e.message) || '未知错误'}`
      }).finally(() => {
        if (this.isLatest('facility', seq)) {
          this.facilitySearching = false
        }
      })
    },

    handleProcessFacilityChange () {
      this.form.bizId = ''
      this.pickedName = ''
      this.objectOptions = []
      this.tree = { groups: [] }
      this.treeReady = false
      this.loadProcessOptions()
    },

    loadProcessOptions () {
      if (!this.processFacilityId) {
        this.objectOptions = []
        this.objectSearching = false
        return Promise.resolve()
      }
      this.objectSearching = true
      const seq = this.beginRequest('process')
      return queryAttachmentObjectOptions('process', { ptId: this.processFacilityId }).then((res) => {
        if (!this.isLatest('process', seq)) return
        if (!res || !res.success) throw new Error((res && res.message) || '环节候选加载失败')
        const rows = res.result || []
        const options = rows.map((row) => ({
          // 配置项 lcId 不是附件外键；只有真实进度表主键 progressId 才允许提交。
          value: row.progressId || `unregistered:${row.lcId}`,
          label: `${row.stageName || ''} / ${row.lcName || ''}${row.progressId ? '' : '（未登记进度，请先保存）'}`,
          disabled: !row.progressId,
          raw: row
        }))
        if (this.form.bizId && !options.some(item => item.value === this.form.bizId)) {
          options.unshift({ value: this.form.bizId, label: this.pickedName || this.form.bizId, raw: null })
        }
        this.objectOptions = options
      }).catch((e) => {
        if (!this.isLatest('process', seq)) return
        this.objectOptions = []
        this.errorMessage = `环节候选加载失败：${(e && e.message) || '未知错误'}`
      }).finally(() => {
        if (this.isLatest('process', seq)) {
          this.objectSearching = false
        }
      })
    },

    handleObjectSearch (keyword) {
      if (this.form.bizType !== 'process') {
        this.loadObjectOptions(String(keyword || '').trim())
      }
    },

    /** 选中归属对象：记下名称，并**立刻加载该对象的材料目录树** */
    handleObjectChange (value, raw) {
      this.errors = Object.assign({}, this.errors, { bizId: '' })
      if (!value) {
        this.pickedName = ''
        this.tree = { groups: [] }
        this.treeReady = false
        return
      }
      // ★ 取业务行必须走 rowOfOption（见其注释）：直接读 raw.stageName / raw.dkmc
      //   全是 undefined，归属名称会变成空串或「 / 」，而 bizKey 又是列表里
      //   「这条附件属于谁」的展示列 —— 空着等于这条记录看不出挂在哪。
      const row = this.rowOfOption(this.objectOptions, value, raw)
      const label = this.labelOfOption(value)
      if (row && this.form.bizType === 'process') {
        // 环节的展示名 = 阶段 / 环节（缺阶段时只显示环节名）
        this.pickedName = row.lcName
          ? (row.stageName ? `${row.stageName} / ${row.lcName}` : row.lcName)
          : label
      } else if (row && this.form.bizType === 'land') {
        // 与后端 requireBizDisplayName / withCode 同口径：名称（编号）
        const name = String(row.dkmc || '').trim()
        const code = String(row.crzdbh || '').trim()
        this.pickedName = name ? (code ? `${name}（${code}）` : name) : (code || label)
      } else if (row) {
        this.pickedName = `${row.ptxmmc || ''}${row.crzdbh ? '（' + row.crzdbh + '）' : ''}`.trim() || label
      } else {
        // 服务端补位的占位项（raw 为 null）：只能拿下拉上显示的名称
        this.pickedName = label || this.pickedName || value
      }
      this.tree = { groups: [] }
      this.treeReady = false
      this.justUploaded = {}
      this.recentIds = {}
      this.loadTree()
    },

    /* ---------------- 材料目录树 ---------------- */

    /**
     * 加载该归属对象的材料目录（含已有文件）。
     *
     * @param {boolean} [silent] true = 后台静默刷新：不摆 loading、不清空列表。
     *
     * ★ 为什么必须有 silent：上传成功后每落库一份就要刷新一次树，
     *   如果每次都走「loading 隐藏整棵树 → 请求 → 重建」，
     *   传一个多文件批次时界面会连续闪烁十几次；而且用户的展开/收起状态
     *   也会被视觉上打断。静默刷新只替换数据，结构原地更新。
     */
    loadTree (silent) {
      const seq = this.beginRequest('tree')
      if (!this.form.bizId) {
        this.treeLoading = false
        return
      }
      if (!silent) {
        this.treeLoading = true
      }
      const bizId = this.form.bizId
      const bizType = this.form.bizType
      const current = () => this.isLatest('tree', seq) && bizId === this.form.bizId && bizType === this.form.bizType
      return queryAttachmentTree(bizType, bizId).then((res) => {
        // 请求期间用户可能已经换了归属对象：丢弃过期响应，避免把别的对象的树填进来
        if (!current()) {
          return
        }
        this.tree = (res && res.success && res.result) ? res.result : { groups: [] }
        this.treeReady = true
        this.applyFocusType()
      }).catch(() => {
        if (current()) {
          this.tree = { groups: [] }
          this.treeReady = true
          this.applyFocusType()
        }
      }).finally(() => {
        if (current()) {
          this.treeLoading = false
        }
      })
    },

    isExpanded (key) {
      return this.collapsed.indexOf(key) < 0
    },

    /**
     * 应用「本次上传到哪个材料类型」的聚焦：只展开目标类型，其余全收起。
     *
     * ★ 只在树第一次回来时应用一次（focusApplied），之后用户自己点开的类型
     *   不再被静默收回去 —— 聚焦是打开弹窗那一刻的定位，不是常驻约束。
     * ★ 必须等树回来才应用：分组的 key 由后端给（`type:bizId:码`），
     *   而「还没有文件的类型」用前端造的 `empty:码`；树到达前后 key 会变，
     *   提前按 key 收起，等数据回来就一条也对不上了。
     */
    applyFocusType () {
      if (!this.focusFileType || this.focusApplied) return
      const list = this.groups || []
      if (!list.length) return
      const target = String(this.focusFileType)
      this.collapsed = list
        .filter(group => String(group.fileType) !== target)
        .map(group => group.key)
      this.focusApplied = true
    },

    toggle (key) {
      const index = this.collapsed.indexOf(key)
      if (index > -1) {
        this.collapsed.splice(index, 1)
      } else {
        this.collapsed.push(key)
      }
    },

    /* ---------------- 在某个材料类型下上传 ---------------- */

    /**
     * 点某个类型的「选择文件 / 选择文件夹」：记下目标类型，唤起对应的选择器。
     * ★ 用户不需要选材料类型 —— 点哪个类型就归到哪个类型。
     *
     * ★ 为什么要「先记类型，再异步等 success」：
     *   ScreenUpload 自己维护队列与进度，success 是**逐个文件**抛出的，
     *   它并不知道这些文件属于哪个材料类型 —— 类型是「点哪个按钮」决定的，
     *   所以点的时候记下来，success 时用这个记录去登记。
     *   中途不许换类型（busy 时按钮禁用），避免记错。
     */
    triggerPick (mode, group) {
      if (this.busy) return
      // 打开系统选择器不等于开始上传：先只记 pending，实际选中并起传后才置 uploadingType。
      this.pendingType = group.fileType
      this.uploadTarget = { bizType: this.form.bizType, bizId: this.form.bizId, bizKey: this.pickedName || null }
      this.rejected = []
      this.errorMessage = ''
      const uploader = mode === 'folder' ? this.$refs.folderUploader : this.$refs.fileUploader
      if (!uploader) {
        this.pendingType = ''
        return
      }
      // ScreenUpload 的公开触发方法：清空 value 后 click，保证再选同一文件仍触发 change
      uploader.handleTriggerClick()
    },

    /**
     * 取消「这一次选择」的临时状态（还没起传时调用）。
     *
     * ★ 这里**不能**用定时器猜「用户是否取消了」，曾经有过一版兜底：
     *   监听 window focus，窗口重新获得焦点 400ms 后若还没开始上传就把状态清掉
     *   （理由是「Chromium 部分版本不派发 input cancel」）。
     *   它在目录上传上是**必然误伤**的：选完文件夹后 Chromium 会先弹一次
     *   「此网站要上传 N 个文件」的确认框，用户点「上传」之前 focus 事件就已经到过页面了——
     *   于是 400ms 后 pendingType 被清空，而随后到达的 change 照常开始上传，
     *   结果「字节传上去了、材料类型却是空的」：一个文件都登记不进目录、界面毫无反馈。
     *   这正是「选择文件夹后系统没有反应」的成因（选文件时没有这个确认框，所以只有目录上传会撞上）。
     *
     * ★ 现在只由两条**确定的**信号触发复位：原生 input 的 cancel 事件、
     *   以及 change 里拿到 0 个文件（见 ScreenUpload.handleFileChange）。
     *   其余情况下 pendingType 一直留着 —— 它不影响任何界面状态，
     *   只是「这次选择归到哪个材料类型」的答案，留到 change 到达为止。
     */
    resetPickState () {
      this.pendingType = ''
      this.uploadingType = ''
      this.batchRunning = false
      this.percent = 0
    },

    handlePickerCancel () {
      if (!this.batchRunning) {
        this.resetPickState()
      }
    },

    /** 校验未通过（ScreenUpload 已把清单显示在自己内部，这里汇总到弹窗级别） */
    handleRejected (reason) {
      this.errorMessage = reason || '有文件未通过校验'
      // reject 事件逐个抛出，下一拍才能知道是否还有合法文件进入上传；全部拒绝时立即解锁。
      this.$nextTick(() => {
        const fileUploading = this.$refs.fileUploader && this.$refs.fileUploader.uploading
        const folderUploading = this.$refs.folderUploader && this.$refs.folderUploader.uploading
        if (!this.batchRunning && !fileUploading && !folderUploading) {
          this.resetPickState()
        }
      })
    },

    /** 网络层/服务端失败：ScreenUpload 会终止整批 */
    handleUploadError (message) {
      this.resetPickState()
      this.errorMessage = message || '上传失败'
    },

    /** 整批进度（0-100）：由当前在传的那个 ScreenUpload 抛出 */
    handleProgress (percent) {
      if (this.pendingType) {
        this.uploadingType = this.pendingType
      }
      this.percent = Number(percent) || 0
      this.batchRunning = true
    },

    /**
     * ScreenUpload 的上传态变化。
     * 起传时把 pendingType 固化为 uploadingType；完成、失败或中止后统一解锁。
     */
    handleUploadingChange (uploading) {
      if (uploading) {
        if (this.pendingType) {
          this.uploadingType = this.pendingType
        }
        this.batchRunning = true
        return
      }
      this.resetPickState()
      // 整批结束后静默刷新一次树（不摆 loading，避免最后再闪一下）
      this.loadTree(true)
    },

    /**
     * 单个文件**第一步成功后**（字节已落盘）触发：立刻登记元数据。
     *
     * ★ 这里承接的是「第二步」：文件已经在服务器上，把它挂到业务对象与材料类型上。
     *   登记失败不会让 ScreenUpload 重传字节（那样会浪费一次上传），
     *   而是记进失败清单、由用户在列表里看到「文件在盘上但没登记」。
     *
     * ★ 勾了「解压压缩包」且这份是 zip/rar/7z 时改走解压：
     *   包里每个文件单独登记成一条附件，压缩包本身**不登记**
     *   （业务口径 2026-12-03：解压成功不留压缩包；失败才按普通文件保留）。
     */
    handleUploaded (payload) {
      const file = payload && payload.file
      const storePath = payload && payload.storePath
      // ★ 兜一层：目标类型正常在起传时就固化进 uploadingType，这里再回读 pendingType，
      //   是为了让「类型暂时丢了」不至于变成静默丢件（见下面那条显式报错）。
      const typeCode = this.uploadingType || this.pendingType
      if (!file || !storePath) {
        return
      }
      if (!typeCode) {
        // 宁可报错也不静默：这是「字节已经上去了、却挂不到任何材料类型」的状态，
        // 用户必须知道要去重传，否则会以为系统没有反应（历史 bug 的实际表现）。
        this.errorMessage = `${file.name}：文件已上传到服务器，但没有确定材料类型，未能登记到目录，请重新在该类型下选择文件`
        return
      }
      const target = Object.assign({}, this.uploadTarget || { bizType: this.form.bizType, bizId: this.form.bizId, bizKey: this.pickedName || null })
      this.savingCount += 1
      const pending = this.unzipArchive && isArchiveFile(file.name)
        ? this.extractAndRegister(file, typeCode, storePath, target)
        : this.saveMeta(file, typeCode, storePath, target).then((record) => {
          if (!record) {
            return
          }
          // 只有字节落盘且元数据登记成功才计入成功数，不能把“盘上有文件”当成上传闭环完成。
          this.doneCount += 1
          // ★ 用**服务端返回的那条记录**（带 id、带它算出的字节数）记「刚上传」，
          //   而不是用本地 file 对象拼一条：
          //   本地 file.size 与服务端存的字节可能差一点点，两份记录并列显示时
          //   就会出现「同一个文件两个大小」。同一份数据只留一个来源。
          this.upsertRecent(typeCode, record)
          // 每成功一份就通知父组件刷新，列表及时显示已完成登记的附件
          this.$emit('ok')
          // ★ 静默刷新（不摆 loading、不清空列表），否则每传一份就整棵树重建一次 —— 界面闪烁
          this.loadTree(true)
        })
      return pending.catch((e) => {
        this.errorMessage = `${file.name}：${(e && e.message) || '附件登记失败'}`
      }).finally(() => {
        this.savingCount -= 1
      })
    },

    /** 开关变化：只记状态，不起任何请求（开关本身不触发上传） */
    handleUnzipChange (event) {
      this.unzipArchive = !!(event && event.target && event.target.checked)
    },

    /**
     * 解压 → 逐个登记。
     *
     * <p>★ 解压失败不能让文件消失：把压缩包本身按普通文件登记，并如实报原因。
     *
     * @param {File} file       浏览器里的原始压缩包（取名字与字节数兜底）
     * @param {string} typeCode 目标材料类型
     * @param {string} storePath 压缩包的相对存储路径
     */
    extractAndRegister (file, typeCode, storePath, target) {
      return extractArchive(storePath, file.name).then((res) => {
        const payload = (res && res.success && res.result) || {}
        const items = payload.files || []
        if (!items.length) {
          throw new Error((res && res.message) || '压缩包内没有可解压的文件')
        }
        return this.saveExtractedFiles(items, typeCode, target).then((stat) => {
          const parts = []
          if (stat.failed) {
            parts.push(`${stat.failed} 个文件登记失败`)
          }
          const skippedText = describeSkipped(payload.skipped)
          if (skippedText) {
            parts.push(skippedText)
          }
          // 少了几份必须说清楚，否则用户会认为系统吞了文件
          this.errorMessage = parts.length ? `「${file.name}」：${parts.join('，')}` : ''
          if (stat.ok > 0) {
            this.$emit('ok')
            this.loadTree(true)
          }
        })
      }).catch((e) => {
        const reason = (e && e.message) || '解压失败'
        this.errorMessage = `「${file.name}」未解压（${reason}），已按普通文件保存`
        return this.saveMeta(file, typeCode, storePath, target).then((record) => {
          if (!record) {
            return
          }
          this.doneCount += 1
          this.upsertRecent(typeCode, record)
          this.$emit('ok')
          this.loadTree(true)
        })
      })
    },

    /**
     * 把解出来的文件逐个登记（串行，与单独上传同一套校验）。
     * 单个失败不影响其余，失败数回给调用方汇总提示。
     *
     * @returns {Promise<{ok:number, failed:number}>}
     */
    saveExtractedFiles (items, typeCode, target) {
      const stat = { ok: 0, failed: 0 }
      let chain = Promise.resolve()
      items.forEach((item) => {
        chain = chain.then(() => this.saveMetaOf(item, typeCode, target).then((record) => {
          if (record) {
            stat.ok += 1
            this.doneCount += 1
            this.upsertRecent(typeCode, record)
          } else {
            stat.failed += 1
          }
        }).catch(() => {
          stat.failed += 1
        }))
      })
      return chain.then(() => stat)
    },

    /**
     * 第二步：落库（材料类型由「点哪个类型」决定）。
     * @returns {Promise<object>} 落库后的附件记录（saveAttachment 的 result）
     */
    saveMeta (file, typeCode, storePath, target) {
      return this.saveMetaOf({
        fileName: file.name,
        fileSize: file.size,
        fileExt: resolveExt(file.name),
        contentType: file.type || null,
        storePath
      }, typeCode, target)
    },

    /**
     * 登记一条附件（单个文件与解压出来的文件共用）。
     * ★ 解压出来的文件没有 File 对象：文件名/大小/扩展名都来自后端解压结果，
     *   这里只做字段搬运，不重新猜测。
     */
    saveMetaOf (item, typeCode, target) {
      const owner = target || { bizType: this.form.bizType, bizId: this.form.bizId, bizKey: this.pickedName || null }
      const data = {
        bizType: owner.bizType,
        bizId: owner.bizId,
        // bizKey 存可读名称（列表与检索直接展示它，避免每次联表）
        bizKey: owner.bizKey,
        fileType: typeCode,
        fileName: item.fileName,
        fileExt: item.fileExt || resolveExt(item.fileName),
        fileSize: item.fileSize,
        contentType: item.contentType || null,
        storeType: 'local',
        storePath: item.storePath,
        sortNo: null
      }
      return saveAttachment(data).then((res) => {
        if (!res || !res.success) {
          throw new Error((res && res.message) || '附件登记失败')
        }
        return res.result || null
      })
    },

    /**
     * 某个类型下要显示的文件：**已有文件与刚上传的合并成一份**。
     *
     * ★ 为什么要合并：分开渲染会让同一条附件出现两次 ——
     *   服务端刷新回来一次、「刚刚上传」本地记一次；
     *   而且两处的体积来源不同（服务端存的字节 vs 浏览器报的 file.size），
     *   显示出来就是「两个文件、大小还不一样」。
     *
     * ★ 去重按 **id**：saveAttachment 返回的就是落库后的记录（带 id），
     *   所以「刚上传」与「服务端刷新回来的」是同一条的两个副本；
     *   合并时以服务端那份为准（readableSize / uploadTime 都是权威值），
     *   只保留「刚上传」这个标记用于显示绿色。
     *
     * ★ 本地有、服务端这次还没返回的（树刷新有延迟）补在末尾，
     *   否则用户会看到「刚传的忽然不见了」。
     */
    visibleFilesOf (group) {
      const serverFiles = (group && group.files) || []
      const serverIds = {}
      serverFiles.forEach((file) => { serverIds[file.id] = true })
      const merged = serverFiles.map(file => Object.assign({}, file, {
        local: !!this.recentIds[file.id]
      }))
      const pending = this.justUploaded[group && group.fileType] || []
      pending.forEach((item) => {
        if (item.id && serverIds[item.id]) {
          return
        }
        merged.push(item)
      })
      return merged
    },

    /**
     * 记下「刚上传」的一条（幂等：同一条重复回调不会变成两条）。
     * @param {string} typeCode 材料类型码
     * @param {object} record   落库后的附件记录（含 id 与服务端算出的字节数）
     */
    upsertRecent (typeCode, record) {
      if (!typeCode || !record) {
        return
      }
      const next = Object.assign({}, this.justUploaded)
      const list = (next[typeCode] || []).filter(item => item.id !== record.id)
      list.push(Object.assign({}, record, { local: true }))
      next[typeCode] = list
      this.justUploaded = next
      if (record.id) {
        this.recentIds = Object.assign({}, this.recentIds, { [record.id]: true })
      }
    }
  }
}
</script>

<style scoped lang="less">
@import '~@/components/screen/styles/screen-mixins.less';

/*
 * 设计口径（来自 ui-ux-pro-max 的企业级密集面板建议）：
 *   · 目录用强调蓝、文件用弱化的中性色 —— 一眼分得清「容器」与「内容」
 *   · 8px 间距节奏；hover 150-250ms；不做多余装饰与重阴影
 *   · 密集排布（这是要在弹窗里放下十几个材料类型的面板）
 */
.attachment-upload {
  display: flex;
  flex-direction: column;
  gap: var(--screen-space-3);

  &__section {
    display: flex;
    flex-direction: column;
    gap: var(--screen-space-2);
    padding: var(--screen-space-3);
    background: rgba(6, 20, 40, 0.5);
    border: 1px solid var(--screen-border-soft);
    border-radius: var(--screen-radius);

    // 目录树这一段要吃掉弹窗的剩余高度，自己内部滚动
    &--tree {
      flex: 1 1 auto;
      min-height: 200px;
      max-height: 46vh;
      overflow-y: auto;
      .screen-scrollbar();
    }
  }

  &__grid {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--screen-space-3) var(--screen-space-4);
  }

  &__picked {
    margin: 4px 0 0;
    font-size: var(--screen-font-xs);
    line-height: 1.6;
    color: var(--screen-text-mute);

    b {
      color: var(--screen-accent-soft);
      font-weight: 600;
    }
  }

  /*
   * 整段归属的说明条（跨两列）。
   * ★ 与 __picked 的分工：__picked 是某个字段的补充信息（渲染在字段下方、不占宽度）；
   *   这条解释的是「这一整段归属为什么走不通」，所以要占满一行，并带一点底色
   *   把它和上面的表单分开 —— 它不是一个字段的提示，是一段路的替代走法。
   */
  &__notice {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 4px 6px;
    margin: 0;
    padding: 6px var(--screen-space-2);
    font-size: var(--screen-font-xs);
    line-height: 1.7;
    color: var(--screen-text-sub);
    background: rgba(245, 165, 36, 0.08);
    border-left: 2px solid rgba(245, 165, 36, 0.55);
    border-radius: var(--screen-radius-sm);
  }

  &__notice-icon {
    flex: 0 0 auto;
    color: var(--screen-warning);
  }

  /*
   * 行内动作（「改传到该配套项目」这类）。
   * ★ 做成链接式而不是第二个按钮：它是一句话里的一个动作，
   *   和上面那两个下拉框不是同一层级的操作，给按钮外观会抢走注意力。
   * ★ 下划线用 dashed 而不是实线：与「可点击的文字」区分开，避免被当成普通链接。
   */
  &__inline-action {
    padding: 0 2px;
    font-family: inherit;
    font-size: var(--screen-font-xs);
    color: var(--screen-accent-soft);
    background: none;
    border: 0;
    border-bottom: 1px dashed rgba(103, 178, 255, 0.5);
    cursor: pointer;
    transition: color var(--screen-duration) var(--screen-ease);
    .screen-focus-ring();

    &:hover {
      color: var(--screen-accent-bright);
    }
  }

  &__tree-head {
    display: flex;
    align-items: baseline;
    gap: var(--screen-space-3);
    flex-wrap: wrap;
  }

  &__section-title {
    display: flex;
    align-items: center;
    gap: 6px;
    margin: 0;
    font-size: var(--screen-font-md);
    font-weight: 600;
    color: var(--screen-text);

    /deep/ .screen-icon {
      color: var(--screen-accent);
    }
  }

  &__tree-hint {
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  /*
   * 解压开关：靠右贴在目录标题行末尾。
   * ★ 用原生 checkbox + accent-color，而不是自绘一套：大屏组件库里没有 Checkbox，
   *   自绘会与其它表单控件的焦点环 / 深浅色不一致（import 弹窗里的「跳过错误行」同理）。
   */
  &__unzip {
    margin-left: auto;
    display: inline-flex;
    align-items: center;
    gap: 6px;
    font-size: var(--screen-font-xs);
    color: var(--screen-text-sub);
    white-space: nowrap;
    cursor: pointer;
    .screen-focus-ring();
  }

  &__unzip-check {
    width: 13px;
    height: 13px;
    margin: 0;
    accent-color: var(--screen-accent);
    cursor: pointer;
  }

  &__placeholder {
    margin: 0;
    padding: var(--screen-space-4) 0;
    font-size: var(--screen-font-xs);
    line-height: 1.8;
    color: var(--screen-text-mute);
    text-align: center;
  }

  /* ---------- 材料类型节点 ---------- */
  &__group {
    border-bottom: 1px solid var(--screen-border-soft);

    &:last-of-type {
      border-bottom: 0;
    }

    &.is-uploading {
      background: rgba(103, 178, 255, 0.06);
      border-radius: var(--screen-radius-sm);
    }
  }

  &__group-head {
    display: flex;
    align-items: center;
    gap: var(--screen-space-2);
    min-width: 0;
    padding: 6px var(--screen-space-2);
    border-radius: var(--screen-radius-sm);
    transition: background var(--screen-duration) var(--screen-ease);

    &:hover {
      background: rgba(255, 255, 255, 0.04);
    }
  }

  &__group-toggle {
    flex: 0 1 auto;
    display: inline-flex;
    align-items: center;
    gap: 5px;
    min-width: 0;
    padding: 0;
    font-family: inherit;
    font-size: var(--screen-font-xs);
    font-weight: 600;
    color: var(--screen-text);
    background: none;
    border: 0;
    cursor: pointer;
    .screen-focus-ring();
  }

  &__folder {
    // 目录用强调色：与下面的文件行形成「容器 / 内容」的层级差
    flex: 0 0 auto;
    color: var(--screen-accent);
  }

  &__group-name {
    min-width: 0;
    .screen-ellipsis();
  }

  &__group-badge {
    flex: 0 0 auto;
    font-family: var(--screen-font-number-family);
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  /* 两个上传入口：选择文件 / 选择文件夹 */
  &__group-ops {
    flex: 0 0 auto;
    display: inline-flex;
    align-items: center;
    gap: 4px;
  }

  &__op {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    padding: 2px 8px;
    font-family: inherit;
    font-size: var(--screen-font-xs);
    color: var(--screen-accent-soft);
    background: rgba(103, 178, 255, 0.1);
    border: 1px solid rgba(103, 178, 255, 0.28);
    border-radius: var(--screen-radius-sm);
    cursor: pointer;
    transition: background var(--screen-duration) var(--screen-ease),
      border-color var(--screen-duration) var(--screen-ease);
    .screen-focus-ring();

    &:hover:not(:disabled) {
      background: rgba(103, 178, 255, 0.2);
      border-color: rgba(103, 178, 255, 0.5);
    }

    &:disabled {
      opacity: 0.45;
      cursor: not-allowed;
    }
  }

  /* 当前在传类型的整批进度 */
  &__progress {
    display: flex;
    align-items: center;
    gap: var(--screen-space-2);
    padding: 0 var(--screen-space-2) 6px 30px;
  }

  &__track {
    flex: 1 1 auto;
    height: 4px;
    overflow: hidden;
    background: rgba(255, 255, 255, 0.1);
    border-radius: var(--screen-radius-pill);
  }

  &__fill {
    display: block;
    height: 100%;
    background: var(--screen-accent);
    border-radius: var(--screen-radius-pill);
    transition: width 200ms var(--screen-ease);
  }

  &__percent {
    flex: 0 0 auto;
    font-family: var(--screen-font-number-family);
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
  }

  /* 校验未通过的清单 */
  &__rejects {
    margin: 0;
    padding: 0 var(--screen-space-2) 6px 30px;
    list-style: none;
    font-size: var(--screen-font-xs);
    line-height: 1.7;
    color: var(--screen-danger);
  }

  /* ---------- 文件行 ---------- */
  &__files {
    margin: 0;
    padding: 0 0 6px;
    list-style: none;
  }

  &__file {
    display: flex;
    align-items: center;
    gap: 6px;
    min-width: 0;
    // 缩进一级：文件属于上面那个材料类型
    padding: 3px var(--screen-space-2) 3px 30px;
    font-size: var(--screen-font-xs);

    &.is-new {
      color: var(--screen-success);
    }

    &.is-empty {
      padding-left: 30px;
      color: var(--screen-text-mute);
      font-size: var(--screen-font-xs);
    }
  }

  &__file-icon {
    flex: 0 0 auto;
    // 文件用中性色，把强调色留给目录
    color: var(--screen-text-mute);

    &.is-new {
      color: var(--screen-success);
    }
  }

  &__file-name {
    flex: 1 1 auto;
    min-width: 0;
    color: var(--screen-text-sub);
    .screen-ellipsis();
  }

  &__file-size {
    flex: 0 0 auto;
    font-family: var(--screen-font-number-family);
    color: var(--screen-text-mute);
  }

  &__file-tag {
    flex: 0 0 auto;
    padding: 0 6px;
    font-size: var(--screen-font-xs);
    color: var(--screen-text-mute);
    background: rgba(255, 255, 255, 0.06);
    border-radius: var(--screen-radius-pill);

    &.is-new {
      color: var(--screen-success);
      background: rgba(67, 233, 114, 0.12);
    }
  }

  /* ---------- 隐藏的文件输入（1px + 裁切，保留在可访问树里） ---------- */
  &__input {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    margin: -1px;
    overflow: hidden;
    clip-path: inset(50%);
    white-space: nowrap;
    border: 0;
  }

  /*
   * 上传控件容器：只保留 ScreenUpload 的「隐藏 input」，
   * 它的按钮（trigger 插槽里那个）与进度/校验清单由本弹窗自己渲染 ——
   * 否则同一份信息会在界面上出现两遍。
   * 用 clip 而不是 display:none：display:none 的 input 在部分浏览器里
   * 无法被 .click() 唤起选择框。
   */
  &__uploaders {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);

    /deep/ .screen-upload__input {
      width: 1px;
      height: 1px;
    }
  }

  &__hidden-trigger {
    // 这个按钮只作为 ScreenUpload 的 trigger 插槽占位，实际点击由树上的按钮代理
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    border: 0;
    opacity: 0;
    pointer-events: none;
  }

  /* ---------- 反馈 ---------- */
  &__alert {
    display: flex;
    align-items: flex-start;
    gap: 6px;
    margin: 0;
    padding: 6px var(--screen-space-2);
    font-size: var(--screen-font-xs);
    line-height: 1.7;
    border-radius: var(--screen-radius-sm);

    &.is-error {
      color: var(--screen-danger);
      background: rgba(255, 107, 90, 0.08);
    }

    &.is-success {
      color: var(--screen-success);
      background: rgba(67, 233, 114, 0.08);
    }
  }

  &__foot {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--screen-space-3);
    flex-wrap: wrap;
    padding-top: var(--screen-space-3);
    border-top: 1px solid var(--screen-border-soft);
  }

  &__foot-hint {
    flex: 1 1 320px;
    min-width: 0;
    font-size: var(--screen-font-xs);
    line-height: 1.7;
    color: var(--screen-text-mute);
  }
}

@media (max-width: 900px) {
  .attachment-upload__grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
