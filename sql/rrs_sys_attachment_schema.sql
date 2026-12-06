-- ============================================================
-- znty-rrs 系统附件关联表 - 建库建表脚本
-- MySQL version: 8.0.33
-- 说明：首次部署执行，创建系统附件关联表结构
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 删除旧表（若存在）
-- ----------------------------------------------------------------------------
-- 删除外部报告库表
DROP TABLE IF EXISTS `rrs_report_out`;
-- 删除内部报告库表
DROP TABLE IF EXISTS `rrs_report_in`;
-- 删除系统附件关联表
DROP TABLE IF EXISTS `sys_attachment`;

-- ----------------------------------------------------------------------------
-- 1. 系统附件关联表
-- 创建系统附件关联表
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_attachment`
(
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `table_name`          VARCHAR(64)  DEFAULT NULL            COMMENT '关联表名称（如：ip_adjust_log / ip_adjust_log_fund / ip_adjust_log_stock / rrs_report_in / rrs_report_out 等）',
    `main_id`             BIGINT       DEFAULT NULL            COMMENT '关联主键 ID',
    `source_attachment_id` BIGINT      DEFAULT NULL            COMMENT '报告库来源附件 ID，手工上传及报告库原件为空',
    `attachment_category` VARCHAR(32)  DEFAULT NULL            COMMENT '业务附件分类：credit_report_hand=债券信评报告手工 / credit_report_in=债券信评报告内部 / credit_report_out=债券信评报告外部 / material_hand=债券其他材料手工 / material_in=债券其他材料内部 / material_out=债券其他材料外部 / fund_report_hand=基金报告手工 / fund_report_in=基金报告内部 / fund_report_out=基金报告外部 / fund_material_hand=基金其他材料手工 / fund_material_in=基金其他材料内部 / fund_material_out=基金其他材料外部 / stock_report_hand=股票报告手工 / stock_report_in=股票报告内部 / stock_report_out=股票报告外部 / stock_material_hand=股票其他材料手工 / stock_material_in=股票其他材料内部 / stock_material_out=股票其他材料外部 / report_in=内部报告 / report_out=外部报告',
    `file_type`           VARCHAR(16)  DEFAULT NULL            COMMENT '附件类型：xls=xls文件 / xlsx=xlsx文件 / pdf=pdf文件 / doc=doc文件 / docx=docx文件 / json=json文件',
    `original_file_name`  VARCHAR(255) DEFAULT NULL            COMMENT '用户上传的原始文件名称',
    `new_file_name`       VARCHAR(255) DEFAULT NULL            COMMENT '新附件名称',
    `file_size`           BIGINT       DEFAULT NULL            COMMENT '文件大小，单位字节',
    `content_type`        VARCHAR(128) DEFAULT NULL            COMMENT '文件 MIME 类型',
    `full_url`            VARCHAR(512) DEFAULT NULL            COMMENT '附件下载访问地址',
    `file_name`           VARCHAR(512) DEFAULT NULL            COMMENT '服务器保存的相对文件路径',
    `uploader_id`         VARCHAR(32)  DEFAULT NULL            COMMENT '上传人 ID',
    `is_deleted`          TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`           DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`           DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '系统附件关联表';

-- ----------------------------------------------------------------------------
-- 2. 内部报告库表
-- 创建内部报告库表
-- ----------------------------------------------------------------------------
CREATE TABLE `rrs_report_in`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `author_name`   VARCHAR(64)  DEFAULT NULL            COMMENT '作者姓名',
    `report_title`  VARCHAR(256) DEFAULT NULL            COMMENT '报告标题',
    `report_type`   VARCHAR(32)  DEFAULT NULL            COMMENT '报告类型：bond_in_report=债券入库报告 / bond_out_report=债券出库报告 / fund_in_report=基金入库报告 / fund_out_report=基金出库报告 / stock_in_report=股票入库报告 / stock_out_report=股票出库报告 / other_report=其他报告',
    `security_code` VARCHAR(64)  DEFAULT NULL            COMMENT '证券编码',
    `company_code`  VARCHAR(64)  DEFAULT NULL            COMMENT '主体编码',
    `security_type` VARCHAR(32)  DEFAULT NULL            COMMENT '证券类型：bond=债券 / fund=基金 / stock=股票 / company=主体 / other=其他',
    `data_source`   VARCHAR(16)  DEFAULT NULL            COMMENT '数据来源：migrated=迁移数据 / uploaded=系统上传数据',
    `is_deleted`    TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`     DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`     DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '内部报告库表';

-- ----------------------------------------------------------------------------
-- 3. 外部报告库表
-- 创建外部报告库表
-- ----------------------------------------------------------------------------
CREATE TABLE `rrs_report_out`
(
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `author_name`     VARCHAR(64)  DEFAULT NULL            COMMENT '作者姓名',
    `source_org_name` VARCHAR(128) DEFAULT NULL            COMMENT '来源机构名称',
    `report_title`    VARCHAR(256) DEFAULT NULL            COMMENT '报告标题',
    `report_type`     VARCHAR(32)  DEFAULT NULL            COMMENT '报告类型：bond_in_report=债券入库报告 / bond_out_report=债券出库报告 / fund_in_report=基金入库报告 / fund_out_report=基金出库报告 / stock_in_report=股票入库报告 / stock_out_report=股票出库报告 / other_report=其他报告',
    `security_code`   VARCHAR(64)  DEFAULT NULL            COMMENT '证券编码',
    `company_code`    VARCHAR(64)  DEFAULT NULL            COMMENT '主体编码',
    `security_type`   VARCHAR(32)  DEFAULT NULL            COMMENT '证券类型：bond=债券 / fund=基金 / stock=股票 / company=主体 / other=其他',
    `data_source`     VARCHAR(16)  DEFAULT NULL            COMMENT '数据来源：migrated=迁移数据 / uploaded=系统上传数据',
    `is_deleted`      TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`       DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`       DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '外部报告库表';
