-- ============================================================
-- znty-rrs 存量数据库升级脚本（2026-12-10 ~ 2026-12-15 表结构变更及老数据修复）
-- MySQL version: 8.0.33
-- 说明：
--   1. 执行前请先备份 znty_rrs 数据库；按顺序执行即可，也可按需分段执行
--   2. 覆盖 7 张表的字段新增/更名/拆分及对应老数据修复
--   3. 注意：rrs_temp_security_code 必须先新增两列、迁移老数据，再执行 DROP COLUMN temp_security_name
--   4. 本脚本为一次性存量升级工具，不参与 ScriptTool 初始化/重置白名单（已登记排除清单）
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ============================================================
-- 一、表结构变更（ALTER TABLE）
-- ============================================================

-- 1. rrs_securityinfo（证券主档）
ALTER TABLE `rrs_securityinfo`
    CHANGE COLUMN `analysis` `issuer_analysis` longtext DEFAULT NULL COMMENT '主体分析，最大输入长度 5000 字';

ALTER TABLE `rrs_securityinfo`
    ADD COLUMN `security_analysis` longtext DEFAULT NULL COMMENT '证券分析，最大输入长度 5000 字' AFTER `issuer_analysis`;

ALTER TABLE `rrs_securityinfo`
    ADD COLUMN `private_flag` int DEFAULT NULL COMMENT '是否私募：1=私募 / 0=非私募' AFTER `abs_flag`;

ALTER TABLE `rrs_securityinfo`
    ADD COLUMN `abs_issuer` varchar(256) DEFAULT NULL COMMENT 'ABS实际发行人名称（计划管理人/信托/SPV，上游提供且仅展示，非 ABS 为空；ABS 风控权益人存 issuer/issuer_code）' AFTER `convert_premium_rate`;

ALTER TABLE `rrs_securityinfo`
    ADD COLUMN `abs_issuer_code` varchar(20) DEFAULT NULL COMMENT 'ABS实际发行人代码（计划管理人/信托/SPV，上游提供且仅展示，非 ABS 为空；ABS 风控权益人存 issuer/issuer_code）' AFTER `abs_issuer`;

-- 2. ip_adjust_security_snapshot（普通调库证券快照）
ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `abs_issuer` VARCHAR(256) DEFAULT NULL COMMENT 'ABS实际发行人名称（计划管理人/信托/SPV，仅展示，非 ABS 为空）' AFTER `issuer_code`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `abs_issuer_code` VARCHAR(20) DEFAULT NULL COMMENT 'ABS实际发行人代码（计划管理人/信托/SPV，仅展示，非 ABS 为空）' AFTER `abs_issuer`;

ALTER TABLE `ip_adjust_security_snapshot`
    CHANGE COLUMN `analysis` `issuer_analysis` LONGTEXT DEFAULT NULL COMMENT '主体分析，最大输入长度 5000 字，允许 NULL 或空字符串';

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `security_analysis` LONGTEXT DEFAULT NULL COMMENT '证券分析，最大输入长度 5000 字，允许 NULL 或空字符串' AFTER `issuer_analysis`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `private_flag` INT DEFAULT NULL COMMENT '是否私募：1=私募 / 0=非私募' AFTER `abs_flag`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `yx_flag` INT DEFAULT NULL COMMENT '是否永续' AFTER `private_flag`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `cj_flag` INT DEFAULT NULL COMMENT '是否次级' AFTER `yx_flag`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `inright_flag` INT DEFAULT NULL COMMENT '是否含权债' AFTER `cj_flag`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `redemption_flag` INT DEFAULT NULL COMMENT '是否可赎回' AFTER `inright_flag`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `repurchase_flag` INT DEFAULT NULL COMMENT '可回售性' AFTER `redemption_flag`;

ALTER TABLE `ip_adjust_security_snapshot`
    ADD COLUMN `std_credit_flag` INT DEFAULT NULL COMMENT '标准信用债标识：1=标准信用债 / 0=非标准信用债 / NULL=未判定' AFTER `repurchase_flag`;

-- 3. ip_adjust_security_snapshot_crmw（CRMW 调库证券快照）
ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `abs_issuer` VARCHAR(256) DEFAULT NULL COMMENT 'ABS实际发行人名称（计划管理人/信托/SPV，仅展示，非 ABS 为空）' AFTER `issuer_code`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `abs_issuer_code` VARCHAR(20) DEFAULT NULL COMMENT 'ABS实际发行人代码（计划管理人/信托/SPV，仅展示，非 ABS 为空）' AFTER `abs_issuer`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    CHANGE COLUMN `analysis` `issuer_analysis` LONGTEXT DEFAULT NULL COMMENT '主体分析，最大输入长度 5000 字';

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `security_analysis` LONGTEXT DEFAULT NULL COMMENT '证券分析，最大输入长度 5000 字' AFTER `issuer_analysis`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `private_flag` INT DEFAULT NULL COMMENT '是否私募：1=私募 / 0=非私募' AFTER `abs_flag`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `yx_flag` INT DEFAULT NULL COMMENT '是否永续' AFTER `private_flag`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `cj_flag` INT DEFAULT NULL COMMENT '是否次级' AFTER `yx_flag`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `inright_flag` INT DEFAULT NULL COMMENT '是否含权债' AFTER `cj_flag`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `redemption_flag` INT DEFAULT NULL COMMENT '是否可赎回' AFTER `inright_flag`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `repurchase_flag` INT DEFAULT NULL COMMENT '可回售性' AFTER `redemption_flag`;

ALTER TABLE `ip_adjust_security_snapshot_crmw`
    ADD COLUMN `std_credit_flag` INT DEFAULT NULL COMMENT '标准信用债标识：1=标准信用债 / 0=非标准信用债 / NULL=未判定' AFTER `repurchase_flag`;

-- 4. ip_adjust_log（调库日志）
ALTER TABLE `ip_adjust_log`
    ADD COLUMN `release_rules_flag` INT DEFAULT NULL COMMENT '是否放开规则：1=是 / 0=否' AFTER `adjust_advice`;

-- 5. rrs_temp_security_code（临时代码管理：先新增两列 -> 迁移老数据 -> 再删旧列）
ALTER TABLE `rrs_temp_security_code`
    ADD COLUMN `temp_security_full_name` VARCHAR(300) DEFAULT NULL COMMENT '临时证券全称' AFTER `sec_id`;

ALTER TABLE `rrs_temp_security_code`
    ADD COLUMN `temp_security_short_name` VARCHAR(100) DEFAULT NULL COMMENT '临时证券简称' AFTER `temp_security_full_name`;

UPDATE `rrs_temp_security_code`
SET `temp_security_full_name`  = COALESCE(NULLIF(TRIM(`temp_security_full_name`), ''), TRIM(`temp_security_name`))
  , `temp_security_short_name` = COALESCE(NULLIF(TRIM(`temp_security_short_name`), ''), LEFT(TRIM(`temp_security_name`), 100))
WHERE `temp_security_name` IS NOT NULL
  AND TRIM(`temp_security_name`) <> ''
  AND (`temp_security_full_name` IS NULL OR TRIM(`temp_security_full_name`) = ''
       OR `temp_security_short_name` IS NULL OR TRIM(`temp_security_short_name`) = '');

ALTER TABLE `rrs_temp_security_code`
    DROP COLUMN `temp_security_name`;

-- 6. ip_investment_pool & ip_investment_pool_evt（投资池主表及审计表）
ALTER TABLE `ip_investment_pool`
    ADD COLUMN `pool_category` VARCHAR(32) DEFAULT NULL COMMENT '投资池大类（归属条线）：bond=债券 / stock=股票 / fund=基金；决定业务查询与调库选池归属，区别于 pool_type（业务规则）与 variety_codes（准入品种）' AFTER `pool_type`;

ALTER TABLE `ip_investment_pool_evt`
    ADD COLUMN `pool_category` VARCHAR(32) DEFAULT NULL COMMENT '投资池大类（归属条线）：bond=债券 / stock=股票 / fund=基金；决定业务查询与调库选池归属，区别于 pool_type（业务规则）与 variety_codes（准入品种）' AFTER `pool_type`;

-- ============================================================
-- 二、存量老数据修复（UPDATE）
-- ============================================================

-- 1. 回填 ip_investment_pool.pool_category（按 pool_type 与 variety_codes 推导归属条线）
UPDATE `ip_investment_pool`
SET `pool_category` = CASE
    WHEN `pool_type` IN ('stock', 'stock_product') THEN 'stock'
    WHEN `pool_type` = 'fund' THEN 'fund'
    WHEN `pool_type` IN ('credit_bond', 'offshore_bond', 'convertible_bond', 'bond_product', 'special_account', 'crmw') THEN 'bond'
    WHEN `variety_codes` IS NOT NULL
         AND JSON_CONTAINS(`variety_codes`, '"stock"')
         AND NOT JSON_CONTAINS(`variety_codes`, '"bond"') THEN 'stock'
    WHEN `variety_codes` IS NOT NULL
         AND JSON_CONTAINS(`variety_codes`, '"fund"')
         AND NOT JSON_CONTAINS(`variety_codes`, '"bond"') THEN 'fund'
    ELSE 'bond'
END
WHERE `pool_category` IS NULL
   OR TRIM(`pool_category`) = '';

-- 2. 同步回填审计表 ip_investment_pool_evt.pool_category
UPDATE `ip_investment_pool_evt`
SET `pool_category` = CASE
    WHEN `pool_type` IN ('stock', 'stock_product') THEN 'stock'
    WHEN `pool_type` = 'fund' THEN 'fund'
    WHEN `pool_type` IN ('credit_bond', 'offshore_bond', 'convertible_bond', 'bond_product', 'special_account', 'crmw') THEN 'bond'
    WHEN `variety_codes` IS NOT NULL
         AND JSON_CONTAINS(`variety_codes`, '"stock"')
         AND NOT JSON_CONTAINS(`variety_codes`, '"bond"') THEN 'stock'
    WHEN `variety_codes` IS NOT NULL
         AND JSON_CONTAINS(`variety_codes`, '"fund"')
         AND NOT JSON_CONTAINS(`variety_codes`, '"bond"') THEN 'fund'
    ELSE 'bond'
END
WHERE `pool_category` IS NULL
   OR TRIM(`pool_category`) = '';

-- 3. 按证券主档 rrs_securityinfo 回填普通调库快照新增字段（不覆盖已有非空值）
UPDATE `ip_adjust_security_snapshot` snap
INNER JOIN `rrs_securityinfo` si
    ON si.`wind_code` = snap.`wind_code`
SET snap.`abs_issuer`        = COALESCE(snap.`abs_issuer`, si.`abs_issuer`)
  , snap.`abs_issuer_code`   = COALESCE(snap.`abs_issuer_code`, si.`abs_issuer_code`)
  , snap.`security_analysis` = COALESCE(snap.`security_analysis`, si.`security_analysis`)
  , snap.`private_flag`      = COALESCE(snap.`private_flag`, si.`private_flag`)
  , snap.`yx_flag`           = COALESCE(snap.`yx_flag`, si.`yx_flag`)
  , snap.`cj_flag`           = COALESCE(snap.`cj_flag`, si.`cj_flag`)
  , snap.`inright_flag`      = COALESCE(snap.`inright_flag`, si.`inright_flag`)
  , snap.`redemption_flag`   = COALESCE(snap.`redemption_flag`, si.`redemption_flag`)
  , snap.`repurchase_flag`   = COALESCE(snap.`repurchase_flag`, si.`repurchase_flag`)
  , snap.`std_credit_flag`   = COALESCE(snap.`std_credit_flag`, si.`std_credit_flag`)
WHERE (snap.`abs_issuer` IS NULL AND si.`abs_issuer` IS NOT NULL)
   OR (snap.`abs_issuer_code` IS NULL AND si.`abs_issuer_code` IS NOT NULL)
   OR (snap.`security_analysis` IS NULL AND si.`security_analysis` IS NOT NULL)
   OR (snap.`private_flag` IS NULL AND si.`private_flag` IS NOT NULL)
   OR (snap.`yx_flag` IS NULL AND si.`yx_flag` IS NOT NULL)
   OR (snap.`cj_flag` IS NULL AND si.`cj_flag` IS NOT NULL)
   OR (snap.`inright_flag` IS NULL AND si.`inright_flag` IS NOT NULL)
   OR (snap.`redemption_flag` IS NULL AND si.`redemption_flag` IS NOT NULL)
   OR (snap.`repurchase_flag` IS NULL AND si.`repurchase_flag` IS NOT NULL)
   OR (snap.`std_credit_flag` IS NULL AND si.`std_credit_flag` IS NOT NULL);

-- 4. 按证券主档 rrs_securityinfo 回填 CRMW 调库快照新增字段（不覆盖已有非空值）
UPDATE `ip_adjust_security_snapshot_crmw` snap
INNER JOIN `rrs_securityinfo` si
    ON si.`wind_code` = snap.`wind_code`
SET snap.`abs_issuer`        = COALESCE(snap.`abs_issuer`, si.`abs_issuer`)
  , snap.`abs_issuer_code`   = COALESCE(snap.`abs_issuer_code`, si.`abs_issuer_code`)
  , snap.`security_analysis` = COALESCE(snap.`security_analysis`, si.`security_analysis`)
  , snap.`private_flag`      = COALESCE(snap.`private_flag`, si.`private_flag`)
  , snap.`yx_flag`           = COALESCE(snap.`yx_flag`, si.`yx_flag`)
  , snap.`cj_flag`           = COALESCE(snap.`cj_flag`, si.`cj_flag`)
  , snap.`inright_flag`      = COALESCE(snap.`inright_flag`, si.`inright_flag`)
  , snap.`redemption_flag`   = COALESCE(snap.`redemption_flag`, si.`redemption_flag`)
  , snap.`repurchase_flag`   = COALESCE(snap.`repurchase_flag`, si.`repurchase_flag`)
  , snap.`std_credit_flag`   = COALESCE(snap.`std_credit_flag`, si.`std_credit_flag`)
WHERE (snap.`abs_issuer` IS NULL AND si.`abs_issuer` IS NOT NULL)
   OR (snap.`abs_issuer_code` IS NULL AND si.`abs_issuer_code` IS NOT NULL)
   OR (snap.`security_analysis` IS NULL AND si.`security_analysis` IS NOT NULL)
   OR (snap.`private_flag` IS NULL AND si.`private_flag` IS NOT NULL)
   OR (snap.`yx_flag` IS NULL AND si.`yx_flag` IS NOT NULL)
   OR (snap.`cj_flag` IS NULL AND si.`cj_flag` IS NOT NULL)
   OR (snap.`inright_flag` IS NULL AND si.`inright_flag` IS NOT NULL)
   OR (snap.`redemption_flag` IS NULL AND si.`redemption_flag` IS NOT NULL)
   OR (snap.`repurchase_flag` IS NULL AND si.`repurchase_flag` IS NOT NULL)
   OR (snap.`std_credit_flag` IS NULL AND si.`std_credit_flag` IS NOT NULL);

-- 5. 其他字段说明：
--    - rrs_securityinfo / 两张快照表原 analysis 数据通过 CHANGE COLUMN 自动保留在 issuer_analysis；
--    - rrs_securityinfo.private_flag / abs_issuer / abs_issuer_code 属于上游外部导入字段，后续由上游同步补齐；
--    - ip_adjust_log.release_rules_flag 历史调库默认允许保留 NULL；若业务需统一刷为 0（未放开规则），可取消下方注释执行：
--    UPDATE `ip_adjust_log` SET `release_rules_flag` = 0 WHERE `release_rules_flag` IS NULL;
