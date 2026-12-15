-- ============================================================
-- znty-rrs 基金临时代码表演示数据脚本
-- MySQL version: 8.0.33
-- 说明：
--   覆盖全部生命周期状态与业务引用场景：
--     1. TFUND001：temporary（人工），在途审批中（停在 O32 人工待办），可测 O32 人工审核及在途转正（同步改快照）
--     2. TFUND002：temporary（人工），已在 145 基础池，可测在池转正（临时出 + 正式入直通）
--     3. TFUND003：temporary（人工），无任何调库引用且含预计发行日期，可测物理删除 / 取消发行 / 新增调库
--     4. TFUND004：cancelled（人工），已取消发行并停用占位主档
--     5. TFUND005：updated（定时任务 job），已转正为 FUND006.SH，含完整事件审计与替换明细
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 清空业务表
-- ----------------------------------------------------------------------------
-- 清空基金临时代码表（操作审计）
TRUNCATE TABLE `rrs_temp_fund_code_evt`;
-- 清空临时基金代码替换日志
TRUNCATE TABLE `rrs_temp_fund_code_update_log`;
-- 清空基金临时代码表
TRUNCATE TABLE `rrs_temp_fund_code`;

-- ----------------------------------------------------------------------------
-- 1. 基金临时代码登记样例（5 条）
-- ----------------------------------------------------------------------------
INSERT INTO `rrs_temp_fund_code` (
    `id`, `temp_fund_code`, `temp_fund_short_name`, `temp_market_code`, `temp_security_type`,
    `temp_issue_date`, `fund_code`, `fund_name`, `fund_short_name`, `market_code`, `security_type`,
    `status`, `oprt_source`, `memo`, `update_time`, `is_deleted`, `crte_time`, `updt_time`
) VALUES
(1, 'TFUND001', '拟发科创混合', 'OTC', 'open_fund', '2026-10-30', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '在途审批中（停在O32人工待办），可测在途转正及同步刷新快照', NULL, 0, DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
(2, 'TFUND002', '拟发沪港深红利', 'SSE', 'etf_fund', '2026-11-15', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '已在145基础池，可测在池转正（临时出+正式入直通）', NULL, 0, DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY)),
(3, 'TFUND003', '拟发绿债指数', 'OTC', 'open_fund', '2026-12-20', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '未被任何调库单引用，可测物理删除、取消发行或直接发起调库', NULL, 0, DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(4, 'TFUND004', '已取消临时基', 'SZSE', 'lof_fund', '2026-08-15', NULL, NULL, NULL, NULL, NULL, 'cancelled', 'manual', '募集取消，已标记 cancelled 并停用占位主档', DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(5, 'TFUND005', '拟发红利低波ETF', 'SSE', 'etf_fund', '2026-07-01', 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'SSE', 'etf_fund', 'updated', 'job', '已由定时任务转正为 FUND006.SH', DATE_SUB(NOW(), INTERVAL 20 DAY), 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY));

-- ----------------------------------------------------------------------------
-- 2. 基金临时代码操作审计样例（7 条）
-- ----------------------------------------------------------------------------
INSERT INTO `rrs_temp_fund_code_evt` (
    `evt_id`, `id`, `oprt_type`, `opter_id`, `opt_time`, `temp_fund_code`, `temp_fund_short_name`,
    `temp_market_code`, `temp_security_type`, `temp_issue_date`, `fund_code`, `fund_name`,
    `fund_short_name`, `market_code`, `security_type`, `status`, `oprt_source`, `memo`, `update_time`,
    `is_deleted`, `crte_time`, `updt_time`
) VALUES
(1, 1, 'INSERT', '2', DATE_SUB(NOW(), INTERVAL 5 DAY), 'TFUND001', '拟发科创混合', 'OTC', 'open_fund', '2026-10-30', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '新增在途审批用临时基金代码', NULL, 0, DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
(2, 2, 'INSERT', '2', DATE_SUB(NOW(), INTERVAL 6 DAY), 'TFUND002', '拟发沪港深红利', 'SSE', 'etf_fund', '2026-11-15', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '新增在池转正用临时基金代码', NULL, 0, DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY)),
(3, 3, 'INSERT', '5', DATE_SUB(NOW(), INTERVAL 2 DAY), 'TFUND003', '拟发绿债指数', 'OTC', 'open_fund', '2026-12-20', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '新增未引用临时基金代码', NULL, 0, DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(4, 4, 'INSERT', '5', DATE_SUB(NOW(), INTERVAL 15 DAY), 'TFUND004', '已取消临时基', 'SZSE', 'lof_fund', '2026-08-15', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '新增临时基金代码', NULL, 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY)),
(5, 4, 'UPDATE', '1', DATE_SUB(NOW(), INTERVAL 10 DAY), 'TFUND004', '已取消临时基', 'SZSE', 'lof_fund', '2026-08-15', NULL, NULL, NULL, NULL, NULL, 'cancelled', 'manual', '取消发行并停用占位主档', DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(6, 5, 'INSERT', '2', DATE_SUB(NOW(), INTERVAL 40 DAY), 'TFUND005', '拟发红利低波ETF', 'SSE', 'etf_fund', '2026-07-01', NULL, NULL, NULL, NULL, NULL, 'temporary', 'manual', '新增临时基金代码', NULL, 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY)),
(7, 5, 'UPDATE', '0', DATE_SUB(NOW(), INTERVAL 20 DAY), 'TFUND005', '拟发红利低波ETF', 'SSE', 'etf_fund', '2026-07-01', 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'SSE', 'etf_fund', 'updated', 'job', '定时任务自动转正为 FUND006.SH', DATE_SUB(NOW(), INTERVAL 20 DAY), 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY));

-- ----------------------------------------------------------------------------
-- 3. 临时基金代码替换日志样例（3 条）
-- ----------------------------------------------------------------------------
INSERT INTO `rrs_temp_fund_code_update_log` (
    `id`, `temp_code_id`, `temp_fund_code`, `temp_fund_short_name`, `temp_market_code`,
    `temp_security_type`, `fund_code`, `fund_name`, `fund_short_name`, `market_code`,
    `security_type`, `replace_table_name`, `replace_record_id`, `replace_status`,
    `replace_time`, `operator_id`, `crte_time`, `updt_time`
) VALUES
(1, 5, 'TFUND005', '拟发红利低波ETF', 'SSE', 'etf_fund', 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'SSE', 'etf_fund', 'ip_adjust_log_fund', 910007, 'success', DATE_SUB(NOW(), INTERVAL 20 DAY), '0', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY)),
(2, 5, 'TFUND005', '拟发红利低波ETF', 'SSE', 'etf_fund', 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'SSE', 'etf_fund', 'ip_pool_status_fund', 911003, 'success', DATE_SUB(NOW(), INTERVAL 20 DAY), '0', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY)),
(3, 5, 'TFUND005', '拟发红利低波ETF', 'SSE', 'etf_fund', 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'SSE', 'etf_fund', 'rrs_temp_fund_code', 5, 'success', DATE_SUB(NOW(), INTERVAL 20 DAY), '0', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY));
