-- ============================================================
-- znty-rrs 存量数据库升级脚本：ABS 实际发行人展示字段（abs_issuer / abs_issuer_code）
-- MySQL version: 8.0.33
-- 用途：
--   1. 幂等为 rrs_securityinfo、ip_adjust_security_snapshot、ip_adjust_security_snapshot_crmw
--      补充 abs_issuer 与 abs_issuer_code 两列（存 ABS 计划管理人/信托/SPV，仅用于展示，非 ABS 为空）
--   2. ABS 上游初始导入时 issuer / issuer_code / inner_issuer_rating / rating_bondissuer /
--      rating_bondissuer_agency 五字段默认为空，审批通过后回写选定的权益人（在库或在途锁定，全部出库后解锁可换选）
--   3. 本脚本为一次性存量升级工具，不参与 ScriptTool 初始化脚本白名单
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- 1. 幂等补齐主档与两张调库快照表的 abs_issuer / abs_issuer_code 字段
DROP PROCEDURE IF EXISTS `rrs_upgrade_add_abs_issuer_columns`;
DELIMITER $$
CREATE PROCEDURE `rrs_upgrade_add_abs_issuer_columns`()
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'rrs_securityinfo'
          AND column_name = 'abs_issuer'
    ) THEN
        ALTER TABLE `rrs_securityinfo`
            ADD COLUMN `abs_issuer` varchar(256) DEFAULT NULL
                COMMENT 'ABS实际发行人名称（计划管理人/信托/SPV，上游提供且仅展示，非 ABS 为空；ABS 风控权益人存 issuer/issuer_code）'
                AFTER `convert_premium_rate`;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'rrs_securityinfo'
          AND column_name = 'abs_issuer_code'
    ) THEN
        ALTER TABLE `rrs_securityinfo`
            ADD COLUMN `abs_issuer_code` varchar(20) DEFAULT NULL
                COMMENT 'ABS实际发行人代码（计划管理人/信托/SPV，上游提供且仅展示，非 ABS 为空；ABS 风控权益人存 issuer/issuer_code）'
                AFTER `abs_issuer`;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'ip_adjust_security_snapshot'
          AND column_name = 'abs_issuer'
    ) THEN
        ALTER TABLE `ip_adjust_security_snapshot`
            ADD COLUMN `abs_issuer` varchar(256) DEFAULT NULL
                COMMENT 'ABS实际发行人名称（计划管理人/信托/SPV，仅展示，非 ABS 为空）'
                AFTER `issuer_code`;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'ip_adjust_security_snapshot'
          AND column_name = 'abs_issuer_code'
    ) THEN
        ALTER TABLE `ip_adjust_security_snapshot`
            ADD COLUMN `abs_issuer_code` varchar(20) DEFAULT NULL
                COMMENT 'ABS实际发行人代码（计划管理人/信托/SPV，仅展示，非 ABS 为空）'
                AFTER `abs_issuer`;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'ip_adjust_security_snapshot_crmw'
          AND column_name = 'abs_issuer'
    ) THEN
        ALTER TABLE `ip_adjust_security_snapshot_crmw`
            ADD COLUMN `abs_issuer` varchar(256) DEFAULT NULL
                COMMENT 'ABS实际发行人名称（计划管理人/信托/SPV，仅展示，非 ABS 为空）'
                AFTER `issuer_code`;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'ip_adjust_security_snapshot_crmw'
          AND column_name = 'abs_issuer_code'
    ) THEN
        ALTER TABLE `ip_adjust_security_snapshot_crmw`
            ADD COLUMN `abs_issuer_code` varchar(20) DEFAULT NULL
                COMMENT 'ABS实际发行人代码（计划管理人/信托/SPV，仅展示，非 ABS 为空）'
                AFTER `abs_issuer`;
    END IF;
END$$
DELIMITER ;

CALL `rrs_upgrade_add_abs_issuer_columns`();
DROP PROCEDURE IF EXISTS `rrs_upgrade_add_abs_issuer_columns`;

-- 2. 按主档现有 abs_issuer / abs_issuer_code 幂等回填存量普通调库快照（不覆盖已有快照值）
UPDATE `ip_adjust_security_snapshot` snap
INNER JOIN `rrs_securityinfo` si ON si.wind_code = snap.wind_code
SET snap.abs_issuer = si.abs_issuer
    , snap.abs_issuer_code = si.abs_issuer_code
WHERE snap.abs_issuer IS NULL
  AND si.abs_issuer IS NOT NULL;

-- 3. 按主档现有 abs_issuer / abs_issuer_code 幂等回填存量 CRMW 调库快照（不覆盖已有快照值）
UPDATE `ip_adjust_security_snapshot_crmw` snap
INNER JOIN `rrs_securityinfo` si ON si.wind_code = snap.wind_code
SET snap.abs_issuer = si.abs_issuer
    , snap.abs_issuer_code = si.abs_issuer_code
WHERE snap.abs_issuer IS NULL
  AND si.abs_issuer IS NOT NULL;
