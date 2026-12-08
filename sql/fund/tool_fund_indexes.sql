-- ============================================================
-- 基金业务表 - 二级索引创建脚本
-- MySQL version: 8.0.33
-- 说明：
--   1. 覆盖 znty_rrs 主库中基金专属业务表（主档、净值、临时代码、调库/在池/步骤/快照）
--   2. 审计表（rrs_temp_fund_code_evt）当前仅写入不查询，不建二级索引以减少写入放大
--   3. 所有索引均为普通二级索引（INDEX），不建物理外键与唯一索引，业务唯一性仍由应用层维护
--   4. 仅针对高区分度业务键（基金编码、管理公司编码、批次号、关联 ID 等）及高频排序时间列建索引，
--      排除高重复度状态/标记/删除位及投资池 ID 等低基数字段
--   5. 每条索引创建前先执行 DROP INDEX；MySQL 8.0 不支持 DROP INDEX IF EXISTS，
--      首次执行或部分索引不存在时请在客户端开启“遇到错误继续执行”（或 mysql --force）
--   6. 本脚本为独立运维脚本，不加入 ScriptTool 初始化/重置任务，已登记排除清单
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 一、基金主档与净值（fund/rrs_fundinfo_schema.sql、fund/rrs_fund_nav_schema.sql）
-- ----------------------------------------------------------------------------

-- 1. rrs_fundinfo（主键：id）
-- 按基金编码关联查询（全库高频 JOIN）
DROP INDEX `idx_rf_fund_code` ON `rrs_fundinfo`;
CREATE INDEX `idx_rf_fund_code` ON `rrs_fundinfo` (`fund_code`);

-- 按基金管理公司编码查询
DROP INDEX `idx_rf_company_code` ON `rrs_fundinfo`;
CREATE INDEX `idx_rf_company_code` ON `rrs_fundinfo` (`fund_company_code`);

-- 2. rrs_fund_nav（主键：id）
-- 按基金编码与交易日期查询净值区间（净值导出高频）
DROP INDEX `idx_rfn_fund_trade_date` ON `rrs_fund_nav`;
CREATE INDEX `idx_rfn_fund_trade_date` ON `rrs_fund_nav` (`fund_code`, `trade_date`);

-- 按交易日期扫描净值
DROP INDEX `idx_rfn_trade_date` ON `rrs_fund_nav`;
CREATE INDEX `idx_rfn_trade_date` ON `rrs_fund_nav` (`trade_date`);

-- ----------------------------------------------------------------------------
-- 二、临时基金代码管理（fund/rrs_temp_fund_code_schema.sql）
-- ----------------------------------------------------------------------------

-- 3. rrs_temp_fund_code（主键：id）
-- 按临时基金编码查询与查重
DROP INDEX `idx_rtfc_temp_code` ON `rrs_temp_fund_code`;
CREATE INDEX `idx_rtfc_temp_code` ON `rrs_temp_fund_code` (`temp_fund_code`);

-- 按正式基金编码反查临时代码记录
DROP INDEX `idx_rtfc_fund_code` ON `rrs_temp_fund_code`;
CREATE INDEX `idx_rtfc_fund_code` ON `rrs_temp_fund_code` (`fund_code`);

-- 4. rrs_temp_fund_code_update_log（主键：id）
-- 按临时基金代码主表 ID 查询替换日志
DROP INDEX `idx_rtfcul_temp_code_id` ON `rrs_temp_fund_code_update_log`;
CREATE INDEX `idx_rtfcul_temp_code_id` ON `rrs_temp_fund_code_update_log` (`temp_code_id`);

-- 按临时基金编码与替换时间查询替换历史
DROP INDEX `idx_rtfcul_temp_time` ON `rrs_temp_fund_code_update_log`;
CREATE INDEX `idx_rtfcul_temp_time` ON `rrs_temp_fund_code_update_log` (`temp_fund_code`, `replace_time`);

-- 按正式基金编码反查替换历史
DROP INDEX `idx_rtfcul_fund_code` ON `rrs_temp_fund_code_update_log`;
CREATE INDEX `idx_rtfcul_fund_code` ON `rrs_temp_fund_code_update_log` (`fund_code`);

-- ----------------------------------------------------------------------------
-- 三、基金调库与在池状态（fund/rrs_fund_pool_adjust_schema.sql）
-- ----------------------------------------------------------------------------

-- 5. ip_pool_status_fund（主键：id）
-- 按基金编码查在池状态、校验入出池互斥与重复
DROP INDEX `idx_ipsf_fund_code` ON `ip_pool_status_fund`;
CREATE INDEX `idx_ipsf_fund_code` ON `ip_pool_status_fund` (`fund_code`);

-- 按入池时间分页排序（基金池查询页）
DROP INDEX `idx_ipsf_entry_time` ON `ip_pool_status_fund`;
CREATE INDEX `idx_ipsf_entry_time` ON `ip_pool_status_fund` (`entry_time`);

-- 按调库日志 ID 关联回查与更新
DROP INDEX `idx_ipsf_adjust_log_id` ON `ip_pool_status_fund`;
CREATE INDEX `idx_ipsf_adjust_log_id` ON `ip_pool_status_fund` (`adjust_log_id`);

-- 按调整批次号定位在池记录
DROP INDEX `idx_ipsf_batch_no` ON `ip_pool_status_fund`;
CREATE INDEX `idx_ipsf_batch_no` ON `ip_pool_status_fund` (`adjust_batch_no`);

-- 6. ip_adjust_log_fund（主键：id）
-- 按基金编码校验在途单及查调库历史、临时代码替换
DROP INDEX `idx_ialf_fund_code` ON `ip_adjust_log_fund`;
CREATE INDEX `idx_ialf_fund_code` ON `ip_adjust_log_fund` (`fund_code`);

-- 按调整批次号查询（审批流转、我的事宜、批次占坑校验）
DROP INDEX `idx_ialf_batch_no` ON `ip_adjust_log_fund`;
CREATE INDEX `idx_ialf_batch_no` ON `ip_adjust_log_fund` (`adjust_batch_no`);

-- 按提交时间查询与排序调库历史
DROP INDEX `idx_ialf_submit_time` ON `ip_adjust_log_fund`;
CREATE INDEX `idx_ialf_submit_time` ON `ip_adjust_log_fund` (`submit_time`);

-- 按发起人与提交时间查询（我的事宜-我发起的）
DROP INDEX `idx_ialf_adjuster_submit` ON `ip_adjust_log_fund`;
CREATE INDEX `idx_ialf_adjuster_submit` ON `ip_adjust_log_fund` (`adjuster_id`, `submit_time`);

-- 7. ip_adjust_step_fund（主键：id）
-- 按调整批次号查询审批步骤（审批流转、在途待办判断）
DROP INDEX `idx_iasf_batch_no` ON `ip_adjust_step_fund`;
CREATE INDEX `idx_iasf_batch_no` ON `ip_adjust_step_fund` (`adjust_batch_no`);

-- 按审批人与调整批次号查询（我的事宜-待我审批/我已审批）
DROP INDEX `idx_iasf_handler_batch` ON `ip_adjust_step_fund`;
CREATE INDEX `idx_iasf_handler_batch` ON `ip_adjust_step_fund` (`handler_id`, `adjust_batch_no`);

-- 按调库日志 ID 查询审批轨迹
DROP INDEX `idx_iasf_adjust_log_id` ON `ip_adjust_step_fund`;
CREATE INDEX `idx_iasf_adjust_log_id` ON `ip_adjust_step_fund` (`adjust_log_id`);

-- 按流程节点 ID 关联查询审批配置与退回路由
DROP INDEX `idx_iasf_flow_node_id` ON `ip_adjust_step_fund`;
CREATE INDEX `idx_iasf_flow_node_id` ON `ip_adjust_step_fund` (`flow_node_id`);

-- 8. ip_adjust_fund_snapshot（主键：id）
-- 按调库日志 ID 加载基金审批快照
DROP INDEX `idx_afs_adjust_log_id` ON `ip_adjust_fund_snapshot`;
CREATE INDEX `idx_afs_adjust_log_id` ON `ip_adjust_fund_snapshot` (`adjust_log_id`);

-- 按基金编码回查快照（临时代码替换）
DROP INDEX `idx_afs_fund_code` ON `ip_adjust_fund_snapshot`;
CREATE INDEX `idx_afs_fund_code` ON `ip_adjust_fund_snapshot` (`fund_code`);

-- 按基金管理公司编码回查快照
DROP INDEX `idx_afs_company_code` ON `ip_adjust_fund_snapshot`;
CREATE INDEX `idx_afs_company_code` ON `ip_adjust_fund_snapshot` (`fund_company_code`);

-- ----------------------------------------------------------------------------
-- 核对汇总：列出基金专属表的二级索引数量（不含 PRIMARY）
-- ----------------------------------------------------------------------------
SELECT table_name AS `表名称`,
       COUNT(DISTINCT index_name) AS `二级索引数量`
FROM information_schema.statistics
WHERE table_schema = DATABASE()
  AND table_name IN (
      'rrs_fundinfo',
      'rrs_fund_nav',
      'rrs_temp_fund_code',
      'rrs_temp_fund_code_update_log',
      'ip_pool_status_fund',
      'ip_adjust_log_fund',
      'ip_adjust_step_fund',
      'ip_adjust_fund_snapshot'
  )
  AND index_name != 'PRIMARY'
GROUP BY table_name
ORDER BY `二级索引数量` DESC, table_name ASC;
