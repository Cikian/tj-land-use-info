import { javaPostAction } from '@/api/manageJava'

/**
 * 压缩包解压（经营性用地 / 配套项目附件、档案卷内文件上传时可选）
 *
 * 后端：org.jeecg.modules.land.common.controller.ArchiveExtractController
 * 接口：POST /land/common/archive/extract
 * 权限：land:data:attachment **或** land:archive:add / edit（任一即可）
 *
 * ★ 必须走 {@link javaPostAction}（Java 业务后端），不能用中台的 postAction：
 *   本接口由 jeecg（Spring Boot）提供，中台地址上没有它（见 components/screen/README.md）。
 *
 * ★ 为什么解压在后端：
 *   浏览器能解 zip，但解不了 7z / rar。要「支持三种格式」就只能在服务端解。
 *
 * ★ 为什么本接口**不落库**、只回清单：
 *   附件与档案是两套完全不同的登记规则（附件要 bizType/bizId/材料类型并写变更留痕；
 *   档案的卷内文件必须挂末级档案类别、随档案一起提交）。解压只解决「文件在哪」，
 *   登记仍走各自原有的保存入口 —— 否则这里要复制两套业务校验，一改就漏。
 *
 * ★ 与上传的两步关系（顺序不能反）：
 *   1. 先把压缩包字节传上去（`/sys/common/upload`），拿到 storePath；
 *   2. 用这个 storePath 调本接口解压，拿到「解出来的每个文件」的 storePath；
 *   3. 逐个登记（附件走 `/land/data/attachment/save`，档案随档案一起提交）。
 *
 * ★ 业务口径（2026-12-03 确认）：
 *   · 默认**不解压**，用户勾选才解；
 *   · 解压成功后**不留压缩包**（分类下只看到解出来的文件）；
 *   · 解压失败 / 一个文件都没解出来时，压缩包按普通文件保留 —— 不能让用户的文件消失。
 */

export const archiveExtractUrl = {
  extract: '/land/common/archive/extract'
}

/** 可解压的压缩包扩展名（与后端 ArchiveExtractSupport.ARCHIVE_EXTS 一致） */
export const ARCHIVE_EXTS = ['zip', 'rar', '7z']

/** 文件名（或扩展名）是不是可解压的压缩包 */
export function isArchiveFile (fileNameOrExt) {
  if (!fileNameOrExt) {
    return false
  }
  const text = String(fileNameOrExt).toLowerCase()
  const ext = text.indexOf('.') > -1 ? text.slice(text.lastIndexOf('.') + 1) : text
  return ARCHIVE_EXTS.indexOf(ext) > -1
}

/**
 * 解压一个**已上传**的压缩包。
 *
 * @param {string} storePath     压缩包的相对存储路径（上传接口返回的那个值）
 * @param {string} [archiveName] 压缩包原始文件名，仅用于日志与提示回显
 * @returns {Promise} result 为
 *   { format, archiveName, total, skippedCount,
 *     files:   [{ fileName, fileExt, fileSize, storePath }],
 *     skipped: [{ name, reason }] }
 *   `total === 0` 表示一个都没解出来（空包 / 全被白名单挡掉 / 格式不支持），
 *   调用方此时应把压缩包本身按普通文件登记。
 */
export function extractArchive (storePath, archiveName) {
  return javaPostAction(archiveExtractUrl.extract, { storePath, archiveName })
}

/**
 * 把「跳过的条目」拼成一句用户能看懂的话（没有跳过时返回空串）。
 *
 * ★ 为什么要显示：50 个文件解开 47 个，用户必须知道另外 3 个为什么没进来，
 *   否则只会认为「系统吞了我的文件」。
 */
export function describeSkipped (skipped, max) {
  const list = skipped || []
  if (!list.length) {
    return ''
  }
  const limit = max || 3
  const head = list.slice(0, limit).map(item => `${item.name}：${item.reason}`).join('；')
  return `${list.length} 个文件未解出（${head}${list.length > limit ? ' 等' : ''}）`
}

export default {
  archiveExtractUrl,
  ARCHIVE_EXTS,
  isArchiveFile,
  extractArchive,
  describeSkipped
}
