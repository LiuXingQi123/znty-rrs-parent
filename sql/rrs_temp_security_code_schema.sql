-- ============================================================
-- znty-rrs 临时代码管理表 - 建表脚本
-- MySQL version: 8.0.33
-- 说明：维护临时证券代码、正式证券代码更新及取消发行状态
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 删除旧表（若存在）
-- ----------------------------------------------------------------------------
-- 删除临时代码表
DROP TABLE IF EXISTS `rrs_temp_security_code`;
-- 删除临时代码替换日志表
DROP TABLE IF EXISTS `rrs_temp_security_code_update_log`;

-- ----------------------------------------------------------------------------
-- 1. 临时代码表
-- ----------------------------------------------------------------------------
CREATE TABLE `rrs_temp_security_code`
(
    `id`                         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `sec_id`                     VARCHAR(100) DEFAULT NULL            COMMENT '证券 ID',
    `temp_security_full_name`    VARCHAR(300) DEFAULT NULL            COMMENT '临时证券全称',
    `temp_security_short_name`   VARCHAR(100) DEFAULT NULL            COMMENT '临时证券简称',
    `temp_security_code`         VARCHAR(100) DEFAULT NULL            COMMENT '临时证券代码',
    `temp_security_market`       VARCHAR(32)  DEFAULT NULL            COMMENT '临时证券市场：SSE=上海证券交易所 / SZSE=深圳证券交易所 / NIB=银行间市场 / BSE=北京证券交易所 / COMPANY=主体 / OTC=场外市场 / QDII=其他QDII市场 / OTHER=其他',
    `temp_security_type`         VARCHAR(64)  DEFAULT NULL            COMMENT '临时证券类型编码，关联 dict_security_type.security_type',
    `temp_mitigation_code`       VARCHAR(100) DEFAULT NULL            COMMENT '临时缓释凭证代码',
    `temp_company_code`          VARCHAR(32)  DEFAULT NULL            COMMENT '临时关联主体代码，关联 ais_inv_ods.wind_compintroduction.COMP_ID',
    `temp_company_name_snapshot` VARCHAR(200) DEFAULT NULL            COMMENT '临时关联主体名称快照',
    `temp_abs_issuer_code`       VARCHAR(32)  DEFAULT NULL            COMMENT '临时 ABS 实际发行人代码，仅临时证券类型为 abs 时有值，关联 ais_inv_ods.wind_compintroduction.COMP_ID',
    `temp_abs_issuer`            VARCHAR(200) DEFAULT NULL            COMMENT '临时 ABS 实际发行人名称快照，仅临时证券类型为 abs 时有值',
    `temp_rights_holder_code`    VARCHAR(32)  DEFAULT NULL            COMMENT '临时 ABS 权益人代码，仅临时证券类型为 abs 时有值，关联 ais_inv_ods.wind_compintroduction.COMP_ID',
    `temp_rights_holder`         VARCHAR(200) DEFAULT NULL            COMMENT '临时 ABS 权益人名称快照，仅临时证券类型为 abs 时有值',
    `temp_issue_date`            DATE         DEFAULT NULL            COMMENT '临时发行日期',
    `temp_maturity_date`         DATE         DEFAULT NULL            COMMENT '临时到期日期',
    `guarant_flag`               TINYINT(1)   DEFAULT NULL            COMMENT '是否担保：0=否 / 1=是',
    `guarantor_id`               VARCHAR(32)  DEFAULT NULL            COMMENT '担保人主体代码，关联 ais_inv_ods.wind_compintroduction.COMP_ID',
    `guarantor`                  VARCHAR(200) DEFAULT NULL            COMMENT '担保人名称快照',
    `yx_flag`                    TINYINT(1)   DEFAULT NULL            COMMENT '是否永续：0=否 / 1=是',
    `cj_flag`                    TINYINT(1)   DEFAULT NULL            COMMENT '是否次级：0=否 / 1=是',
    `private_flag`               TINYINT(1)   DEFAULT NULL            COMMENT '是否私募：0=否 / 1=是',
    `inright_flag`               TINYINT(1)   DEFAULT NULL            COMMENT '是否含权：0=否 / 1=是',
    `repurchase_flag`            TINYINT(1)   DEFAULT NULL            COMMENT '是否回售：0=否 / 1=是',
    `redemption_flag`            TINYINT(1)   DEFAULT NULL            COMMENT '是否赎回：0=否 / 1=是',
    `std_credit_flag`            TINYINT(1)   DEFAULT NULL            COMMENT '是否标准信用债：0=否 / 1=是',
    `security_name`              VARCHAR(200) DEFAULT NULL            COMMENT '正式证券名称',
    `security_code`              VARCHAR(100) DEFAULT NULL            COMMENT '正式证券代码，尚未补齐时为 NULL，不使用空字符串',
    `security_market`            VARCHAR(32)  DEFAULT NULL            COMMENT '正式证券市场：SSE=上海证券交易所 / SZSE=深圳证券交易所 / NIB=银行间市场 / BSE=北京证券交易所 / COMPANY=主体 / OTC=场外市场 / QDII=其他QDII市场 / OTHER=其他',
    `security_type`              VARCHAR(64)  DEFAULT NULL            COMMENT '正式证券类型编码，关联 dict_security_type.security_type',
    `update_time`                DATETIME     DEFAULT NULL            COMMENT '业务更新时间，更新为正式证券或取消发行时写入',
    `status`                     VARCHAR(32)  DEFAULT NULL            COMMENT '状态：temporary=临时 / updated=已更新 / cancelled=已取消',
    `is_deleted`                 TINYINT(1)   DEFAULT NULL            COMMENT '是否删除：0=否 / 1=是',
    `oprt_source`                VARCHAR(32)  DEFAULT NULL            COMMENT '操作来源：manual=人工 / job=定时任务 / other=其他',
    `memo`                       VARCHAR(500) DEFAULT NULL            COMMENT '备注',
    `crte_time`                  DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`                  DATETIME     DEFAULT NULL            COMMENT '更新时间',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='临时代码表';

-- ----------------------------------------------------------------------------
-- 2. 临时代码替换日志表
-- ----------------------------------------------------------------------------
CREATE TABLE `rrs_temp_security_code_update_log`
(
    `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `temp_security_name` VARCHAR(200) DEFAULT NULL            COMMENT '临时证券名称',
    `temp_security_code` VARCHAR(100) DEFAULT NULL            COMMENT '临时证券代码',
    `temp_security_market` VARCHAR(32) DEFAULT NULL           COMMENT '临时证券市场：SSE=上海证券交易所 / SZSE=深圳证券交易所 / NIB=银行间市场 / BSE=北京证券交易所 / COMPANY=主体 / OTC=场外市场 / QDII=其他QDII市场 / OTHER=其他',
    `temp_security_type` VARCHAR(64)  DEFAULT NULL            COMMENT '临时证券类型编码，关联 dict_security_type.security_type',
    `security_name`     VARCHAR(200) DEFAULT NULL            COMMENT '正式证券名称',
    `security_code`     VARCHAR(100) DEFAULT NULL            COMMENT '正式证券代码',
    `security_market`   VARCHAR(32)  DEFAULT NULL            COMMENT '正式证券市场：SSE=上海证券交易所 / SZSE=深圳证券交易所 / NIB=银行间市场 / BSE=北京证券交易所 / COMPANY=主体 / OTC=场外市场 / QDII=其他QDII市场 / OTHER=其他',
    `security_type`     VARCHAR(64)  DEFAULT NULL            COMMENT '正式证券类型编码，关联 dict_security_type.security_type',
    `replace_table_name` VARCHAR(100) DEFAULT NULL            COMMENT '被替换表名',
    `replace_record_id` BIGINT       DEFAULT NULL            COMMENT '被替换记录 ID',
    `replace_status`    VARCHAR(32)  DEFAULT NULL            COMMENT '替换状态：success=成功',
    `replace_time`      DATETIME     DEFAULT NULL            COMMENT '替换时间',
    `crte_time`         DATETIME     DEFAULT NULL            COMMENT '创建时间',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='临时代码替换日志表';
