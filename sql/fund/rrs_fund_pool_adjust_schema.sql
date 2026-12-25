-- ============================================================
-- znty-rrs 基金调库运行表建表脚本
-- MySQL version: 8.0.33
-- 说明：
--   1. 本脚本维护基金调库日志、审批步骤、当前池状态和基金调库信息快照
--   2. 基金调库复用通用投资池与流程定义，不复用债券调库运行表
--   3. 仅单笔基金调库提交时写入 ip_adjust_fund_snapshot（批量及 Excel 导入不写快照）
--   4. 仅保留主键 PRIMARY KEY，不建物理外键与二级索引
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs`
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 删除旧表（若存在）
-- ----------------------------------------------------------------------------
-- 重建日志前仅移除基金日志的附件关联，保留报告库与其他资产附件
DELETE FROM `sys_attachment` WHERE `table_name` = 'ip_adjust_log_fund';
-- 删除基金调库信息快照表
DROP TABLE IF EXISTS `ip_adjust_fund_snapshot`;
-- 删除基金调库审批步骤记录表
DROP TABLE IF EXISTS `ip_adjust_step_fund`;
-- 删除基金当前池状态表
DROP TABLE IF EXISTS `ip_pool_status_fund`;
-- 删除基金调库记录表
DROP TABLE IF EXISTS `ip_adjust_log_fund`;

-- ----------------------------------------------------------------------------
-- 1. 基金调库记录表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_adjust_log_fund`
(
    `id`                  BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `fund_code`           VARCHAR(100)  DEFAULT NULL COMMENT '基金代码，关联 rrs_fundinfo.fund_code',
    `fund_name`           VARCHAR(300)  DEFAULT NULL COMMENT '基金全称',
    `fund_short_name`     VARCHAR(100)  DEFAULT NULL COMMENT '基金简称',
    `security_type`       VARCHAR(64)   DEFAULT NULL COMMENT '证券类型编码，关联 dict_security_type.security_type',
    `fund_score`          DECIMAL(10, 4) DEFAULT NULL COMMENT '基金评分',
    `fund_investment_type` VARCHAR(32)  DEFAULT NULL COMMENT '基金投资类型：stock=股票型 / equity_hybrid=偏股混合型 / money_market=货币型 / bond_hybrid=偏债混合型 / other=其余类型',
    `need_risk_leader_approval` TINYINT(1) DEFAULT NULL COMMENT '是否需要风管领导审批：0=否 / 1=是',
    `adjust_type`         VARCHAR(32)   DEFAULT NULL COMMENT '调整类型常见取值：手工调整=人工选择 / 联动调整=关联池联动 / 互斥调整=互斥池调整 / 关联调整=关联池调整 / 自动调整=系统触发 / Excel导入=文件导入 / 清空目标池=清空目标池 / 手动批量调整=人工批量发起',
    `adjust_mode`         VARCHAR(8)    DEFAULT NULL COMMENT '调整模式：调入=进入目标池 / 调出=退出目标池',
    `adjust_batch_no`     VARCHAR(64)   DEFAULT NULL COMMENT '基金调库批次号，使用 FUND 前缀，同一组调库记录共用，业务保证有值，不为 NULL 或空字符串',
    `target_pool_id`      BIGINT        DEFAULT NULL COMMENT '目标投资池 ID，关联 ip_investment_pool.id',
    `target_pool_name`    VARCHAR(128)  DEFAULT NULL COMMENT '目标投资池名称',
    `pool_type`           VARCHAR(64)   DEFAULT NULL COMMENT '投资池类型快照（业务域可扩展）：credit_bond=信用债 / offshore_bond=境外债 / convertible_bond=转债 / bond_product=债券产品 / special_account=专户 / stock=股票 / stock_product=股票产品 / fund=基金 / forbidden=禁止库 / observe=观察池 / blacklist=黑名单 / restricted=限制名单 / whitelist=白名单 / crmw=CRMW库 / other=其他',
    `flow_id`             BIGINT        DEFAULT NULL COMMENT '流程定义 ID 快照',
    `flow_key`            VARCHAR(128)  DEFAULT NULL COMMENT '流程 Key 快照',
    `flow_type`           VARCHAR(32)   DEFAULT NULL COMMENT '流程类型快照：normalInbound=一般调入 / normalOutbound=一般调出 / batchInbound=批量调入 / batchOutbound=批量调出',
    `audit_status`        VARCHAR(4)    DEFAULT NULL COMMENT '审核状态：-1=无效调整 / 00=流程中（待审批/审批中） / 11=驳回待修改 / 20=审批通过 / 21=审批驳回 / 32=O32自动审批（预留） / 99=发起人已撤回',
    `adjuster_id`         VARCHAR(32)   DEFAULT NULL COMMENT '调整人 ID',
    `adjuster_name`       VARCHAR(64)   DEFAULT NULL COMMENT '调整人名称',
    `adjust_reason`       VARCHAR(1000) DEFAULT NULL COMMENT '调整原因',
    `adjust_advice`       VARCHAR(1000) DEFAULT NULL COMMENT '调整意见',
    `submit_time`         DATETIME      DEFAULT NULL COMMENT '提交时间',
    `audit_time`          DATETIME      DEFAULT NULL COMMENT '审核时间（最近一次审批处理时间：创建待审批时为空；直通/临时代码转正/中间通过/驳回/终审通过时写入；发起人重新提交或撤回时保持不变）',
    `entry_time`          DATETIME      DEFAULT NULL COMMENT '出入池时间（仅审批通过且实际执行入池或出池时写入；其余状态为空）',
    `is_deleted`          TINYINT(1)    DEFAULT NULL COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`           DATETIME      DEFAULT NULL COMMENT '创建时间',
    `updt_time`           DATETIME      DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '基金调库记录表';

-- ----------------------------------------------------------------------------
-- 2. 基金当前池状态表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_status_fund`
(
    `id`                  BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `fund_code`           VARCHAR(100)  DEFAULT NULL COMMENT '基金代码，关联 rrs_fundinfo.fund_code',
    `fund_name`           VARCHAR(300)  DEFAULT NULL COMMENT '基金全称',
    `fund_short_name`     VARCHAR(100)  DEFAULT NULL COMMENT '基金简称',
    `security_type`       VARCHAR(64)   DEFAULT NULL COMMENT '证券类型编码，关联 dict_security_type.security_type',
    `fund_score`          DECIMAL(10, 4) DEFAULT NULL COMMENT '基金评分',
    `fund_investment_type` VARCHAR(32)  DEFAULT NULL COMMENT '基金投资类型：stock=股票型 / equity_hybrid=偏股混合型 / money_market=货币型 / bond_hybrid=偏债混合型 / other=其余类型',
    `need_risk_leader_approval` TINYINT(1) DEFAULT NULL COMMENT '是否需要风管领导审批：0=否 / 1=是',
    `adjust_type`         VARCHAR(32)   DEFAULT NULL COMMENT '调整类型常见取值：手工调整=人工选择 / 联动调整=关联池联动 / 互斥调整=互斥池调整 / 关联调整=关联池调整 / 自动调整=系统触发 / Excel导入=文件导入 / 清空目标池=清空目标池 / 手动批量调整=人工批量发起',
    `adjust_mode`         VARCHAR(8)    DEFAULT NULL COMMENT '调整模式：调入=进入目标池 / 调出=退出目标池',
    `adjust_batch_no`     VARCHAR(64)   DEFAULT NULL COMMENT '基金调库批次号，使用 FUND 前缀，同一组调库记录共用',
    `adjust_log_id`       BIGINT        DEFAULT NULL COMMENT '来源基金调库日志 ID，逻辑关联 ip_adjust_log_fund.id',
    `target_pool_id`      BIGINT        DEFAULT NULL COMMENT '目标投资池 ID，关联 ip_investment_pool.id',
    `target_pool_name`    VARCHAR(128)  DEFAULT NULL COMMENT '目标投资池名称',
    `pool_type`           VARCHAR(64)   DEFAULT NULL COMMENT '投资池类型快照（业务域可扩展）：credit_bond=信用债 / offshore_bond=境外债 / convertible_bond=转债 / bond_product=债券产品 / special_account=专户 / stock=股票 / stock_product=股票产品 / fund=基金 / forbidden=禁止库 / observe=观察池 / blacklist=黑名单 / restricted=限制名单 / whitelist=白名单 / crmw=CRMW库 / other=其他',
    `flow_id`             BIGINT        DEFAULT NULL COMMENT '流程定义 ID 快照',
    `flow_key`            VARCHAR(128)  DEFAULT NULL COMMENT '流程 Key 快照',
    `flow_type`           VARCHAR(32)   DEFAULT NULL COMMENT '流程类型快照：normalInbound=一般调入 / normalOutbound=一般调出 / batchInbound=批量调入 / batchOutbound=批量调出',
    `audit_status`        VARCHAR(4)    DEFAULT NULL COMMENT '审核状态：20=审批通过',
    `adjuster_id`         VARCHAR(32)   DEFAULT NULL COMMENT '调整人 ID',
    `adjuster_name`       VARCHAR(64)   DEFAULT NULL COMMENT '调整人名称',
    `adjust_reason`       VARCHAR(1000) DEFAULT NULL COMMENT '调整原因',
    `adjust_advice`       VARCHAR(1000) DEFAULT NULL COMMENT '调整意见',
    `submit_time`         DATETIME      DEFAULT NULL COMMENT '提交时间',
    `audit_time`          DATETIME      DEFAULT NULL COMMENT '审核时间（生效审批通过时间：直通/临时代码转正/终审通过时写入）',
    `entry_time`          DATETIME      DEFAULT NULL COMMENT '入池时间',
    `is_deleted`          TINYINT(1)    DEFAULT NULL COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`           DATETIME      DEFAULT NULL COMMENT '创建时间',
    `updt_time`           DATETIME      DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '基金当前池状态表';

-- ----------------------------------------------------------------------------
-- 3. 基金调库审批步骤记录表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_adjust_step_fund`
(
    `id`                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `adjust_log_id`     BIGINT        DEFAULT NULL COMMENT '关联基金调库记录 ID，逻辑关联 ip_adjust_log_fund.id',
    `adjust_batch_no`   VARCHAR(64)   DEFAULT NULL COMMENT '基金调库批次号，使用 FUND 前缀，同一组调库记录共用',
    `flow_node_id`      BIGINT        DEFAULT NULL COMMENT '关联流程节点 ID',
    `node_code`         VARCHAR(32)   DEFAULT NULL COMMENT '节点业务标识',
    `node_label`        VARCHAR(128)  DEFAULT NULL COMMENT '节点显示名称',
    `node_type`         VARCHAR(32)   DEFAULT NULL COMMENT '节点类型：start=开始 / approval=审批 / auto=自动处理 / end=结束 / notify=通知 / condition=条件',
    `approval_strategy` VARCHAR(16)   DEFAULT NULL COMMENT '审批策略：preempt=抢占审批 / all=会签 / initiator=发起人 / o32=O32自动审批 / auto=系统自动审批',
    `sort_order`        INT           DEFAULT NULL COMMENT '排序序号',
    `step_status`       VARCHAR(16)   DEFAULT NULL COMMENT '步骤处理状态：pending=待处理 / approve=通过 / reject=驳回 / submit=提交 / auto_process=自动处理 / canceled=已撤回',
    `handler_id`        VARCHAR(32)   DEFAULT NULL COMMENT '处理人 ID',
    `handler_name`      VARCHAR(64)   DEFAULT NULL COMMENT '处理人名称',
    `process_action`    VARCHAR(16)   DEFAULT NULL COMMENT '处理动作：submit=提交 / resubmit=重新提交 / approve=通过 / reject=驳回 / auto_process=自动处理 / skipped=被跳过',
    `process_comment`   VARCHAR(1000) DEFAULT NULL COMMENT '处理意见',
    `start_time`        DATETIME      DEFAULT NULL COMMENT '步骤激活时间',
    `process_time`      DATETIME      DEFAULT NULL COMMENT '处理时间',
    `crte_time`         DATETIME      DEFAULT NULL COMMENT '创建时间',
    `updt_time`         DATETIME      DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '基金调库审批步骤记录表';

-- ----------------------------------------------------------------------------
-- 4. 基金调库信息快照表（单笔基金调库提交时冻结基金基础信息）
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_adjust_fund_snapshot`
(
    `id`                         BIGINT         NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `adjust_log_id`              BIGINT         DEFAULT NULL COMMENT '关联基金调库日志 ID，逻辑关联 ip_adjust_log_fund.id',
    `submitter_id`               VARCHAR(32)    DEFAULT NULL COMMENT '提交人 ID',
    `submit_time`                DATETIME       DEFAULT NULL COMMENT '本条快照提交时间',
    `fund_code`                  VARCHAR(100)   DEFAULT NULL COMMENT '基金代码',
    `fund_name`                  VARCHAR(300)   DEFAULT NULL COMMENT '基金全称',
    `fund_short_name`            VARCHAR(100)   DEFAULT NULL COMMENT '基金简称',
    `security_type`              VARCHAR(64)    DEFAULT NULL COMMENT '证券类型编码，关联 dict_security_type.security_type',
    `security_status`            VARCHAR(1)     DEFAULT NULL COMMENT '基金状态：L=存续或上市中 / N=待成立或待上市 / D=终止或退市 / U=未知',
    `market_code`                VARCHAR(32)    DEFAULT NULL COMMENT '交易市场编码',
    `currency_code`              VARCHAR(10)    DEFAULT NULL COMMENT '币种编码',
    `establishment_date`         DATE           DEFAULT NULL COMMENT '基金成立日期',
    `list_date`                  DATE           DEFAULT NULL COMMENT '上市日期',
    `delist_date`                DATE           DEFAULT NULL COMMENT '退市或终止日期',
    `fund_company_code`          VARCHAR(100)   DEFAULT NULL COMMENT '基金管理公司代码',
    `fund_company_name`          VARCHAR(300)   DEFAULT NULL COMMENT '基金管理公司名称',
    `is_h`                       TINYINT(1)     DEFAULT NULL COMMENT '是否为港股标的：0=否 / 1=是',
    `is_hksc`                    TINYINT(1)     DEFAULT NULL COMMENT '是否属于港股通标的：0=否 / 1=是',
    `latest_nav`                 DECIMAL(20, 6) DEFAULT NULL COMMENT '最新单位净值',
    `fund_manager_names`         VARCHAR(1000)  DEFAULT NULL COMMENT '基金经理姓名，多个使用英文逗号分隔',
    `fund_administrator`         VARCHAR(300)   DEFAULT NULL COMMENT '基金管理人',
    `fund_custodian`             VARCHAR(300)   DEFAULT NULL COMMENT '基金托管人',
    `accumulated_nav`            DECIMAL(20, 6) DEFAULT NULL COMMENT '累计净值',
    `investment_style`           VARCHAR(100)   DEFAULT NULL COMMENT '投资风格',
    `trade_price`                DECIMAL(20, 6) DEFAULT NULL COMMENT '最新交易价格',
    `issue_scale`                DECIMAL(20, 4) DEFAULT NULL COMMENT '发行规模(亿元)',
    `issue_term`                 VARCHAR(100)   DEFAULT NULL COMMENT '发行期限',
    `daily_ten_thousand_income`  DECIMAL(20, 6) DEFAULT NULL COMMENT '日万份收益',
    `seven_day_annualized_yield` DECIMAL(10, 6) DEFAULT NULL COMMENT '7日年化收益率(%)',
    `latest_scale`               DECIMAL(20, 4) DEFAULT NULL COMMENT '最新规模(亿元)',
    `previous_close_price`       DECIMAL(20, 6) DEFAULT NULL COMMENT '昨收盘价',
    `premium_discount_rate`      DECIMAL(10, 6) DEFAULT NULL COMMENT '折溢价率(%)',
    `data_date`                  DATE           DEFAULT NULL COMMENT '最新净值、行情和规模对应的业务日期',
    `is_deleted`                 TINYINT(1)     DEFAULT NULL COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`                  DATETIME       DEFAULT NULL COMMENT '创建时间',
    `updt_time`                  DATETIME       DEFAULT NULL COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '基金调库信息快照表';
