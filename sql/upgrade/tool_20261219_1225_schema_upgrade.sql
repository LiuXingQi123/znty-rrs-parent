-- ============================================================
-- znty-rrs 存量数据库升级脚本（2026-12-19 ~ 2026-12-25 表结构备注变更及老数据修复）
-- MySQL version: 8.0.33
-- 说明：
--   1. 执行前请先备份 znty_rrs 数据库；按顺序执行即可，也可按需分段执行
--   2. 覆盖 2026-12-19 ~ 2026-12-25 期间 9 张表的字段备注调整（无新增/删除/重命名列）
--   3. 重点修复调库日志表与当前池状态表的 audit_time / entry_time / submit_time 历史数据，对齐新时间口径：
--      - ip_adjust_log*.audit_time：最近一次审批处理时间（待审批未处理为空；重提/撤回不变）
--      - ip_adjust_log*.entry_time：仅 audit_status = '20' 且实际出入池时有值，其余状态为空（支撑近 180 天信评报告回填/豁免、简易入库资格、恒生增量主导出、恒生重复导出①② 优先排序、质押黑名单库每日增量提醒及 Excel 排除决策先后比较统一按 entry_time 判断）
--      - ip_pool_status*.audit_time：修复此前写入漏填的审核时间
--      - ip_pool_status*.entry_time：兜底补齐空值（支撑近 180 天主体分析及恒生 CRMW 重复导出③ 按实际入池时间判断）；并对齐临时代码转正 CRMW 状态表的 entry_time
--      - ip_pool_status / ip_pool_status_crmw.submit_time：修复此前 addPoolStatus 及批量直通入池 SQL 误写为 NOW() 的问题，从来源调库日志回填原始提交时间
--   4. 修复顺序要求：先取人工审批/驳回步骤补日志 audit_time（先按 adjust_log_id 再按 adjust_batch_no，避开 start/condition/notify 等 auto_process 节点）→ 清空非终审日志 entry_time → 从池状态表回填终审日志 entry_time → 终审日志再取直通 auto_process（approval/auto/end）步骤补 audit_time → 兜底补齐终审日志 audit_time 和 entry_time → 先回填 ip_pool_status / ip_pool_status_crmw 原始 submit_time → 补齐池状态表 audit_time 和 entry_time → 对齐临时代码转正 CRMW 状态表 entry_time
--   5. 本脚本为一次性存量升级工具，不参与 ScriptTool 初始化/重置白名单（已登记排除清单）
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ============================================================
-- 一、表结构变更（ALTER TABLE MODIFY COLUMN，仅同步字段备注）
-- ============================================================

-- 1. dict_security_type（证券类型字典表）
ALTER TABLE `dict_security_type`
    MODIFY COLUMN `security_type` VARCHAR(64) DEFAULT NULL COMMENT '证券类型编码，如：company_bond、mtn、ncd、a_share、etf_fund，字典记录保证有值，不为 NULL、空字符串或空白字符';

ALTER TABLE `dict_security_type`
    MODIFY COLUMN `category_type` VARCHAR(32) DEFAULT NULL COMMENT '大类类型编码（演示数据口径，与 security_type 多对一）：bond=债券 / stock=股票 / fund=基金 / company=公司主体 / index=指数 / warrant=权证 / trust=信托 / private_wealth=私募理财 / unknown=未知，字典记录保证有值，不为 NULL、空字符串或空白字符';

-- 2. rrs_securityinfo（证券主档）
ALTER TABLE `rrs_securityinfo`
    MODIFY COLUMN `security_type` VARCHAR(32) DEFAULT NULL COMMENT '证券类型编码，关联 dict_security_type.security_type，业务数据保证有值，不为 NULL、空字符串或空白字符';

ALTER TABLE `rrs_securityinfo`
    MODIFY COLUMN `security_status` VARCHAR(1) DEFAULT NULL COMMENT '证券状态：L=上市中 / N=待上市 / D=退市 / U=未知，业务数据保证有值，不为 NULL、空字符串或空白字符';

-- 3. ip_adjust_log（普通调库记录表）
ALTER TABLE `ip_adjust_log`
    MODIFY COLUMN `security_type` VARCHAR(32) DEFAULT NULL COMMENT '证券类型编码，关联 dict_security_type.security_type，业务数据保证有值，不为 NULL、空字符串或空白字符';

ALTER TABLE `ip_adjust_log`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（最近一次审批处理时间：创建待审批时为空；直通/自动调库/代码转换/中间通过/驳回/终审通过时写入；发起人重新提交或撤回时保持不变）';

ALTER TABLE `ip_adjust_log`
    MODIFY COLUMN `entry_time` DATETIME DEFAULT NULL COMMENT '出入池时间（仅审批通过且实际执行入池或出池时写入；其余状态为空）';

-- 4. ip_pool_status（投资池当前状态表）
ALTER TABLE `ip_pool_status`
    MODIFY COLUMN `security_type` VARCHAR(32) DEFAULT NULL COMMENT '证券类型编码，关联 dict_security_type.security_type，业务数据保证有值，不为 NULL、空字符串或空白字符';

ALTER TABLE `ip_pool_status`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（生效审批通过时间：直通/自动调库/代码转换/临时代码转正/终审通过时写入）';

-- 5. ip_pool_status_crmw（CRMW 投资池当前状态表）
ALTER TABLE `ip_pool_status_crmw`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（生效审批通过时间：直通/自动调库/代码转换/临时代码转正/终审通过时写入）';

-- 6. ip_adjust_log_fund（基金调库记录表）
ALTER TABLE `ip_adjust_log_fund`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（最近一次审批处理时间：创建待审批时为空；直通/临时代码转正/中间通过/驳回/终审通过时写入；发起人重新提交或撤回时保持不变）';

ALTER TABLE `ip_adjust_log_fund`
    MODIFY COLUMN `entry_time` DATETIME DEFAULT NULL COMMENT '出入池时间（仅审批通过且实际执行入池或出池时写入；其余状态为空）';

-- 7. ip_pool_status_fund（基金当前池状态表）
ALTER TABLE `ip_pool_status_fund`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（生效审批通过时间：直通/临时代码转正/终审通过时写入）';

-- 8. ip_adjust_log_stock（股票调库记录表）
ALTER TABLE `ip_adjust_log_stock`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（最近一次审批处理时间：创建待审批时为空；直通/中间通过/驳回/终审通过时写入；发起人重新提交或撤回时保持不变）';

ALTER TABLE `ip_adjust_log_stock`
    MODIFY COLUMN `entry_time` DATETIME DEFAULT NULL COMMENT '出入池时间（仅审批通过且实际执行入池或出池时写入；其余状态为空）';

-- 9. ip_pool_status_stock（股票当前池状态表）
ALTER TABLE `ip_pool_status_stock`
    MODIFY COLUMN `audit_time` DATETIME DEFAULT NULL COMMENT '审核时间（生效审批通过时间：直通/终审通过时写入）';

-- ============================================================
-- 二、存量老数据修复（重点：audit_time / entry_time 时间口径修复）
-- ============================================================

-- ------------------------------------------------------------
-- 2.1 普通/禁投/CRMW 链路（ip_adjust_log、ip_pool_status、ip_pool_status_crmw）
-- ------------------------------------------------------------

-- 1. 修复 ip_adjust_log.audit_time：优先按 adjust_log_id 取最近一次人工审批/驳回（approve/reject）的 process_time（不含 start/condition/notify/submit/canceled 等非人工审核步骤）
UPDATE `ip_adjust_log` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step`
    WHERE `adjust_log_id` IS NOT NULL
      AND `step_status` IN ('approve', 'reject')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) s
    ON s.`adjust_log_id` = l.`id`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_time` IS NULL;

-- 2. 修复 ip_adjust_log.audit_time：联动/互斥/关联等配套日志及无 adjust_log_id 步骤，继续按 adjust_batch_no 取最近一次人工审批/驳回时间
UPDATE `ip_adjust_log` l
INNER JOIN (
    SELECT `adjust_batch_no`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step`
    WHERE `adjust_batch_no` IS NOT NULL
      AND `adjust_batch_no` != ''
      AND `step_status` IN ('approve', 'reject')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_batch_no`
) s
    ON s.`adjust_batch_no` = l.`adjust_batch_no`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_time` IS NULL
  AND l.`adjust_batch_no` IS NOT NULL
  AND l.`adjust_batch_no` != '';

-- 3. 修复 ip_adjust_log.entry_time：非审批通过（audit_status != '20'）的记录按新口径清空出入池时间
UPDATE `ip_adjust_log`
SET `entry_time` = NULL
WHERE (`audit_status` IS NULL OR `audit_status` != '20')
  AND `entry_time` IS NOT NULL;

-- 4. 修复 ip_adjust_log.entry_time：审批通过但为空的记录，优先从 ip_pool_status（含已软删历史）回填
UPDATE `ip_adjust_log` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`entry_time`) AS `max_entry_time`
    FROM `ip_pool_status`
    WHERE `adjust_log_id` IS NOT NULL
      AND `entry_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) ips
    ON ips.`adjust_log_id` = l.`id`
SET l.`entry_time` = ips.`max_entry_time`
WHERE l.`audit_status` = '20'
  AND l.`entry_time` IS NULL;

-- 5. 修复 ip_adjust_log.entry_time：CRMW 日志继续从 ip_pool_status_crmw（含已软删历史）回填
UPDATE `ip_adjust_log` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`entry_time`) AS `max_entry_time`
    FROM `ip_pool_status_crmw`
    WHERE `adjust_log_id` IS NOT NULL
      AND `entry_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) ipc
    ON ipc.`adjust_log_id` = l.`id`
SET l.`entry_time` = ipc.`max_entry_time`
WHERE l.`audit_status` = '20'
  AND l.`entry_time` IS NULL;

-- 6. 修复 ip_adjust_log.audit_time：已通过但无人工审批步骤的直通流程，按 adjust_log_id 取 approval/auto/end 的 auto_process 时间
UPDATE `ip_adjust_log` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step`
    WHERE `adjust_log_id` IS NOT NULL
      AND `step_status` = 'auto_process'
      AND `node_type` IN ('approval', 'auto', 'end')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) s
    ON s.`adjust_log_id` = l.`id`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_status` = '20'
  AND l.`audit_time` IS NULL;

-- 7. 修复 ip_adjust_log.audit_time：已通过直通流程配套日志，继续按 adjust_batch_no 取 approval/auto/end 的 auto_process 时间
UPDATE `ip_adjust_log` l
INNER JOIN (
    SELECT `adjust_batch_no`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step`
    WHERE `adjust_batch_no` IS NOT NULL
      AND `adjust_batch_no` != ''
      AND `step_status` = 'auto_process'
      AND `node_type` IN ('approval', 'auto', 'end')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_batch_no`
) s
    ON s.`adjust_batch_no` = l.`adjust_batch_no`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_status` = '20'
  AND l.`audit_time` IS NULL
  AND l.`adjust_batch_no` IS NOT NULL
  AND l.`adjust_batch_no` != '';

-- 8. 修复 ip_adjust_log.audit_time：已通过但无步骤记录的直通/自动调库/代码转换/Excel导入记录，优先用已回填的 entry_time，再用提交/修改/创建时间兜底
UPDATE `ip_adjust_log`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `updt_time`, `crte_time`)
WHERE `audit_status` = '20'
  AND `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `updt_time`, `crte_time`) IS NOT NULL;

-- 9. 修复 ip_adjust_log.entry_time：仍为空的已通过记录（如出池日志或无状态表记录），用审核/提交/修改/创建时间兜底
UPDATE `ip_adjust_log`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `updt_time`, `crte_time`)
WHERE `audit_status` = '20'
  AND `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `updt_time`, `crte_time`) IS NOT NULL;

-- 10. 修复 ip_pool_status.submit_time：此前 addPoolStatus 及批量直通入池 SQL 误写为 NOW()，须在兜底补齐前从来源调库日志回填原始提交时间
UPDATE `ip_pool_status` ips
INNER JOIN `ip_adjust_log` l
    ON l.`id` = ips.`adjust_log_id`
SET ips.`submit_time` = l.`submit_time`
WHERE l.`submit_time` IS NOT NULL
  AND (ips.`submit_time` IS NULL OR ips.`submit_time` != l.`submit_time`);

-- 11. 修复 ip_pool_status.audit_time：此前写入语句漏填 audit_time，优先取来源调库日志 audit_time
UPDATE `ip_pool_status` ips
INNER JOIN `ip_adjust_log` l
    ON l.`id` = ips.`adjust_log_id`
SET ips.`audit_time` = l.`audit_time`
WHERE ips.`audit_time` IS NULL
  AND l.`audit_time` IS NOT NULL;

-- 12. 修复 ip_pool_status.audit_time：无来源日志或日志仍为空时，用入池/提交/创建/修改时间兜底
UPDATE `ip_pool_status`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- 13. 修复 ip_pool_status.entry_time：兜底补齐空值（支撑近 180 天主体分析按实际入库时间判断）
UPDATE `ip_pool_status`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- 14. 修复 ip_pool_status_crmw.submit_time：此前 addPoolStatus 误写为 NOW()，须在兜底补齐前从来源调库日志回填原始提交时间
UPDATE `ip_pool_status_crmw` ipc
INNER JOIN `ip_adjust_log` l
    ON l.`id` = ipc.`adjust_log_id`
SET ipc.`submit_time` = l.`submit_time`
WHERE l.`submit_time` IS NOT NULL
  AND (ipc.`submit_time` IS NULL OR ipc.`submit_time` != l.`submit_time`);

-- 15. 修复 ip_pool_status_crmw.audit_time：此前写入语句漏填 audit_time，优先取来源调库日志 audit_time
UPDATE `ip_pool_status_crmw` ipc
INNER JOIN `ip_adjust_log` l
    ON l.`id` = ipc.`adjust_log_id`
SET ipc.`audit_time` = l.`audit_time`
WHERE ipc.`audit_time` IS NULL
  AND l.`audit_time` IS NOT NULL;

-- 16. 修复 ip_pool_status_crmw.audit_time：无来源日志或日志仍为空时，用入池/提交/创建/修改时间兜底
UPDATE `ip_pool_status_crmw`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- 17. 修复 ip_pool_status_crmw.entry_time：兜底补齐空值（支撑恒生 CRMW 重复导出③ 按实际入池时间判断）
UPDATE `ip_pool_status_crmw`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- 18. 修复 ip_pool_status_crmw.entry_time：临时代码转正此前误写为 mapping.updateTime（与 submit_time/crte_time 相同），对齐来源调库日志 entry_time
UPDATE `ip_pool_status_crmw` ipc
INNER JOIN `ip_adjust_log` l
    ON l.`id` = ipc.`adjust_log_id`
SET ipc.`entry_time` = l.`entry_time`
WHERE l.`audit_status` = '20'
  AND l.`entry_time` IS NOT NULL
  AND l.`entry_time` = l.`audit_time`
  AND ipc.`entry_time` IS NOT NULL
  AND ipc.`entry_time` = ipc.`submit_time`
  AND ipc.`entry_time` = ipc.`crte_time`
  AND l.`entry_time` > ipc.`entry_time`;

-- ------------------------------------------------------------
-- 2.2 基金链路（ip_adjust_log_fund、ip_pool_status_fund）
-- ------------------------------------------------------------

-- 1. 修复 ip_adjust_log_fund.audit_time：优先按 adjust_log_id 取最近一次人工审批/驳回（approve/reject）的 process_time（不含 start/condition/notify/submit/canceled）
UPDATE `ip_adjust_log_fund` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_fund`
    WHERE `adjust_log_id` IS NOT NULL
      AND `step_status` IN ('approve', 'reject')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) s
    ON s.`adjust_log_id` = l.`id`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_time` IS NULL;

-- 2. 修复 ip_adjust_log_fund.audit_time：联动/互斥/关联配套日志及 Excel 导入步骤（adjust_log_id 为空），继续按 adjust_batch_no 取最近一次人工审批/驳回时间
UPDATE `ip_adjust_log_fund` l
INNER JOIN (
    SELECT `adjust_batch_no`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_fund`
    WHERE `adjust_batch_no` IS NOT NULL
      AND `adjust_batch_no` != ''
      AND `step_status` IN ('approve', 'reject')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_batch_no`
) s
    ON s.`adjust_batch_no` = l.`adjust_batch_no`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_time` IS NULL
  AND l.`adjust_batch_no` IS NOT NULL
  AND l.`adjust_batch_no` != '';

-- 3. 修复 ip_adjust_log_fund.entry_time：非审批通过记录清空出入池时间
UPDATE `ip_adjust_log_fund`
SET `entry_time` = NULL
WHERE (`audit_status` IS NULL OR `audit_status` != '20')
  AND `entry_time` IS NOT NULL;

-- 4. 修复 ip_adjust_log_fund.entry_time：审批通过但为空时，优先从 ip_pool_status_fund（含已软删历史）回填
UPDATE `ip_adjust_log_fund` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`entry_time`) AS `max_entry_time`
    FROM `ip_pool_status_fund`
    WHERE `adjust_log_id` IS NOT NULL
      AND `entry_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) ipf
    ON ipf.`adjust_log_id` = l.`id`
SET l.`entry_time` = ipf.`max_entry_time`
WHERE l.`audit_status` = '20'
  AND l.`entry_time` IS NULL;

-- 5. 修复 ip_adjust_log_fund.audit_time：已通过但无人工审批步骤的直通流程，按 adjust_log_id 取 approval/auto/end 的 auto_process 时间
UPDATE `ip_adjust_log_fund` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_fund`
    WHERE `adjust_log_id` IS NOT NULL
      AND `step_status` = 'auto_process'
      AND `node_type` IN ('approval', 'auto', 'end')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) s
    ON s.`adjust_log_id` = l.`id`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_status` = '20'
  AND l.`audit_time` IS NULL;

-- 6. 修复 ip_adjust_log_fund.audit_time：已通过直通流程配套日志及 Excel 导入步骤，继续按 adjust_batch_no 取 approval/auto/end 的 auto_process 时间
UPDATE `ip_adjust_log_fund` l
INNER JOIN (
    SELECT `adjust_batch_no`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_fund`
    WHERE `adjust_batch_no` IS NOT NULL
      AND `adjust_batch_no` != ''
      AND `step_status` = 'auto_process'
      AND `node_type` IN ('approval', 'auto', 'end')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_batch_no`
) s
    ON s.`adjust_batch_no` = l.`adjust_batch_no`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_status` = '20'
  AND l.`audit_time` IS NULL
  AND l.`adjust_batch_no` IS NOT NULL
  AND l.`adjust_batch_no` != '';

-- 7. 修复 ip_adjust_log_fund.audit_time：已通过但无步骤记录时，优先用已回填的 entry_time，再用提交/修改/创建时间兜底
UPDATE `ip_adjust_log_fund`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `updt_time`, `crte_time`)
WHERE `audit_status` = '20'
  AND `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `updt_time`, `crte_time`) IS NOT NULL;

-- 8. 修复 ip_adjust_log_fund.entry_time：仍为空时用审核/提交/修改/创建时间兜底
UPDATE `ip_adjust_log_fund`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `updt_time`, `crte_time`)
WHERE `audit_status` = '20'
  AND `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `updt_time`, `crte_time`) IS NOT NULL;

-- 9. 修复 ip_pool_status_fund.audit_time：优先取来源调库日志 audit_time
UPDATE `ip_pool_status_fund` ipf
INNER JOIN `ip_adjust_log_fund` l
    ON l.`id` = ipf.`adjust_log_id`
SET ipf.`audit_time` = l.`audit_time`
WHERE ipf.`audit_time` IS NULL
  AND l.`audit_time` IS NOT NULL;

-- 10. 修复 ip_pool_status_fund.audit_time：仍为空时兜底补齐
UPDATE `ip_pool_status_fund`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- 11. 修复 ip_pool_status_fund.entry_time：兜底补齐空值
UPDATE `ip_pool_status_fund`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- ------------------------------------------------------------
-- 2.3 股票链路（ip_adjust_log_stock、ip_pool_status_stock）
-- ------------------------------------------------------------

-- 1. 修复 ip_adjust_log_stock.audit_time：优先按 adjust_log_id 取最近一次人工审批/驳回（approve/reject）的 process_time（不含 start/condition/notify/submit/canceled）
UPDATE `ip_adjust_log_stock` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_stock`
    WHERE `adjust_log_id` IS NOT NULL
      AND `step_status` IN ('approve', 'reject')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) s
    ON s.`adjust_log_id` = l.`id`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_time` IS NULL;

-- 2. 修复 ip_adjust_log_stock.audit_time：联动/互斥/关联配套日志及 Excel 导入步骤（adjust_log_id 为空），继续按 adjust_batch_no 取最近一次人工审批/驳回时间
UPDATE `ip_adjust_log_stock` l
INNER JOIN (
    SELECT `adjust_batch_no`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_stock`
    WHERE `adjust_batch_no` IS NOT NULL
      AND `adjust_batch_no` != ''
      AND `step_status` IN ('approve', 'reject')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_batch_no`
) s
    ON s.`adjust_batch_no` = l.`adjust_batch_no`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_time` IS NULL
  AND l.`adjust_batch_no` IS NOT NULL
  AND l.`adjust_batch_no` != '';

-- 3. 修复 ip_adjust_log_stock.entry_time：非审批通过记录清空出入池时间
UPDATE `ip_adjust_log_stock`
SET `entry_time` = NULL
WHERE (`audit_status` IS NULL OR `audit_status` != '20')
  AND `entry_time` IS NOT NULL;

-- 4. 修复 ip_adjust_log_stock.entry_time：审批通过但为空时，优先从 ip_pool_status_stock（含已软删历史）回填
UPDATE `ip_adjust_log_stock` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`entry_time`) AS `max_entry_time`
    FROM `ip_pool_status_stock`
    WHERE `adjust_log_id` IS NOT NULL
      AND `entry_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) ips
    ON ips.`adjust_log_id` = l.`id`
SET l.`entry_time` = ips.`max_entry_time`
WHERE l.`audit_status` = '20'
  AND l.`entry_time` IS NULL;

-- 5. 修复 ip_adjust_log_stock.audit_time：已通过但无人工审批步骤的直通流程，按 adjust_log_id 取 approval/auto/end 的 auto_process 时间
UPDATE `ip_adjust_log_stock` l
INNER JOIN (
    SELECT `adjust_log_id`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_stock`
    WHERE `adjust_log_id` IS NOT NULL
      AND `step_status` = 'auto_process'
      AND `node_type` IN ('approval', 'auto', 'end')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_log_id`
) s
    ON s.`adjust_log_id` = l.`id`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_status` = '20'
  AND l.`audit_time` IS NULL;

-- 6. 修复 ip_adjust_log_stock.audit_time：已通过直通流程配套日志及 Excel 导入步骤，继续按 adjust_batch_no 取 approval/auto/end 的 auto_process 时间
UPDATE `ip_adjust_log_stock` l
INNER JOIN (
    SELECT `adjust_batch_no`
         , MAX(`process_time`) AS `last_audit_time`
    FROM `ip_adjust_step_stock`
    WHERE `adjust_batch_no` IS NOT NULL
      AND `adjust_batch_no` != ''
      AND `step_status` = 'auto_process'
      AND `node_type` IN ('approval', 'auto', 'end')
      AND `process_time` IS NOT NULL
    GROUP BY `adjust_batch_no`
) s
    ON s.`adjust_batch_no` = l.`adjust_batch_no`
SET l.`audit_time` = s.`last_audit_time`
WHERE l.`audit_status` = '20'
  AND l.`audit_time` IS NULL
  AND l.`adjust_batch_no` IS NOT NULL
  AND l.`adjust_batch_no` != '';

-- 7. 修复 ip_adjust_log_stock.audit_time：已通过但无步骤记录时，优先用已回填的 entry_time，再用提交/修改/创建时间兜底
UPDATE `ip_adjust_log_stock`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `updt_time`, `crte_time`)
WHERE `audit_status` = '20'
  AND `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `updt_time`, `crte_time`) IS NOT NULL;

-- 8. 修复 ip_adjust_log_stock.entry_time：仍为空时用审核/提交/修改/创建时间兜底
UPDATE `ip_adjust_log_stock`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `updt_time`, `crte_time`)
WHERE `audit_status` = '20'
  AND `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `updt_time`, `crte_time`) IS NOT NULL;

-- 9. 修复 ip_pool_status_stock.audit_time：优先取来源调库日志 audit_time
UPDATE `ip_pool_status_stock` ips
INNER JOIN `ip_adjust_log_stock` l
    ON l.`id` = ips.`adjust_log_id`
SET ips.`audit_time` = l.`audit_time`
WHERE ips.`audit_time` IS NULL
  AND l.`audit_time` IS NOT NULL;

-- 10. 修复 ip_pool_status_stock.audit_time：仍为空时兜底补齐
UPDATE `ip_pool_status_stock`
SET `audit_time` = COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `audit_time` IS NULL
  AND COALESCE(`entry_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- 11. 修复 ip_pool_status_stock.entry_time：兜底补齐空值
UPDATE `ip_pool_status_stock`
SET `entry_time` = COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`)
WHERE `entry_time` IS NULL
  AND COALESCE(`audit_time`, `submit_time`, `crte_time`, `updt_time`) IS NOT NULL;

-- ============================================================
-- 三、其他存量配置说明（按需手动执行）
-- ============================================================
-- 1. ip_adjust_log.export_flag（恒生池增量导出改造为 export_flag 模式，提交 7a3834d）：
--    历史已通过且无需重复导出的调库日志，可按需批量标记为 1（已导出）；若需保留 NULL 待业务确认，则无需执行：
--    UPDATE `ip_adjust_log` SET `export_flag` = 1 WHERE `audit_status` = '20' AND `export_flag` IS NULL;
--
-- 2. sys_scheduled_task / ip_pool_auto_rule（提交 96fbb32 / 93fe1df / e6b4b50 / b08918c / 9357cc0 / 7a3834d / a761254）：
--    本期间 Demo 更新了以下定时任务配置及说明文案，因生产/测试环境可能已自定义参数与启停状态，此处不直接覆盖：
--    - b08918c / 9357cc0：新增 excludePoolIds / excludeSecurityTypes，security_expired_auto_out 排除 crmw（ip_pool_auto_rule id=1 文案同步）
--    - 7a3834d：hs_pool_increment_excel_export 参数由 lookbackDays / initialStartTime 改为 repeatExportDays
--    - a761254：company_inpool_bond_auto_in / company_abs_bond_auto_in 摘牌日参数由 minDaysToMaturity 统一重命名为 maturityOffsetDays
--    - 96fbb32 / 93fe1df / e6b4b50：到期出池 maturityOffsetDays 改为可选、恒生导出同步备份至 bak 目录、分级/CRMW 提醒文案更新
--    如需同步可参考 sql/rrs_scheduled_task_demo_data.sql 与 sql/rrs_pool_init_demo_data.sql 按 task_code / id 手动更新
--
-- 3. 存量非终审日志（audit_status IN ('00', '99')）残留 audit_time 人工核查（提交 d299e72 / 2b71a79）：
--    此前重提/撤回曾刷新 audit_time = NOW()，基金临时代码转正配套互斥调出日志也曾复制原日志 audit_time；
--    为避免误清多级审批中间已通过记录或无步骤记录的历史/演示数据，脚本不自动置空已有 audit_time，可按需先排查：
--    SELECT l.`id`, l.`adjust_batch_no`, l.`audit_status`, l.`adjust_type`, l.`submit_time`, l.`audit_time`
--    FROM `ip_adjust_log_fund` l
--    WHERE l.`audit_status` IN ('00', '99')
--      AND l.`audit_time` IS NOT NULL
--      AND NOT EXISTS (
--          SELECT 1
--          FROM `ip_adjust_step_fund` s
--          WHERE (s.`adjust_log_id` = l.`id`
--                 OR (l.`adjust_batch_no` IS NOT NULL AND l.`adjust_batch_no` != '' AND s.`adjust_batch_no` = l.`adjust_batch_no`))
--            AND s.`step_status` IN ('approve', 'reject')
--      );
