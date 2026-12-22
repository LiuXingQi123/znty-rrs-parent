-- ============================================================
-- znty-rrs 存量数据库升级脚本（2026-12-15 下午 ~ 2026-12-18 表结构变更）
-- MySQL version: 8.0.33
-- 说明：
--   1. 执行前请先备份 znty_rrs 数据库，按顺序执行
--   2. 为 5 张表新增 18 个字段，并按临时代码对应证券主档补齐可匹配的历史数据
--   3. 回填只补充空值，不覆盖已有临时代码字段
--   4. 本脚本为一次性存量升级工具，不参与 ScriptTool 初始化/重置白名单（已登记排除清单）
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ============================================================
-- 一、表结构变更（ALTER TABLE）
-- ============================================================

-- 1. rrs_securityinfo（证券主档）
ALTER TABLE `rrs_securityinfo`
    ADD COLUMN `convert_value` DECIMAL(10, 4) DEFAULT NULL COMMENT '转换价值(元)，手工填写' AFTER `convert_price`;

-- 2. ip_adjust_security_snapshot（普通调库证券快照）
ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `convert_value` DECIMAL(10, 4) DEFAULT NULL COMMENT '转换价值(元)，手工填写' AFTER `convert_price`;

-- 3. ip_adjust_security_snapshot_crmw（CRMW 调库证券快照）
ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `convert_value` DECIMAL(10, 4) DEFAULT NULL COMMENT '转换价值(元)，手工填写' AFTER `convert_price`;

-- 4. ip_adjust_log（调库日志）
ALTER TABLE `ip_adjust_log`
    ADD COLUMN `export_flag` INT DEFAULT NULL COMMENT '是否已导出（备用字段）：1=已导出 / 0=未导出' AFTER `release_rules_flag`;

-- 5. rrs_temp_security_code（临时代码管理）
ALTER TABLE `rrs_temp_security_code`
    ADD COLUMN `temp_abs_issuer_code` VARCHAR(32) DEFAULT NULL COMMENT '临时 ABS 实际发行人代码，仅临时证券类型为 abs 时有值，关联 ais_inv_ods.wind_compintroduction.COMP_ID' AFTER `temp_company_name_snapshot`,
    ADD COLUMN `temp_abs_issuer` VARCHAR(200) DEFAULT NULL COMMENT '临时 ABS 实际发行人名称快照，仅临时证券类型为 abs 时有值' AFTER `temp_abs_issuer_code`,
    ADD COLUMN `temp_rights_holder_code` VARCHAR(32) DEFAULT NULL COMMENT '临时 ABS 权益人代码，仅临时证券类型为 abs 时有值，关联 ais_inv_ods.wind_compintroduction.COMP_ID' AFTER `temp_abs_issuer`,
    ADD COLUMN `temp_rights_holder` VARCHAR(200) DEFAULT NULL COMMENT '临时 ABS 权益人名称快照，仅临时证券类型为 abs 时有值' AFTER `temp_rights_holder_code`,
    ADD COLUMN `guarant_flag` TINYINT(1) DEFAULT NULL COMMENT '是否担保：0=否 / 1=是' AFTER `temp_maturity_date`,
    ADD COLUMN `guarantor_id` VARCHAR(32) DEFAULT NULL COMMENT '担保人主体代码，关联 ais_inv_ods.wind_compintroduction.COMP_ID' AFTER `guarant_flag`,
    ADD COLUMN `guarantor` VARCHAR(200) DEFAULT NULL COMMENT '担保人名称快照' AFTER `guarantor_id`,
    ADD COLUMN `yx_flag` TINYINT(1) DEFAULT NULL COMMENT '是否永续：0=否 / 1=是' AFTER `guarantor`,
    ADD COLUMN `cj_flag` TINYINT(1) DEFAULT NULL COMMENT '是否次级：0=否 / 1=是' AFTER `yx_flag`,
    ADD COLUMN `private_flag` TINYINT(1) DEFAULT NULL COMMENT '是否私募：0=否 / 1=是' AFTER `cj_flag`,
    ADD COLUMN `inright_flag` TINYINT(1) DEFAULT NULL COMMENT '是否含权：0=否 / 1=是' AFTER `private_flag`,
    ADD COLUMN `repurchase_flag` TINYINT(1) DEFAULT NULL COMMENT '是否回售：0=否 / 1=是' AFTER `inright_flag`,
    ADD COLUMN `redemption_flag` TINYINT(1) DEFAULT NULL COMMENT '是否赎回：0=否 / 1=是' AFTER `repurchase_flag`,
    ADD COLUMN `std_credit_flag` TINYINT(1) DEFAULT NULL COMMENT '是否标准信用债：0=否 / 1=是' AFTER `redemption_flag`;

-- ============================================================
-- 二、存量老数据修复（UPDATE）
-- ============================================================

-- 1. 按临时代码对应的证券主档回填 ABS、担保人及债券标志（不覆盖已有非空值）
UPDATE `rrs_temp_security_code` temp
INNER JOIN `rrs_securityinfo` si
    ON si.`wind_code` = temp.`temp_security_code`
SET temp.`temp_abs_issuer_code` = COALESCE(temp.`temp_abs_issuer_code`, si.`abs_issuer_code`)
  , temp.`temp_abs_issuer`      = COALESCE(temp.`temp_abs_issuer`, si.`abs_issuer`)
  , temp.`temp_rights_holder_code` = COALESCE(temp.`temp_rights_holder_code`, si.`issuer_code`)
  , temp.`temp_rights_holder`  = COALESCE(temp.`temp_rights_holder`, si.`issuer`)
  , temp.`guarant_flag`        = COALESCE(temp.`guarant_flag`, si.`guarant_flag`)
  , temp.`guarantor_id`        = COALESCE(temp.`guarantor_id`, si.`guarantor_id`)
  , temp.`guarantor`           = COALESCE(temp.`guarantor`, si.`guarantor`)
  , temp.`yx_flag`             = COALESCE(temp.`yx_flag`, si.`yx_flag`)
  , temp.`cj_flag`             = COALESCE(temp.`cj_flag`, si.`cj_flag`)
  , temp.`private_flag`        = COALESCE(temp.`private_flag`, si.`private_flag`)
  , temp.`inright_flag`        = COALESCE(temp.`inright_flag`, si.`inright_flag`)
  , temp.`repurchase_flag`     = COALESCE(temp.`repurchase_flag`, si.`repurchase_flag`)
  , temp.`redemption_flag`     = COALESCE(temp.`redemption_flag`, si.`redemption_flag`)
  , temp.`std_credit_flag`     = COALESCE(temp.`std_credit_flag`, si.`std_credit_flag`)
WHERE (temp.`temp_abs_issuer_code` IS NULL AND si.`abs_issuer_code` IS NOT NULL)
   OR (temp.`temp_abs_issuer` IS NULL AND si.`abs_issuer` IS NOT NULL)
   OR (temp.`temp_rights_holder_code` IS NULL AND si.`issuer_code` IS NOT NULL)
   OR (temp.`temp_rights_holder` IS NULL AND si.`issuer` IS NOT NULL)
   OR (temp.`guarant_flag` IS NULL AND si.`guarant_flag` IS NOT NULL)
   OR (temp.`guarantor_id` IS NULL AND si.`guarantor_id` IS NOT NULL)
   OR (temp.`guarantor` IS NULL AND si.`guarantor` IS NOT NULL)
   OR (temp.`yx_flag` IS NULL AND si.`yx_flag` IS NOT NULL)
   OR (temp.`cj_flag` IS NULL AND si.`cj_flag` IS NOT NULL)
   OR (temp.`private_flag` IS NULL AND si.`private_flag` IS NOT NULL)
   OR (temp.`inright_flag` IS NULL AND si.`inright_flag` IS NOT NULL)
   OR (temp.`repurchase_flag` IS NULL AND si.`repurchase_flag` IS NOT NULL)
   OR (temp.`redemption_flag` IS NULL AND si.`redemption_flag` IS NOT NULL)
   OR (temp.`std_credit_flag` IS NULL AND si.`std_credit_flag` IS NOT NULL);
