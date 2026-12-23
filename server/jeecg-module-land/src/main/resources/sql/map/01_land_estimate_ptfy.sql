-- =============================================================================
-- 配套分析 · 配套估算 · 各行政区划配套费系数表
-- 目标库：tj-jyxyd（JeecgBoot 3.4.3 单体版）
--
-- 【这张表是什么】配套估算（旧版 ptgsAnalysis.html / spaceQuery.js 的道路配套费算法）
--   预估配套费 = Σ(道路长度 × 等级单价) × 系数 × 1.1 ~ Σ(长度 × 55) × 系数 × 1.3（万元），
--   其中的「系数」按行政区划取，就是本表的 ptfy。大屏「配套估算」面板画完范围后
--   自动识别所在行政区并取该区的系数，面板上可以修改并保存到本表。
--
-- ★★ 数据来源：旧库 nutzwk_ywk.default_supporting_fee（11 行，逐字平移）
--     旧表由旧后台「配套费用」维护页增删改查，旧接口 getPtfy 按行政区划 like 查询：
--     该区有记录且 ptfy > 0 用该区的；ptfy 记为 0（东丽区、津南区）或没有记录的区
--     （滨海新区、武清区、宝坻区、宁河区、静海区、蓟州区）用 xzqh =「默认」的那一行。
--     新表沿用这套取值规则（前端 ptfyFor）：
--       旧列 xzqh → 新列 xzqh（值即行政区界图层 XZQH 字段的文字）
--       旧列 ptfy → 新列 ptfy（decimal(15,10)，与旧表精度一致）
--     旧 id 原样沿用，方便与旧库对账。
--
-- ★★ 脚本可重复执行，且不会覆盖后台已经改过的系数：种子数据用
--     INSERT ... ON DUPLICATE KEY UPDATE xzqh = xzqh（已存在的行原样保留）。
-- =============================================================================

CREATE TABLE IF NOT EXISTS land_estimate_ptfy (
  id          varchar(32)  NOT NULL COMMENT '主键',
  xzqh        varchar(100) NOT NULL COMMENT '行政区划（行政区界图层 XZQH 的值；「默认」为兜底行）',
  ptfy        decimal(15,10) DEFAULT NULL COMMENT '配套费系数（沿用旧库 default_supporting_fee.ptfy）',
  create_by   varchar(50)  DEFAULT NULL COMMENT '创建人',
  create_time datetime     DEFAULT NULL COMMENT '创建时间',
  update_by   varchar(50)  DEFAULT NULL COMMENT '更新人',
  update_time datetime     DEFAULT NULL COMMENT '更新时间',
  del_flag    int          DEFAULT 0 COMMENT '删除标志（0 正常 1 已删除）',
  PRIMARY KEY (id),
  UNIQUE KEY uk_land_estimate_ptfy_xzqh (xzqh)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='配套估算-各行政区划配套费系数';

INSERT INTO land_estimate_ptfy (id, xzqh, ptfy, create_by, create_time) VALUES
  ('2c948a8b89b937ea0189b937ea250000', '北辰区', 0.3964823500, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ea2a0001', '和平区', 1.8187586000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ea390002', '河北区', 0.3164670000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ea450003', '河东区', 0.3578301000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ea5d0004', '南开区', 0.3860930000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ea700005', '红桥区', 0.5302012600, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ea9c0006', '河西区', 0.4221465600, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937eac10007', '西青区', 0.7543981000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937ead70008', '东丽区', 0.0000000000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937eaed0009', '津南区', 0.0000000000, 'admin', NOW()),
  ('2c948a8b89b937ea0189b937eaf0000a', '默认',   0.5002032000, 'admin', NOW())
ON DUPLICATE KEY UPDATE xzqh = xzqh;
