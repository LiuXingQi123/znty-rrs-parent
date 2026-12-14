-- ============================================================
-- znty-rrs 携宁老系统投资池表 - 建库建表脚本
-- MySQL version: 8.0.33
-- 说明：
--   1. 与携宁老系统（SIRM）投资池表保持字段一致（全小写命名，56 个字段）
--   2. 主键为 objid，其余字段均为可空（removetag 默认 '0'）
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs`
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 删除旧表（若存在）
-- ----------------------------------------------------------------------------
-- 删除携宁老系统投资池表
DROP TABLE IF EXISTS `ip_poolinfo`;

-- ----------------------------------------------------------------------------
-- 1. 携宁老系统投资池表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_poolinfo` (
    `objid`                  BIGINT        NOT NULL     COMMENT '实体主键',
    `name`                   VARCHAR(50)   DEFAULT NULL COMMENT '投资池名称',
    `type`                   BIGINT        DEFAULT NULL COMMENT '投资池类型：0=债券 / 1=股票 / 2=基金',
    `description`            VARCHAR(200)  DEFAULT NULL COMMENT '投资池描述',
    `parentid`               BIGINT        DEFAULT NULL COMMENT '父节点 ID，顶级节点为 -1',
    `seqkey`                 VARCHAR(200)  DEFAULT NULL COMMENT '排序 KEY（如 0001）',
    `wfmodein`               BIGINT        DEFAULT NULL COMMENT '调入时套用的工作流模板 ID',
    `wfmodeout`              BIGINT        DEFAULT NULL COMMENT '调出时套用的工作流模板 ID',
    `createuser`             BIGINT        DEFAULT NULL COMMENT '创建人',
    `maxcount`               BIGINT        DEFAULT NULL COMMENT '最大上限，-1 表示无限制',
    `rschdocmode`            BIGINT        DEFAULT NULL COMMENT '调入该池时对研究报告限制',
    `rschdocoutmode`         BIGINT        DEFAULT NULL COMMENT '调出该池时对研究报告限制',
    `limitedassign`          BIGINT        DEFAULT NULL COMMENT '调入限制分管模式',
    `doctypeid`              BIGINT        DEFAULT NULL COMMENT '该池对应的研究报告类型 ID',
    `exportpath`             VARCHAR(200)  DEFAULT NULL COMMENT '导出 Excel 路径',
    `relatedtrade`           BIGINT        DEFAULT NULL COMMENT '对调入该池的投资产品是否做关联交易控制',
    `stockrate`              BIGINT        DEFAULT NULL COMMENT '用于 KM 系统，投资组合额度上限',
    `stockamount`            BIGINT        DEFAULT NULL COMMENT '用于 KM 系统，投资组合数量上限',
    `printurl`               VARCHAR(500)  DEFAULT NULL COMMENT '打印模板 URL',
    `limitedassignout`       BIGINT        DEFAULT NULL COMMENT '调出限制分管模式',
    `tempassignmode`         BIGINT        DEFAULT NULL COMMENT '设置临时分管模式',
    `stockrateglobal`        BIGINT        DEFAULT NULL COMMENT '用于 KM 系统，投资组合全局额度上限',
    `calculateprofit`        BIGINT        DEFAULT NULL COMMENT '用于 KM 系统，该投资池是否需要计算收益',
    `poolgroupid`            BIGINT        DEFAULT NULL COMMENT '投资池分组 ID',
    `frozenperiodin`         BIGINT        DEFAULT NULL COMMENT '调入冻结期',
    `industrycode`           VARCHAR(20)   DEFAULT NULL COMMENT '行业池对应的行业代码',
    `securityscore`          DOUBLE        DEFAULT NULL COMMENT '最低证券得分',
    `expiredate`             BIGINT        DEFAULT NULL COMMENT '调入有效期',
    `listexpiredate`         BIGINT        DEFAULT NULL COMMENT 'ListExpireDate',
    `forecastlimit`          BIGINT        DEFAULT NULL COMMENT '预测限制',
    `lockflag`               BIGINT        DEFAULT NULL COMMENT '锁定状态：0=未锁定 / 1=已锁定',
    `industryexponent`       BIGINT        DEFAULT NULL COMMENT '是否是行业指数池',
    `opendayadjust`          BIGINT        DEFAULT NULL COMMENT '是否只有开放日可调整',
    `batchwfmodein`          BIGINT        DEFAULT NULL COMMENT '批量调入时套用的工作流模板 ID',
    `batchwfmodeout`         BIGINT        DEFAULT NULL COMMENT '批量调出时套用的工作流模板 ID',
    `ismanage`               BIGINT        DEFAULT NULL COMMENT '是否是当前分管人分管的股票',
    `gradeastrict`           VARCHAR(200)  DEFAULT NULL COMMENT '股票入池是否做评级限制',
    `createtimestamp`        DATETIME      DEFAULT NULL COMMENT '创建时间戳',
    `updatetimestamp`        DATETIME      DEFAULT NULL COMMENT '更新时间戳',
    `version`                BIGINT        DEFAULT NULL COMMENT '乐观锁版本号',
    `entityname`             VARCHAR(24)   DEFAULT NULL COMMENT '实体名称',
    `poolorder`              BIGINT        DEFAULT NULL COMMENT '投资池排序',
    `sqlseq`                 VARCHAR(1000) DEFAULT NULL COMMENT 'SQL 排序序列',
    `sqlkey`                 VARCHAR(1000) DEFAULT NULL COMMENT 'SQL 键值',
    `reportcolumnids`        VARCHAR(500)  DEFAULT NULL COMMENT '报表列 ID 集合',
    `pffundforecastlimit`    BIGINT        DEFAULT NULL COMMENT '公募基金预测限制',
    `removetag`              CHAR(1)       DEFAULT '0'  COMMENT '删除标志：0=正常 / 1=已删除',
    `wfreportin`             BIGINT        DEFAULT NULL COMMENT '调入工作流报告配置',
    `wfreportout`            BIGINT        DEFAULT NULL COMMENT '调出工作流报告配置',
    `poollevel`              BIGINT        DEFAULT NULL COMMENT '投资池层级：1=一级目录 / 2=子级池',
    `fundratelimit`          VARCHAR(100)  DEFAULT NULL COMMENT '基金评分限制',
    `hspoolname`             VARCHAR(100)  DEFAULT NULL COMMENT '恒生池名称',
    `easymodein`             BIGINT        DEFAULT NULL COMMENT '简易调入工作流模板 ID',
    `easymodeout`            BIGINT        DEFAULT NULL COMMENT '简易调出工作流模板 ID',
    `normremindlimitpoolids` VARCHAR(50)   DEFAULT NULL COMMENT '常规提醒限制池 ID 集合',
    `bondpoolorder`          BIGINT        DEFAULT NULL COMMENT '债券池排序',
    PRIMARY KEY (`objid`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '携宁老系统投资池表';

-- ----------------------------------------------------------------------------
-- 2. 携宁老系统(ip_poolinfo) 与 RRS 新系统(ip_investment_pool) 投资池对比 SQL（MySQL 8.0）
-- 说明：
--   1. 使用 WITH RECURSIVE 递归拼接投资池全称（父级名称/子级名称，支持多级目录）
--   2. 仅统计两表未删除记录（ip_poolinfo.removetag <> '1'；ip_investment_pool.is_deleted = 0）
--   3. 输出三类差异：
--      - 仅携宁表有：ip_poolinfo 存在但 ip_investment_pool 不存在
--      - 仅新系统表有：ip_investment_pool 存在但 ip_poolinfo 不存在
--      - 恒生池名称不一致：两表投资池全称一致，但 hspoolname 与 hs_pool_name 不一致（空串按 NULL 处理）
-- ----------------------------------------------------------------------------
WITH RECURSIVE
    old_pool_tree AS (
        SELECT
            t.objid,
            t.parentid,
            TRIM(t.name) AS pool_name,
            CAST(TRIM(t.name) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(t.hspoolname), '') AS hs_pool_name
        FROM `ip_poolinfo` t
        WHERE COALESCE(t.removetag, '0') <> '1'
          AND (t.parentid IS NULL OR t.parentid <= 0)
        UNION ALL
        SELECT
            c.objid,
            c.parentid,
            TRIM(c.name) AS pool_name,
            CAST(CONCAT(p.full_pool_name, '/', TRIM(c.name)) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(c.hspoolname), '') AS hs_pool_name
        FROM `ip_poolinfo` c
        INNER JOIN old_pool_tree p
            ON c.parentid = p.objid
        WHERE COALESCE(c.removetag, '0') <> '1'
    ),
    new_pool_tree AS (
        SELECT
            t.id,
            t.parent_id,
            TRIM(t.pool_name) AS pool_name,
            CAST(TRIM(t.pool_name) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(t.hs_pool_name), '') AS hs_pool_name
        FROM `ip_investment_pool` t
        WHERE COALESCE(t.is_deleted, 0) = 0
          AND (t.parent_id IS NULL OR t.parent_id <= 0)
        UNION ALL
        SELECT
            c.id,
            c.parent_id,
            TRIM(c.pool_name) AS pool_name,
            CAST(CONCAT(p.full_pool_name, '/', TRIM(c.pool_name)) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(c.hs_pool_name), '') AS hs_pool_name
        FROM `ip_investment_pool` c
        INNER JOIN new_pool_tree p
            ON c.parent_id = p.id
        WHERE COALESCE(c.is_deleted, 0) = 0
    )
SELECT
    CASE
        WHEN n.id IS NULL THEN '仅携宁表(ip_poolinfo)有'
        ELSE '恒生池名称不一致'
    END AS diff_type,
    o.full_pool_name,
    o.objid AS old_objid,
    o.pool_name AS old_pool_name,
    o.hs_pool_name AS old_hs_pool_name,
    n.id AS new_id,
    n.pool_name AS new_pool_name,
    n.hs_pool_name AS new_hs_pool_name
FROM old_pool_tree o
LEFT JOIN new_pool_tree n
    ON o.full_pool_name = n.full_pool_name
WHERE n.id IS NULL
   OR COALESCE(o.hs_pool_name, '') <> COALESCE(n.hs_pool_name, '')
UNION ALL
SELECT
    '仅新系统表(ip_investment_pool)有' AS diff_type,
    n.full_pool_name,
    NULL AS old_objid,
    NULL AS old_pool_name,
    NULL AS old_hs_pool_name,
    n.id AS new_id,
    n.pool_name AS new_pool_name,
    n.hs_pool_name AS new_hs_pool_name
FROM new_pool_tree n
LEFT JOIN old_pool_tree o
    ON n.full_pool_name = o.full_pool_name
WHERE o.objid IS NULL
ORDER BY diff_type, full_pool_name;

-- ----------------------------------------------------------------------------
-- 3. 携宁老系统(ip_poolinfo) 全量数据转换写入 RRS 新系统(ip_investment_pool) SQL（MySQL 8.0）
-- 说明：
--   1. 直接沿用 ip_poolinfo.objid 作为 ip_investment_pool.id，保证父子层级 parent_id 关系不变
--   2. 如需全量覆盖目标表，执行前请手动确认并先执行：TRUNCATE TABLE `ip_investment_pool`;
--   3. 若目标表已有同 id 数据，可改为 INSERT IGNORE INTO 或按需调整主键起始偏移量
--   4. 审批流程字段（*_flow_id）暂保留携宁原模板 ID（key/name 置 NULL），如需对接新流程定义可后续更新
-- ----------------------------------------------------------------------------
INSERT INTO `ip_investment_pool` (
    `id`, `parent_id`, `pool_code`, `pool_name`, `pool_type`, `pool_category`, `pool_level`, `market_codes`,
    `variety_codes`, `hs_pool_name`, `in_flow_id`, `in_flow_key`, `in_flow_name`, `out_flow_id`,
    `out_flow_key`, `out_flow_name`, `simple_in_flow_id`, `simple_in_flow_key`,
    `simple_in_flow_name`, `simple_out_flow_id`, `simple_out_flow_key`, `simple_out_flow_name`,
    `batch_in_flow_id`, `batch_in_flow_key`, `batch_in_flow_name`, `batch_out_flow_id`,
    `batch_out_flow_key`, `batch_out_flow_name`, `in_report_restriction`,
    `out_report_restriction`, `max_capacity`, `lock_flag`, `frozen_period_in`, `grade_astrict`,
    `industry_code`, `industry_exponent`, `fund_rate_limit`, `open_day_adjust`, `outer_sort`,
    `inner_sort`, `description`, `status`, `is_deleted`, `crte_time`, `updt_time`
)
WITH RECURSIVE pool_tree AS (
    SELECT
        t.objid,
        CAST(TRIM(t.name) AS CHAR(200)) AS root_name,
        COALESCE(t.poolorder, t.bondpoolorder, t.objid) AS root_sort,
        1 AS depth
    FROM `ip_poolinfo` t
    WHERE t.parentid IS NULL OR t.parentid <= 0
    UNION ALL
    SELECT
        c.objid,
        p.root_name,
        p.root_sort,
        p.depth + 1 AS depth
    FROM `ip_poolinfo` c
    INNER JOIN pool_tree p
        ON c.parentid = p.objid
)
SELECT
    p.objid AS id,
    CASE
        WHEN p.parentid IS NULL OR p.parentid <= 0 THEN NULL
        ELSE p.parentid
    END AS parent_id,
    CONCAT('sirm_pool_', p.objid) AS pool_code,
    TRIM(p.name) AS pool_name,
    CASE
        WHEN TRIM(p.name) LIKE '%禁止%' OR COALESCE(pt.root_name, '') LIKE '%禁止%' THEN 'forbidden'
        WHEN TRIM(p.name) LIKE '%黑名单%' OR COALESCE(pt.root_name, '') LIKE '%黑名单%' THEN 'blacklist'
        WHEN TRIM(p.name) LIKE '%重点观察%' OR TRIM(p.name) LIKE '%限制%' THEN 'restricted'
        WHEN TRIM(p.name) LIKE '%观察%' OR COALESCE(pt.root_name, '') LIKE '%观察%' THEN 'observe'
        WHEN TRIM(p.name) LIKE '%白名单%' OR COALESCE(pt.root_name, '') LIKE '%白名单%' THEN 'whitelist'
        WHEN UPPER(TRIM(p.name)) LIKE '%CRMW%' OR UPPER(COALESCE(pt.root_name, '')) LIKE '%CRMW%' THEN 'crmw'
        WHEN TRIM(p.name) LIKE '%境外债%' OR COALESCE(pt.root_name, '') LIKE '%境外债%' THEN 'offshore_bond'
        WHEN TRIM(p.name) LIKE '%转债%' OR COALESCE(pt.root_name, '') LIKE '%转债%' THEN 'convertible_bond'
        WHEN TRIM(p.name) LIKE '%专户%' OR COALESCE(pt.root_name, '') LIKE '%专户%' THEN 'special_account'
        WHEN TRIM(p.name) LIKE '%债券产品%' OR COALESCE(pt.root_name, '') LIKE '%债券产品%' THEN 'bond_product'
        WHEN TRIM(p.name) LIKE '%股票产品%' OR COALESCE(pt.root_name, '') LIKE '%股票产品%' THEN 'stock_product'
        WHEN p.type = 0 THEN 'credit_bond'
        WHEN p.type = 1 THEN 'stock'
        WHEN p.type = 2 THEN 'fund'
        ELSE 'other'
    END AS pool_type,
    CASE
        WHEN p.type = 1 THEN 'stock'
        WHEN p.type = 2 THEN 'fund'
        ELSE 'bond'
    END AS pool_category,
    COALESCE(p.poollevel, pt.depth, CASE WHEN p.parentid IS NULL OR p.parentid <= 0 THEN 1 ELSE 2 END) AS pool_level,
    CASE
        WHEN TRIM(p.name) LIKE '%境外债%' OR COALESCE(pt.root_name, '') LIKE '%境外债%' THEN JSON_ARRAY('JWCW')
        WHEN UPPER(TRIM(p.name)) LIKE '%CRMW%' OR UPPER(COALESCE(pt.root_name, '')) LIKE '%CRMW%' THEN JSON_ARRAY('UNKNOWN', 'SSE', 'SZSE', 'NIB', 'OTC')
        WHEN p.type = 1 AND (TRIM(p.name) LIKE '%港股%' OR TRIM(p.name) LIKE '%H股%' OR COALESCE(pt.root_name, '') LIKE '%港股%' OR COALESCE(pt.root_name, '') LIKE '%H股%') THEN JSON_ARRAY('HKEX')
        WHEN p.type = 1 THEN JSON_ARRAY('SSE', 'SZSE')
        WHEN p.type = 2 THEN JSON_ARRAY('SSE', 'SZSE', 'OTC', 'HKEX')
        ELSE JSON_ARRAY('UNKNOWN', 'SSE', 'SZSE', 'NIB', 'COMPANY')
    END AS market_codes,
    CASE
        WHEN TRIM(p.name) LIKE '%境外债%' OR COALESCE(pt.root_name, '') LIKE '%境外债%' THEN JSON_ARRAY('bond')
        WHEN UPPER(TRIM(p.name)) LIKE '%CRMW%' OR UPPER(COALESCE(pt.root_name, '')) LIKE '%CRMW%' THEN JSON_ARRAY('bond')
        WHEN p.type = 0 THEN JSON_ARRAY('bond', 'company')
        WHEN p.type = 1 THEN JSON_ARRAY('stock')
        WHEN p.type = 2 THEN JSON_ARRAY('fund')
        ELSE JSON_ARRAY('unknown')
    END AS variety_codes,
    NULLIF(TRIM(p.hspoolname), '') AS hs_pool_name,
    p.wfmodein AS in_flow_id,
    NULL AS in_flow_key,
    NULL AS in_flow_name,
    p.wfmodeout AS out_flow_id,
    NULL AS out_flow_key,
    NULL AS out_flow_name,
    p.easymodein AS simple_in_flow_id,
    NULL AS simple_in_flow_key,
    NULL AS simple_in_flow_name,
    p.easymodeout AS simple_out_flow_id,
    NULL AS simple_out_flow_key,
    NULL AS simple_out_flow_name,
    p.batchwfmodein AS batch_in_flow_id,
    NULL AS batch_in_flow_key,
    NULL AS batch_in_flow_name,
    p.batchwfmodeout AS batch_out_flow_id,
    NULL AS batch_out_flow_key,
    NULL AS batch_out_flow_name,
    CASE p.rschdocmode
        WHEN 1 THEN 'any'
        WHEN 2 THEN 'internal'
        ELSE 'none'
    END AS in_report_restriction,
    CASE p.rschdocoutmode
        WHEN 1 THEN 'any'
        WHEN 2 THEN 'internal'
        ELSE 'none'
    END AS out_report_restriction,
    CASE
        WHEN p.maxcount IS NULL OR p.maxcount < 0 THEN NULL
        ELSE p.maxcount
    END AS max_capacity,
    CASE
        WHEN COALESCE(p.lockflag, 0) <> 0 THEN 1
        ELSE 0
    END AS lock_flag,
    p.frozenperiodin AS frozen_period_in,
    NULLIF(TRIM(p.gradeastrict), '') AS grade_astrict,
    NULLIF(TRIM(p.industrycode), '') AS industry_code,
    COALESCE(p.industryexponent, 0) AS industry_exponent,
    NULLIF(TRIM(p.fundratelimit), '') AS fund_rate_limit,
    CASE
        WHEN COALESCE(p.opendayadjust, 0) <> 0 THEN 1
        ELSE 0
    END AS open_day_adjust,
    COALESCE(pt.root_sort, p.poolorder, p.bondpoolorder, p.objid) AS outer_sort,
    COALESCE(p.poolorder, p.bondpoolorder, p.objid) AS inner_sort,
    NULLIF(TRIM(p.description), '') AS description,
    'enabled' AS status,
    CASE
        WHEN p.removetag = '1' THEN 1
        ELSE 0
    END AS is_deleted,
    COALESCE(p.createtimestamp, NOW()) AS crte_time,
    COALESCE(p.updatetimestamp, p.createtimestamp, NOW()) AS updt_time
FROM `ip_poolinfo` p
LEFT JOIN pool_tree pt
    ON pt.objid = p.objid
ORDER BY COALESCE(pt.depth, 99), p.objid;

-- ----------------------------------------------------------------------------
-- 4. 对齐两表同名投资池的恒生池名称（以 ip_poolinfo 为准更新 ip_investment_pool，MySQL 8.0）
-- 说明：
--   1. 按递归拼接的投资池全称（父级名称/子级名称）精确匹配两表未删除记录
--   2. 仅更新两边都有且恒生池名称不一致的记录（空串按 NULL 归一化）
--   3. 如不想用 ip_poolinfo 的 NULL 覆盖新表已有值，取消 WHERE 中 o.hs_pool_name IS NOT NULL 注释即可
-- ----------------------------------------------------------------------------
WITH RECURSIVE
    old_pool_tree AS (
        SELECT
            t.objid,
            CAST(TRIM(t.name) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(t.hspoolname), '') AS hs_pool_name
        FROM `ip_poolinfo` t
        WHERE COALESCE(t.removetag, '0') <> '1'
          AND (t.parentid IS NULL OR t.parentid <= 0)
        UNION ALL
        SELECT
            c.objid,
            CAST(CONCAT(p.full_pool_name, '/', TRIM(c.name)) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(c.hspoolname), '') AS hs_pool_name
        FROM `ip_poolinfo` c
        INNER JOIN old_pool_tree p
            ON c.parentid = p.objid
        WHERE COALESCE(c.removetag, '0') <> '1'
    ),
    new_pool_tree AS (
        SELECT
            t.id,
            CAST(TRIM(t.pool_name) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(t.hs_pool_name), '') AS hs_pool_name
        FROM `ip_investment_pool` t
        WHERE COALESCE(t.is_deleted, 0) = 0
          AND (t.parent_id IS NULL OR t.parent_id <= 0)
        UNION ALL
        SELECT
            c.id,
            CAST(CONCAT(p.full_pool_name, '/', TRIM(c.pool_name)) AS CHAR(1000)) AS full_pool_name,
            NULLIF(TRIM(c.hs_pool_name), '') AS hs_pool_name
        FROM `ip_investment_pool` c
        INNER JOIN new_pool_tree p
            ON c.parent_id = p.id
        WHERE COALESCE(c.is_deleted, 0) = 0
    )
UPDATE `ip_investment_pool` target
INNER JOIN new_pool_tree n
    ON target.id = n.id
INNER JOIN old_pool_tree o
    ON o.full_pool_name = n.full_pool_name
SET
    target.hs_pool_name = o.hs_pool_name,
    target.updt_time = NOW()
WHERE COALESCE(target.is_deleted, 0) = 0
  AND COALESCE(o.hs_pool_name, '') <> COALESCE(n.hs_pool_name, '')
  -- 如不想用老表 NULL 覆盖新表已有值，取消下一行注释：
  -- AND o.hs_pool_name IS NOT NULL
;
