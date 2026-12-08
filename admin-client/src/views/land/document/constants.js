/**
 * 收发文（收文 / 发文）展示口径 —— 唯一实现，列表 / 详情 / 流转弹窗共用。
 *
 * 「归档」列回答的是「这条公文有没有归入案卷」，不是「它所在的案卷走到哪一步」：
 *   · 没有 archiveId → 未归档；
 *   · 有 archiveId   → 已归档（归档动作已完成，附件已经进卷）；
 *   · 例外：案卷仍是「归档中」（空卷，本次没有实体文件归入）→ 归档中，
 *     不能因为 archiveId 有值就说成已归档（P1-11 第 5 条）。
 *
 * ★ 为什么不直接显示 archiveStatus（2026-12-01 用户反馈「发文已归档，显示未归档」）：
 *   收发文归档会**复用同项目已有案卷**（`ArchiveServiceImpl#findReuseCaseFile`），
 *   而复用只追加卷内文件、不动旧卷状态（同文件 `appendFiles` 的说明），
 *   于是「卷里有文件、状态却还是未归档」的案卷（如 DA-2026-0005）会把已归档的公文
 *   显示成「未归档」，还与同一页的统计卡 /「归档情况」筛选（按 archive_id 计数）自相矛盾。
 *   案卷自身的 未归档 / 审核中 属档案侧进度，到「档案管理 → 档案维护」看，
 *   不能反过来把公文说成没归档。
 */

/** 公文是否已归入案卷（archiveId 由归档接口回写） */
export function isDocArchived (doc) {
  return !!(doc && doc.archiveId)
}

/**
 * 「归档」列文案
 * @param {object} doc 收文 / 发文行（需带 archiveId 与 archiveStatus）
 * @returns {string} 已归档 / 归档中 / 未归档
 */
export function docArchiveText (doc) {
  if (!isDocArchived(doc)) {
    return '未归档'
  }
  return doc.archiveStatus === '归档中' ? '归档中' : '已归档'
}

/**
 * 「归档」标签颜色：已归档绿、归档中蓝、未归档走 antd 默认灰。
 * ★ 未归档必须返回 undefined，不能写 'default'——'default' 不是 antd 预设色，
 *   会被当成自定义色渲染成白底白字（看不见），档案模块踩过同一个坑。
 */
export function docArchiveColor (doc) {
  const text = docArchiveText(doc)
  if (text === '已归档') {
    return 'green'
  }
  if (text === '归档中') {
    return 'blue'
  }
  return undefined
}
