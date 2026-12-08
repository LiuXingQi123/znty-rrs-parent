-- ============================================================
-- 股票业务表 - 二级索引创建脚本
-- MySQL version: 8.0.33
-- 说明：
--   1. 覆盖 znty_rrs 主库中股票专属业务表（主档、评级、负责人、调库/在池/步骤/快照）
--   2. 所有索引均为普通二级索引（INDEX），不建物理外键与唯一索引，业务唯一性仍由应用层维护
--   3. 仅针对高区分度业务键（股票编码、研究员/负责人 ID、批次号、关联 ID 等）及高频排序时间列建索引，
--      排除高重复度状态/标记/删除位及投资池 ID 等低基数字段
--   4. 每条索引创建前先执行 DROP INDEX；MySQL 8.0 不支持 DROP INDEX IF EXISTS，
--      首次执行或部分索引不存在时请在客户端开启“遇到错误继续执行”（或 mysql --force）
--   5. 本脚本为独立运维脚本，不加入 ScriptTool 初始化/重置任务，已登记排除清单
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 一、股票主档、评级与负责人（stock/rrs_stockinfo_schema.sql）
-- ----------------------------------------------------------------------------

-- 1. rrs_stockinfo（主键：id）
-- 按股票编码关联查询（全库高频 JOIN）
DROP INDEX `idx_rs_stock_code` ON `rrs_stockinfo`;
CREATE INDEX `idx_rs_stock_code` ON `rrs_stockinfo` (`stock_code`);

-- 2. rrs_stock_rating（主键：id）
-- 按股票编码与评级日期查询最新/前次评级（股票池及调库高频子查询）
DROP INDEX `idx_rsr_stock_date` ON `rrs_stock_rating`;
CREATE INDEX `idx_rsr_stock_date` ON `rrs_stock_rating` (`stock_code`, `rating_date`);

-- 按研究员 ID 查询评级记录
DROP INDEX `idx_rsr_researcher_id` ON `rrs_stock_rating`;
CREATE INDEX `idx_rsr_researcher_id` ON `rrs_stock_rating` (`researcher_id`);

-- 3. rrs_stock_manager（主键：id）
-- 按股票编码与负责人 ID 查询股票维护权限
DROP INDEX `idx_rsm_stock_user` ON `rrs_stock_manager`;
CREATE INDEX `idx_rsm_stock_user` ON `rrs_stock_manager` (`stock_code`, `user_id`);

-- 按负责人 ID 反查负责股票
DROP INDEX `idx_rsm_user_id` ON `rrs_stock_manager`;
CREATE INDEX `idx_rsm_user_id` ON `rrs_stock_manager` (`user_id`);

-- ----------------------------------------------------------------------------
-- 二、股票调库与在池状态（stock/rrs_stock_pool_adjust_schema.sql）
-- ----------------------------------------------------------------------------

-- 4. ip_pool_status_stock（主键：id）
-- 按股票编码查在池状态、校验入出池互斥与重复
DROP INDEX `idx_ipss_stock_code` ON `ip_pool_status_stock`;
CREATE INDEX `idx_ipss_stock_code` ON `ip_pool_status_stock` (`stock_code`);

-- 按入池时间分页排序（股票池查询页）
DROP INDEX `idx_ipss_entry_time` ON `ip_pool_status_stock`;
CREATE INDEX `idx_ipss_entry_time` ON `ip_pool_status_stock` (`entry_time`);

-- 按调库日志 ID 关联回查与更新
DROP INDEX `idx_ipss_adjust_log_id` ON `ip_pool_status_stock`;
CREATE INDEX `idx_ipss_adjust_log_id` ON `ip_pool_status_stock` (`adjust_log_id`);

-- 按调整批次号定位在池记录
DROP INDEX `idx_ipss_batch_no` ON `ip_pool_status_stock`;
CREATE INDEX `idx_ipss_batch_no` ON `ip_pool_status_stock` (`adjust_batch_no`);

-- 5. ip_adjust_log_stock（主键：id）
-- 按股票编码校验在途单及查调库历史
DROP INDEX `idx_ials_stock_code` ON `ip_adjust_log_stock`;
CREATE INDEX `idx_ials_stock_code` ON `ip_adjust_log_stock` (`stock_code`);

-- 按调整批次号查询（审批流转、我的事宜、批次占坑校验）
DROP INDEX `idx_ials_batch_no` ON `ip_adjust_log_stock`;
CREATE INDEX `idx_ials_batch_no` ON `ip_adjust_log_stock` (`adjust_batch_no`);

-- 按提交时间查询与排序调库历史
DROP INDEX `idx_ials_submit_time` ON `ip_adjust_log_stock`;
CREATE INDEX `idx_ials_submit_time` ON `ip_adjust_log_stock` (`submit_time`);

-- 按发起人与提交时间查询（我的事宜-我发起的）
DROP INDEX `idx_ials_adjuster_submit` ON `ip_adjust_log_stock`;
CREATE INDEX `idx_ials_adjuster_submit` ON `ip_adjust_log_stock` (`adjuster_id`, `submit_time`);

-- 6. ip_adjust_step_stock（主键：id）
-- 按调整批次号查询审批步骤（审批流转、在途待办判断）
DROP INDEX `idx_iass_batch_no` ON `ip_adjust_step_stock`;
CREATE INDEX `idx_iass_batch_no` ON `ip_adjust_step_stock` (`adjust_batch_no`);

-- 按审批人与调整批次号查询（我的事宜-待我审批/我已审批）
DROP INDEX `idx_iass_handler_batch` ON `ip_adjust_step_stock`;
CREATE INDEX `idx_iass_handler_batch` ON `ip_adjust_step_stock` (`handler_id`, `adjust_batch_no`);

-- 按调库日志 ID 查询审批轨迹
DROP INDEX `idx_iass_adjust_log_id` ON `ip_adjust_step_stock`;
CREATE INDEX `idx_iass_adjust_log_id` ON `ip_adjust_step_stock` (`adjust_log_id`);

-- 按流程节点 ID 关联查询审批配置与退回路由
DROP INDEX `idx_iass_flow_node_id` ON `ip_adjust_step_stock`;
CREATE INDEX `idx_iass_flow_node_id` ON `ip_adjust_step_stock` (`flow_node_id`);

-- 7. ip_adjust_stock_snapshot（主键：id）
-- 按调库日志 ID 加载股票审批快照
DROP INDEX `idx_asss_adjust_log_id` ON `ip_adjust_stock_snapshot`;
CREATE INDEX `idx_asss_adjust_log_id` ON `ip_adjust_stock_snapshot` (`adjust_log_id`);

-- 按股票编码回查快照
DROP INDEX `idx_asss_stock_code` ON `ip_adjust_stock_snapshot`;
CREATE INDEX `idx_asss_stock_code` ON `ip_adjust_stock_snapshot` (`stock_code`);

-- ----------------------------------------------------------------------------
-- 核对汇总：列出股票专属表的二级索引数量（不含 PRIMARY）
-- ----------------------------------------------------------------------------
SELECT table_name AS `表名称`,
       COUNT(DISTINCT index_name) AS `二级索引数量`
FROM information_schema.statistics
WHERE table_schema = DATABASE()
  AND table_name IN (
      'rrs_stockinfo',
      'rrs_stock_rating',
      'rrs_stock_manager',
      'ip_pool_status_stock',
      'ip_adjust_log_stock',
      'ip_adjust_step_stock',
      'ip_adjust_stock_snapshot'
  )
  AND index_name != 'PRIMARY'
GROUP BY table_name
ORDER BY `二级索引数量` DESC, table_name ASC;
