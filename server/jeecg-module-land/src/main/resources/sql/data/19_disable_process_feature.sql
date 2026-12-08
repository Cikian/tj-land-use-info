-- =============================================================================
-- 停用「29 环节」相关界面入口（2026-12-03 业务决定）
-- 目标库：tj-jyxyd（JeecgBoot 3.4.3 单体版）
--
-- ★ 背景（照抄业务原话的意思，便于日后追溯）：
--   「配套信息一般都是单位统一收取填报表格，不会每完成一个阶段信息就进行填报，
--     并且每个阶段并不会上报详细的时间」。
--   因此 29 环节（`t_process_configuration` + `t_facility_process`）整体停用：
--   大屏端与管理端的**填报入口**、列表里的进度/逾期/阶段、以及依赖环节的**分级预警**
--   一起下线。前端代码已按此改（见《新旧系统差异清单》D-220）。
--
-- ★★ 本脚本**只动菜单/权限描述，不动任何业务表**：
--   · `t_process_configuration` / `t_facility_process` / `t_process_warning` 等表
--     与历史数据**一行都不删**（业务随时可能恢复环节，删了就只能从备份里捞）；
--   · 后端接口也全部保留（不再被界面调用而已）。
--   所以本脚本完全可以回滚：把 del_flag 改回 0、description 恢复即可（见最后一节）。
--
-- ★ 本脚本**已对 tj-jyxyd 执行**（2026-12-03，DBX）：
--   7 行菜单 del_flag=1、7 条角色授权清理、2 条菜单描述更正；
--   执行后核对：统计预警菜单剩余 0 行、`t_process_configuration` 仍 30 行、
--   `t_facility_process` 仍 34 行（停用不删数据）。
--   其余环境（新建库 / 测试库）仍需执行一次；重复执行是幂等的。
--   执行后要重新登录（或清 Redis 的 shiro 权限缓存），菜单才会消失。
--
-- ★ 幂等：可重复执行。第 1 段按固定主键更新，命中不到就是 0 行（说明菜单本来就不在）。
-- =============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1) 下线「统计预警」菜单（一级 + 两个二级 + 4 个按钮）
--    ★ 主键来自 `sql/stat/04_stat_warning_menu.sql`（前缀 8c2e5d7a1b3f4c6d9e0a2b4c）。
--    ★ 用 del_flag=1 软删而不是 DELETE：菜单管理与审计里还能查到这些行，
--      将来恢复环节时把 del_flag 改回 0 就行了。
-- ---------------------------------------------------------------------------
UPDATE `sys_permission`
   SET `del_flag` = 1,
       `update_by` = 'admin',
       `update_time` = NOW()
 WHERE `id` LIKE '8c2e5d7a1b3f4c6d9e0a2b4c%'
   AND `del_flag` = 0;

-- 授权行同步摘掉：留着 del_flag=1 菜单的授权行没有意义，
-- 而且「角色授权」页是按 sys_role_permission 反查的，留着会显示成「未知权限」。
DELETE FROM `sys_role_permission`
 WHERE `permission_id` LIKE '8c2e5d7a1b3f4c6d9e0a2b4c%';

-- ---------------------------------------------------------------------------
-- 2) 修正两条菜单描述里已不成立的表述（只改描述，不影响权限与路由）
--    ★ 菜单名/url 都是对的，只是「含 29 环节进度」这句话现在会误导人。
--    ★ 用 LIKE '%…%' 定位而不是写死主键：这两个菜单的主键在
--      `09_data_menus_ext.sql` 里，若实施方当初改过 id，这里仍能命中。
-- ---------------------------------------------------------------------------
UPDATE `sys_permission`
   SET `description` = '1 宗地 N 配套项目录入（方案 2.3.1（三）第 2 项）。六大阶段 29 环节进度已于 2026-12-03 按业务要求停用，历史数据保留在 t_process_configuration / t_facility_process',
       `update_by` = 'admin',
       `update_time` = NOW()
 WHERE `description` LIKE '1 宗地 N 配套项目录入 + 六大阶段 29 环节进度录入%'
   AND `del_flag` = 0;

UPDATE `sys_permission`
   SET `description` = '宗地/配套项目附件的上传、查询、预览、下载（替代旧系统 4 个固定槽位 + 目录扫描）（方案 2.3.1（三）第 5 项）。环节进度附件（bizType=process）随 29 环节停用不再新增，历史附件仍可查询',
       `update_by` = 'admin',
       `update_time` = NOW()
 WHERE `description` LIKE '宗地/配套项目/环节进度附件的上传、查询、预览、下载%'
   AND `del_flag` = 0;

-- ---------------------------------------------------------------------------
-- 3) 核对查询
--    3.1 统计预警菜单应查不到（del_flag=0 的行数为 0）
--    3.2 数据管理两个菜单的描述里不应再出现「29 环节进度录入」
--    3.3 业务表行数应原样（停用不删数据）：环节配置 30 行、环节进度行数照旧
-- ---------------------------------------------------------------------------
SELECT COUNT(*) AS 统计预警菜单剩余行数
  FROM `sys_permission`
 WHERE `id` LIKE '8c2e5d7a1b3f4c6d9e0a2b4c%'
   AND `del_flag` = 0;

SELECT `id`, `name`, `description`
  FROM `sys_permission`
 WHERE `description` LIKE '%29 环节%'
   AND `del_flag` = 0;

SELECT (SELECT COUNT(*) FROM `t_process_configuration`) AS 环节配置行数,
       (SELECT COUNT(*) FROM `t_facility_process`) AS 环节进度行数;

-- ---------------------------------------------------------------------------
-- 4) 回滚（业务要恢复环节时执行这一段，并把前端改动一起回退）
--    ★ 恢复菜单：
--      UPDATE sys_permission SET del_flag = 0
--       WHERE id LIKE '8c2e5d7a1b3f4c6d9e0a2b4c%';
--      然后重跑 `sql/stat/04_stat_warning_menu.sql` 的第 4 段（重新授权给 admin）。
--    ★ 恢复菜单描述：重跑 `sql/data/09_data_menus_ext.sql`（它是幂等的建菜单脚本，
--      会把 description 覆盖回带「29 环节进度」的版本）。
--    ★ 前端回退点（代码注释里也写了）：FacilityDetailModal 的 process 页签、
--      FacilityTable 的进度列、query/constants.js 的 warning 页签、
--      views/screen/index.vue 的 QUERY_TABS、管理端 FacilityEntry 的环节两列与第三步。
-- ---------------------------------------------------------------------------
