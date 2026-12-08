-- =============================================================================
-- 竣工验收历史档案 · 扫描件关联表（1:N 改造）
-- 目标库：tj-jyxyd（JeecgBoot 3.4.3 单体版 / MySQL 5.7）
--
-- ★★ 为什么要这张表（2026-11-30，用户反馈）
--   「一个项目涉及多个档案，但显示时候只能关联一个。」
--   原设计照清单 §6.2.7 只给了 `t_completion_archive.archive_id` 一列 ——
--   那是**单值指针**，关联第二份就是把第一份覆盖掉。
--   现实里一个竣工验收历史项目的工程资料本来就分成多卷（施工、监理、竣工图…），
--   因此改为 **1:N**：关联关系落到本表，一条历史档案可挂多份扫描件档案。
--
-- ★ 与旧列的兼容（重要，别把 archive_id 删掉）
--   `t_completion_archive.archive_id` **保留**，语义收窄为「主扫描件」：
--     · 它是本表里 is_primary = 1 的那条（一份历史档案恒有 0 或 1 个主扫描件）；
--     · 列表页的「扫描件 = 已挂 / 未挂」筛选、导出列、以及「已数字化但未挂扫描件」
--       的告警都继续读它，**不必改任何既有查询**；
--     · `archive_count` 的语义同时纠正为「**已关联**的有效扫描件份数」
--       （原来数的是「同配套项目/宗地下的候选档案数」，与界面文案「扫描件 N 份」不符，
--       这正是用户困惑的直接原因）。
--
-- ★ 本表不写 t_archive（扫描件本体归档案模块），也不加 del_flag：
--   关联是一条「边」，取消关联就物理删除这一行；历史档案本身仍走软删。
--   t_archive 被软删后，本表的行**保留**（档案恢复后关联自动重新生效），
--   只是查询/计数都 JOIN 掉 del_flag = 1 的档案。
--
-- 脚本可重复执行：建表用 IF NOT EXISTS；数据回填用 NOT EXISTS 去重。
-- =============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 0) 前置检查（只报告，不做破坏）
-- ---------------------------------------------------------------------------
SELECT '前置检查：本模块已有表' AS 检查项, TABLE_NAME AS 表名, TABLE_ROWS AS 估算行数
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME IN ('t_completion_archive', 't_completion_archive_link');

-- ---------------------------------------------------------------------------
-- 1) 关联表
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_completion_archive_link` (
  `id`            VARCHAR(36) NOT NULL COMMENT '主键',
  `completion_id` VARCHAR(36) NOT NULL COMMENT '历史档案ID → t_completion_archive.id',
  `archive_id`    VARCHAR(36) NOT NULL COMMENT '扫描件档案ID → t_archive.id（扫描件本体在 t_archive_file）',
  `is_primary`    TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '是否主扫描件：一份历史档案只应有一个',
  `sort_no`       INT         NOT NULL DEFAULT 0 COMMENT '展示排序（同分按创建时间）',
  `create_by`     VARCHAR(64)     NULL COMMENT '关联人',
  `create_time`   DATETIME        NULL COMMENT '关联时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cal_pair` (`completion_id`, `archive_id`) COMMENT '同一条历史档案不能重复挂同一份档案',
  KEY `idx_cal_completion` (`completion_id`),
  KEY `idx_cal_archive` (`archive_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='竣工验收历史档案-扫描件关联（1:N）';

-- ---------------------------------------------------------------------------
-- 2) 存量回填：原来 archive_id 非空的记录各算一条关联，且都是主扫描件
--    （NOT EXISTS 保证重复执行不产生重复行）
-- ---------------------------------------------------------------------------
INSERT INTO `t_completion_archive_link`
  (`id`, `completion_id`, `archive_id`, `is_primary`, `sort_no`, `create_by`, `create_time`)
SELECT
  REPLACE(UUID(), '-', ''),
  c.`id`,
  c.`archive_id`,
  1,
  0,
  COALESCE(c.`update_by`, c.`create_by`),
  COALESCE(c.`update_time`, c.`create_time`, NOW())
FROM `t_completion_archive` c
WHERE c.`del_flag` = 0
  AND c.`archive_id` IS NOT NULL
  AND c.`archive_id` <> ''
  AND NOT EXISTS (
    SELECT 1 FROM `t_completion_archive_link` l
    WHERE l.`completion_id` = c.`id` AND l.`archive_id` = c.`archive_id`
  );

-- ---------------------------------------------------------------------------
-- 3) 纠正 archive_count：改成「已关联的有效扫描件份数」
--    （旧值 = 同配套项目/宗地下的候选档案数，与界面文案「扫描件 N 份」不符）
-- ---------------------------------------------------------------------------
UPDATE `t_completion_archive` c
SET c.`archive_count` = (
  SELECT COUNT(1)
  FROM `t_completion_archive_link` l
  JOIN `t_archive` a ON a.`id` = l.`archive_id` AND a.`del_flag` = 0
  WHERE l.`completion_id` = c.`id`
)
WHERE c.`del_flag` = 0;

-- ---------------------------------------------------------------------------
-- 4) 核对查询（执行后人工看一遍）
-- ---------------------------------------------------------------------------
-- 4.1 每条历史档案：主扫描件是否与关联表一致（应全部 consistent）
SELECT
  c.`archive_no`,
  c.`project_name`,
  c.`archive_id`      AS 主扫描件指针,
  c.`archive_count`   AS 已关联份数,
  (SELECT COUNT(1) FROM `t_completion_archive_link` l WHERE l.`completion_id` = c.`id`) AS 关联表行数,
  (SELECT COUNT(1) FROM `t_completion_archive_link` l
     JOIN `t_archive` a ON a.`id` = l.`archive_id` AND a.`del_flag` = 0
   WHERE l.`completion_id` = c.`id`) AS 有效关联份数,
  CASE
    WHEN c.`archive_id` IS NULL AND c.`archive_count` = 0 THEN '未关联'
    WHEN EXISTS (SELECT 1 FROM `t_completion_archive_link` l
                 WHERE l.`completion_id` = c.`id` AND l.`archive_id` = c.`archive_id`
                   AND l.`is_primary` = 1) THEN 'consistent'
    ELSE '★ 需核对'
  END AS 核对结论
FROM `t_completion_archive` c
WHERE c.`del_flag` = 0
ORDER BY c.`archive_no`;

-- 4.2 一份历史档案出现多个主扫描件 = 异常（应为 0 行）
SELECT l.`completion_id`, COUNT(1) AS 主扫描件个数
FROM `t_completion_archive_link` l
WHERE l.`is_primary` = 1
GROUP BY l.`completion_id`
HAVING COUNT(1) > 1;
