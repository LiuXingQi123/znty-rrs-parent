-- ============================================================
-- znty-rrs 通用导入临时表 - 建库建表脚本
-- MySQL version: 8.0.33
-- 说明：导入临时主表 sys_imp_tmp + 明细 sys_imp_tmp_detl
--       业务专有数据走 fld00N 通用槽，语义由 biz_type 在业务代码中约定
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 删除旧表（若存在）
-- ----------------------------------------------------------------------------
-- 删除通用导入校验结果明细表
DROP TABLE IF EXISTS sys_imp_tmp_chk_detl;
-- 删除通用导入临时明细表
DROP TABLE IF EXISTS `sys_imp_tmp_detl`;
-- 删除通用导入临时主表
DROP TABLE IF EXISTS `sys_imp_tmp`;
-- 删除导入临时批次表（历史表名）
DROP TABLE IF EXISTS `sys_imp_tmp_batch`;

-- ----------------------------------------------------------------------------
-- 1. 通用导入临时主表
-- 通用导入临时主表（批次）
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_imp_tmp`
(
    `id`            BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `imp_id`        VARCHAR(32)   DEFAULT NULL COMMENT '导入批次号',
    `biz_type`      VARCHAR(32)   DEFAULT NULL COMMENT '业务类型 code（由各业务约定）',
    `template_code` VARCHAR(64)   DEFAULT NULL COMMENT '模板编码',
    `file_name`     VARCHAR(256)  DEFAULT NULL COMMENT '原始文件名',
    `file_size`     BIGINT        DEFAULT NULL COMMENT '文件字节数',
    `file_path`     VARCHAR(512)  DEFAULT NULL COMMENT '文件存储路径',
    `option_json`   VARCHAR(2000) DEFAULT NULL COMMENT '导入选项 JSON（业务自定义键）',
    `total_count`   INT           DEFAULT NULL COMMENT '明细总行数',
    `pass_count`    INT           DEFAULT NULL COMMENT '校验通过数',
    `fail_count`    INT           DEFAULT NULL COMMENT '校验失败数',
    `chk_rslt`      VARCHAR(1)    DEFAULT NULL COMMENT '批次校验结果：0=未校验 / 1=全部通过 / 2=存在失败',
    `chk_dscr`      VARCHAR(2000) DEFAULT NULL COMMENT '批次校验说明',
    `save_rslt`     VARCHAR(1)    DEFAULT NULL COMMENT '保存结果：0=未保存 / 1=成功 / 2=失败 / 3=已取消',
    `save_dscr`     VARCHAR(500)  DEFAULT NULL COMMENT '保存说明',
    `imp_time`      DATETIME      DEFAULT NULL COMMENT '导入时间',
    `opter_id`      VARCHAR(32)   DEFAULT NULL COMMENT '经办人 ID',
    `opter_name`    VARCHAR(64)   DEFAULT NULL COMMENT '经办人名称',
    `result_json`   MEDIUMTEXT    DEFAULT NULL COMMENT '校验/提交结果扩展 JSON',
    `fld001`        VARCHAR(200)  DEFAULT NULL COMMENT '字段001',
    `fld002`        VARCHAR(200)  DEFAULT NULL COMMENT '字段002',
    `fld003`        VARCHAR(200)  DEFAULT NULL COMMENT '字段003',
    `fld004`        VARCHAR(200)  DEFAULT NULL COMMENT '字段004',
    `fld005`        VARCHAR(200)  DEFAULT NULL COMMENT '字段005',
    `fld006`        VARCHAR(200)  DEFAULT NULL COMMENT '字段006',
    `fld007`        VARCHAR(200)  DEFAULT NULL COMMENT '字段007',
    `fld008`        VARCHAR(200)  DEFAULT NULL COMMENT '字段008',
    `fld009`        VARCHAR(200)  DEFAULT NULL COMMENT '字段009',
    `fld010`        VARCHAR(200)  DEFAULT NULL COMMENT '字段010',
    `fld011`        TEXT          DEFAULT NULL COMMENT '字段011',
    `fld012`        TEXT          DEFAULT NULL COMMENT '字段012',
    `fld013`        TEXT          DEFAULT NULL COMMENT '字段013',
    `fld014`        TEXT          DEFAULT NULL COMMENT '字段014',
    `fld015`        TEXT          DEFAULT NULL COMMENT '字段015',
    `fld016`        TEXT          DEFAULT NULL COMMENT '字段016',
    `fld017`        TEXT          DEFAULT NULL COMMENT '字段017',
    `fld018`        TEXT          DEFAULT NULL COMMENT '字段018',
    `fld019`        TEXT          DEFAULT NULL COMMENT '字段019',
    `fld020`        TEXT          DEFAULT NULL COMMENT '字段020',
    `is_deleted`    TINYINT(1)    DEFAULT NULL COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`     DATETIME      DEFAULT NULL COMMENT '创建时间',
    `updt_time`     DATETIME      DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '通用导入临时主表';

-- ----------------------------------------------------------------------------
-- 2. 通用导入临时明细表
-- 通用导入临时明细表（fld001~fld030 通用槽）
-- ----------------------------------------------------------------------------
CREATE TABLE `sys_imp_tmp_detl`
(
    `id`          BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `imp_detl_id` VARCHAR(32)  DEFAULT NULL COMMENT '导入明细号',
    `imp_id`      VARCHAR(32)  DEFAULT NULL COMMENT '导入批次号',
    `row_no`      INT          DEFAULT NULL COMMENT 'Excel 行号',
    `chk_rslt`    VARCHAR(1)   DEFAULT NULL COMMENT '校验结果：0=待校验 / 1=通过 / 2=失败 / 3=预检失败',
    `chk_dscr`    VARCHAR(2000) DEFAULT NULL COMMENT '校验说明',
    `save_rslt`   VARCHAR(1)   DEFAULT NULL COMMENT '保存结果：0=未保存 / 1=成功 / 2=失败 / 3=跳过',
    `save_dscr`   VARCHAR(500) DEFAULT NULL COMMENT '保存说明',
    `imp_time`    DATETIME     DEFAULT NULL COMMENT '导入时间',
    `opter_id`    VARCHAR(32)  DEFAULT NULL COMMENT '经办人 ID',
    `ref_id`      BIGINT       DEFAULT NULL COMMENT '提交后关联业务单 ID',
    `fld001`      VARCHAR(200) DEFAULT NULL COMMENT '字段001',
    `fld002`      VARCHAR(200) DEFAULT NULL COMMENT '字段002',
    `fld003`      VARCHAR(200) DEFAULT NULL COMMENT '字段003',
    `fld004`      VARCHAR(200) DEFAULT NULL COMMENT '字段004',
    `fld005`      VARCHAR(200) DEFAULT NULL COMMENT '字段005',
    `fld006`      VARCHAR(200) DEFAULT NULL COMMENT '字段006',
    `fld007`      VARCHAR(200) DEFAULT NULL COMMENT '字段007',
    `fld008`      VARCHAR(200) DEFAULT NULL COMMENT '字段008',
    `fld009`      VARCHAR(200) DEFAULT NULL COMMENT '字段009',
    `fld010`      VARCHAR(200) DEFAULT NULL COMMENT '字段010',
    `fld011`      TEXT         DEFAULT NULL COMMENT '字段011',
    `fld012`      TEXT         DEFAULT NULL COMMENT '字段012',
    `fld013`      TEXT         DEFAULT NULL COMMENT '字段013',
    `fld014`      TEXT         DEFAULT NULL COMMENT '字段014',
    `fld015`      TEXT         DEFAULT NULL COMMENT '字段015',
    `fld016`      TEXT         DEFAULT NULL COMMENT '字段016',
    `fld017`      TEXT         DEFAULT NULL COMMENT '字段017',
    `fld018`      TEXT         DEFAULT NULL COMMENT '字段018',
    `fld019`      TEXT         DEFAULT NULL COMMENT '字段019',
    `fld020`      TEXT         DEFAULT NULL COMMENT '字段020',
    `fld021`      TEXT         DEFAULT NULL COMMENT '字段021',
    `fld022`      TEXT         DEFAULT NULL COMMENT '字段022',
    `fld023`      TEXT         DEFAULT NULL COMMENT '字段023',
    `fld024`      TEXT         DEFAULT NULL COMMENT '字段024',
    `fld025`      TEXT         DEFAULT NULL COMMENT '字段025',
    `fld026`      TEXT         DEFAULT NULL COMMENT '字段026',
    `fld027`      TEXT         DEFAULT NULL COMMENT '字段027',
    `fld028`      TEXT         DEFAULT NULL COMMENT '字段028',
    `fld029`      TEXT         DEFAULT NULL COMMENT '字段029',
    `fld030`      TEXT         DEFAULT NULL COMMENT '字段030',
    `is_deleted`  TINYINT(1)   DEFAULT NULL COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`   DATETIME     DEFAULT NULL COMMENT '创建时间',
    `updt_time`   DATETIME     DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '通用导入临时明细表';

-- ----------------------------------------------------------------------------
-- 3. 通用导入校验结果明细表
-- 每行保存实际调整项，批次摘要记录当前校验版本及主键查询范围
-- ----------------------------------------------------------------------------
CREATE TABLE sys_imp_tmp_chk_detl
(
    id               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    imp_tmp_id       BIGINT       DEFAULT NULL COMMENT '导入批次主键',
    check_version    VARCHAR(17)   DEFAULT NULL COMMENT '校验版本，格式 yyyyMMddHHmmssSSS',
    source_item_id   BIGINT       DEFAULT NULL COMMENT '原始导入明细主键',
    source_row_no    INT          DEFAULT NULL COMMENT '来源 Excel 行号',
    adjust_group_key VARCHAR(300) DEFAULT NULL COMMENT '调整组标识',
    sort_no          INT          DEFAULT NULL COMMENT '校验结果展示顺序',
    object_code      VARCHAR(100) DEFAULT NULL COMMENT '实际调整对象代码',
    object_name      VARCHAR(300) DEFAULT NULL COMMENT '实际调整对象名称',
    target_pool_id   BIGINT       DEFAULT NULL COMMENT '目标投资池主键',
    adjust_mode      VARCHAR(16)  DEFAULT NULL COMMENT '调整方向，沿用各业务校验结果代码',
    item_tag         VARCHAR(32)  DEFAULT NULL COMMENT '调整项标签：manual=手工 / linkage=联动 / mutex=互斥 / related=关联 / clear=清空',
    can_adjust       TINYINT(1)   DEFAULT NULL COMMENT '是否可调整：0=否 / 1=是',
    flow_primary     TINYINT(1)   DEFAULT NULL COMMENT '是否为需要确认流程的主项：0=否 / 1=是',
    flow_pending     TINYINT(1)   DEFAULT NULL COMMENT '是否待选流程：0=否 / 1=是',
    chk_dscr         VARCHAR(2000) DEFAULT NULL COMMENT '校验说明摘要',
    snapshot_json    MEDIUMTEXT   DEFAULT NULL COMMENT '单项服务端校验快照',
    memo             VARCHAR(500) DEFAULT NULL COMMENT '备注',
    crte_time        DATETIME     DEFAULT NULL COMMENT '创建时间',
    updt_time        DATETIME     DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '通用导入校验结果明细表';
