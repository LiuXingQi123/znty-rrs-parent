-- ============================================================
-- znty-rrs 投资池初始化 - 建库建表脚本
-- MySQL version: 8.0.33
-- 说明：首次部署执行，创建数据库和全部投资池业务表结构
-- ============================================================

-- 1. 环境初始化

CREATE DATABASE IF NOT EXISTS `znty_rrs` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 删除旧表（若存在）
-- ----------------------------------------------------------------------------
-- 删除投资池权限配置表（操作审计）
DROP TABLE IF EXISTS `ip_pool_permission_evt`;
-- 删除投资池自动调入调出定时任务绑定表（操作审计）
DROP TABLE IF EXISTS `ip_pool_auto_rule_evt`;
-- 删除投资池关系配置表（操作审计）
DROP TABLE IF EXISTS `ip_pool_relation_evt`;
-- 删除投资池主表（操作审计）
DROP TABLE IF EXISTS `ip_investment_pool_evt`;
-- 删除投资池权限配置表
DROP TABLE IF EXISTS `ip_pool_permission`;
-- 删除投资池自动调入调出定时任务绑定表
DROP TABLE IF EXISTS `ip_pool_auto_rule`;
-- 删除投资池关系配置表
DROP TABLE IF EXISTS `ip_pool_relation`;
-- 删除投资池主表
DROP TABLE IF EXISTS `ip_investment_pool`;
-- 删除投资池开放日配置表（open_day_adjust=1 的池按此表 begin_date~end_date 区间校验调库日期）
DROP TABLE IF EXISTS `ip_pool_open_day`;

-- ----------------------------------------------------------------------------
-- 1. 投资池主表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_investment_pool` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `parent_id`             BIGINT       DEFAULT NULL            COMMENT '父级投资池 ID，顶级投资池为空',
    `pool_code`             VARCHAR(64)  DEFAULT NULL            COMMENT '投资池编码，用于系统内部识别，如：credit_bond_level_1',
    `pool_name`             VARCHAR(128) DEFAULT NULL            COMMENT '投资池名称，如：信用债大库、一级库',
    `pool_type`             VARCHAR(64)  DEFAULT NULL            COMMENT '投资池类型（业务域，可扩展）：credit_bond=信用债 / offshore_bond=境外债 / convertible_bond=转债 / bond_product=债券产品 / special_account=专户 / stock=股票 / stock_product=股票产品 / fund=基金 / forbidden=禁止库 / observe=观察池 / blacklist=黑名单 / restricted=限制名单 / whitelist=白名单 / crmw=CRMW库 / other=其他；硬逻辑：credit_bond/crmw/forbidden/blacklist/observe/restricted',
    `pool_category`         VARCHAR(32)  DEFAULT NULL            COMMENT '投资池大类（归属条线）：bond=债券 / stock=股票 / fund=基金；决定业务查询与调库选池归属，区别于 pool_type（业务规则）与 variety_codes（准入品种）',
    `pool_level`            INT          DEFAULT NULL            COMMENT '投资池层级：1=一级目录 / 2=子级池',
    `market_codes`          JSON         DEFAULT NULL            COMMENT '投资市场编码 JSON：SSE=上海证券交易所 / SZSE=深圳证券交易所 / NIB=银行间市场 / BSE=北京证券交易所 / COMPANY=主体 / OTC=场外市场 / QDII=其他QDII市场 / JWCW=JWCW市场 / UNKNOWN=未知 / OTHER=其他',
    `variety_codes`         JSON         DEFAULT NULL            COMMENT '投资品种编码 JSON 数组，元素取值 dict_security_type.category_type：bond=债券 / stock=股票 / fund=基金 / company=公司主体 / index=指数 / warrant=权证 / trust=信托 / private_wealth=私募理财 / unknown=未知；示例：["bond"]、["bond","stock"]',
    `hs_pool_name`          VARCHAR(128) DEFAULT NULL            COMMENT '恒生池名称',
    `in_flow_id`            BIGINT       DEFAULT NULL            COMMENT '标准调入审批流程 ID，空表示不需要审批',
    `in_flow_key`           VARCHAR(128) DEFAULT NULL            COMMENT '标准调入审批流程 Key 快照',
    `in_flow_name`          VARCHAR(128) DEFAULT NULL            COMMENT '标准调入审批流程名称快照',
    `out_flow_id`           BIGINT       DEFAULT NULL            COMMENT '标准调出审批流程 ID，空表示不需要审批',
    `out_flow_key`          VARCHAR(128) DEFAULT NULL            COMMENT '标准调出审批流程 Key 快照',
    `out_flow_name`         VARCHAR(128) DEFAULT NULL            COMMENT '标准调出审批流程名称快照',
    `simple_in_flow_id`     BIGINT       DEFAULT NULL            COMMENT '简易调入审批流程 ID，空表示不需要审批',
    `simple_in_flow_key`    VARCHAR(128) DEFAULT NULL            COMMENT '简易调入审批流程 Key 快照',
    `simple_in_flow_name`   VARCHAR(128) DEFAULT NULL            COMMENT '简易调入审批流程名称快照',
    `simple_out_flow_id`    BIGINT       DEFAULT NULL            COMMENT '简易调出审批流程 ID，空表示不需要审批',
    `simple_out_flow_key`   VARCHAR(128) DEFAULT NULL            COMMENT '简易调出审批流程 Key 快照',
    `simple_out_flow_name`  VARCHAR(128) DEFAULT NULL            COMMENT '简易调出审批流程名称快照',
    `batch_in_flow_id`      BIGINT       DEFAULT NULL            COMMENT '批量调入审批流程 ID，空表示不需要审批',
    `batch_in_flow_key`     VARCHAR(128) DEFAULT NULL            COMMENT '批量调入审批流程 Key 快照',
    `batch_in_flow_name`    VARCHAR(128) DEFAULT NULL            COMMENT '批量调入审批流程名称快照',
    `batch_out_flow_id`     BIGINT       DEFAULT NULL            COMMENT '批量调出审批流程 ID，空表示不需要审批',
    `batch_out_flow_key`    VARCHAR(128) DEFAULT NULL            COMMENT '批量调出审批流程 Key 快照',
    `batch_out_flow_name`   VARCHAR(128) DEFAULT NULL            COMMENT '批量调出审批流程名称快照',
    `in_report_restriction` VARCHAR(32)  DEFAULT NULL            COMMENT '调入研报限制：none=不限制研究报告 / any=任意一篇研究报告 / internal=必须是内部研究报告',
    `out_report_restriction` VARCHAR(32)  DEFAULT NULL            COMMENT '调出研报限制：none=不限制研究报告 / any=任意一篇研究报告 / internal=必须是内部研究报告',
    `in_material_restriction` VARCHAR(32) DEFAULT NULL            COMMENT '调入其他材料限制：none=不限制其他材料 / any=任意一份其他材料 / internal=必须是内部研究报告',
    `out_material_restriction` VARCHAR(32) DEFAULT NULL           COMMENT '调出其他材料限制：none=不限制其他材料 / any=任意一份其他材料 / internal=必须是内部研究报告',
    `max_capacity`          BIGINT       DEFAULT NULL            COMMENT '最大上限数量（已停用，保留字段，前端不再展示、后端不再校验）',
    `lock_flag`             TINYINT      DEFAULT NULL            COMMENT '池锁定标志：0=未锁定 / 1=已锁定（锁定后不可调入/调出），空视为未锁定',
    `frozen_period_in`      INT          DEFAULT NULL            COMMENT '调入冻结期天数：入池后N天内不可调出，空表示不限制',
    `grade_astrict`         VARCHAR(256) DEFAULT NULL            COMMENT '股票入池评级限制：允许的股票研究评级code列表（逗号分隔），空表示不限制',
    `industry_code`         VARCHAR(100) DEFAULT NULL            COMMENT '行业限制：证券行业须匹配此值（当前与 rrs_securityinfo.industry_name 名称比对；老项目用 industrycode 编码前缀层级匹配，当前项目暂用名称精确匹配），空表示不限制',
    `industry_exponent`     INT          DEFAULT NULL            COMMENT '行业指数模式：!=0 时跳过行业校验（行业指数池不强制匹配），空视为 0',
    `fund_rate_limit`       VARCHAR(100) DEFAULT NULL            COMMENT '基金评分限制表达式（如 3<=#rate<=8），#rate 占位基金评分；调入校验基金证券评分须满足，空表示不限制',
    `open_day_adjust`       TINYINT      DEFAULT NULL            COMMENT '开放日校验开关：1=启用（调库日期须在 ip_pool_open_day 开放区间内），空/0=不限制',
    `outer_sort`            INT          DEFAULT NULL            COMMENT '投资池外部排序，用于顶级投资池展示顺序',
    `inner_sort`            INT          DEFAULT NULL            COMMENT '投资池内部排序，用于子级池展示顺序',
    `description`           VARCHAR(1000) DEFAULT NULL           COMMENT '投资池描述',
    `status`                VARCHAR(16)  DEFAULT NULL            COMMENT '状态：enabled=启用 / disabled=停用',
    `is_deleted`            TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`             DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`             DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池主表';

-- ----------------------------------------------------------------------------
-- 2. 投资池关系配置表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_relation` (
    `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `pool_id`            BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `relation_type`      VARCHAR(32)  DEFAULT NULL            COMMENT '关系类型：source=来源池 / in_restrict=调入限制池 / out_restrict=调出限制池 / in_linked=调入联动池 / out_linked=调出联动池 / in_mutex=调入互斥池 / out_mutex=调出互斥池 / in_soft_restrict=调入弹性禁投池 / out_soft_restrict=调出弹性禁投池',
    `relation_pool_id`   BIGINT       DEFAULT NULL            COMMENT '关联投资池 ID，关联 ip_investment_pool.id',
    `relation_pool_name` VARCHAR(128) DEFAULT NULL            COMMENT '关联投资池名称快照',
    `sort_order`         INT          DEFAULT NULL            COMMENT '排序序号',
    `remark`             VARCHAR(1000) DEFAULT NULL           COMMENT '备注',
    `is_deleted`         TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`          DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`          DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池关系配置表';

-- ----------------------------------------------------------------------------
-- 3. 投资池自动调入调出定时任务绑定表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_auto_rule` (
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `pool_id`    BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `rule_type`  VARCHAR(16)  DEFAULT NULL            COMMENT '规则类型：auto_in=自动调入 / auto_out=自动调出',
    `rule_id`    BIGINT       DEFAULT NULL            COMMENT '关联定时任务 ID，对应 sys_scheduled_task.id',
    `task_code`  VARCHAR(50)  DEFAULT NULL            COMMENT '定时任务编码，对应 sys_scheduled_task.task_code，最长50字符',
    `rule_desc`  VARCHAR(1000) DEFAULT NULL           COMMENT '定时任务名称快照',
    `is_deleted` TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`  DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`  DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池自动调入调出定时任务绑定表';

-- ----------------------------------------------------------------------------
-- 4. 投资池权限配置表
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_permission` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `pool_id`         BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `permission_type` VARCHAR(32)  DEFAULT NULL            COMMENT '权限类型：viewable=可查看 / adjustable=可调整 / excel_importable=可Excel导入',
    `handler_type`    VARCHAR(16)  DEFAULT NULL            COMMENT '处理人类型：role=角色 / user=人员',
    `handler_id`      BIGINT       DEFAULT NULL            COMMENT '处理人 ID（角色 ID 或人员 ID）',
    `handler_name`    VARCHAR(128) DEFAULT NULL            COMMENT '处理人名称快照',
    `is_deleted`      TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`       DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`       DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池权限配置表';

-- ----------------------------------------------------------------------------
-- 5. 投资池主表（操作审计）
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_investment_pool_evt` (
    `evt_id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '事件主键 ID',
    `id`                    BIGINT       DEFAULT NULL            COMMENT '主键 ID',
    `parent_id`             BIGINT       DEFAULT NULL            COMMENT '父级投资池 ID，顶级投资池为空',
    `pool_code`             VARCHAR(64)  DEFAULT NULL            COMMENT '投资池编码，用于系统内部识别，如：credit_bond_level_1',
    `pool_name`             VARCHAR(128) DEFAULT NULL            COMMENT '投资池名称，如：信用债大库、一级库',
    `pool_type`             VARCHAR(64)  DEFAULT NULL            COMMENT '投资池类型（业务域，可扩展）：credit_bond=信用债 / offshore_bond=境外债 / convertible_bond=转债 / bond_product=债券产品 / special_account=专户 / stock=股票 / stock_product=股票产品 / fund=基金 / forbidden=禁止库 / observe=观察池 / blacklist=黑名单 / restricted=限制名单 / whitelist=白名单 / crmw=CRMW库 / other=其他；硬逻辑：credit_bond/crmw/forbidden/blacklist/observe/restricted',
    `pool_category`         VARCHAR(32)  DEFAULT NULL            COMMENT '投资池大类（归属条线）：bond=债券 / stock=股票 / fund=基金；决定业务查询与调库选池归属，区别于 pool_type（业务规则）与 variety_codes（准入品种）',
    `pool_level`            INT          DEFAULT NULL            COMMENT '投资池层级：1=一级目录 / 2=子级池',
    `market_codes`          JSON         DEFAULT NULL            COMMENT '投资市场编码 JSON：SSE=上海证券交易所 / SZSE=深圳证券交易所 / NIB=银行间市场 / BSE=北京证券交易所 / COMPANY=主体 / OTC=场外市场 / QDII=其他QDII市场 / JWCW=JWCW市场 / UNKNOWN=未知 / OTHER=其他',
    `variety_codes`         JSON         DEFAULT NULL            COMMENT '投资品种编码 JSON 数组，元素取值 dict_security_type.category_type：bond=债券 / stock=股票 / fund=基金 / company=公司主体 / index=指数 / warrant=权证 / trust=信托 / private_wealth=私募理财 / unknown=未知；示例：["bond"]、["bond","stock"]',
    `hs_pool_name`          VARCHAR(128) DEFAULT NULL            COMMENT '恒生池名称',
    `in_flow_id`            BIGINT       DEFAULT NULL            COMMENT '标准调入审批流程 ID，空表示不需要审批',
    `in_flow_key`           VARCHAR(128) DEFAULT NULL            COMMENT '标准调入审批流程 Key 快照',
    `in_flow_name`          VARCHAR(128) DEFAULT NULL            COMMENT '标准调入审批流程名称快照',
    `out_flow_id`           BIGINT       DEFAULT NULL            COMMENT '标准调出审批流程 ID，空表示不需要审批',
    `out_flow_key`          VARCHAR(128) DEFAULT NULL            COMMENT '标准调出审批流程 Key 快照',
    `out_flow_name`         VARCHAR(128) DEFAULT NULL            COMMENT '标准调出审批流程名称快照',
    `simple_in_flow_id`     BIGINT       DEFAULT NULL            COMMENT '简易调入审批流程 ID，空表示不需要审批',
    `simple_in_flow_key`    VARCHAR(128) DEFAULT NULL            COMMENT '简易调入审批流程 Key 快照',
    `simple_in_flow_name`   VARCHAR(128) DEFAULT NULL            COMMENT '简易调入审批流程名称快照',
    `simple_out_flow_id`    BIGINT       DEFAULT NULL            COMMENT '简易调出审批流程 ID，空表示不需要审批',
    `simple_out_flow_key`   VARCHAR(128) DEFAULT NULL            COMMENT '简易调出审批流程 Key 快照',
    `simple_out_flow_name`  VARCHAR(128) DEFAULT NULL            COMMENT '简易调出审批流程名称快照',
    `batch_in_flow_id`      BIGINT       DEFAULT NULL            COMMENT '批量调入审批流程 ID，空表示不需要审批',
    `batch_in_flow_key`     VARCHAR(128) DEFAULT NULL            COMMENT '批量调入审批流程 Key 快照',
    `batch_in_flow_name`    VARCHAR(128) DEFAULT NULL            COMMENT '批量调入审批流程名称快照',
    `batch_out_flow_id`     BIGINT       DEFAULT NULL            COMMENT '批量调出审批流程 ID，空表示不需要审批',
    `batch_out_flow_key`    VARCHAR(128) DEFAULT NULL            COMMENT '批量调出审批流程 Key 快照',
    `batch_out_flow_name`   VARCHAR(128) DEFAULT NULL            COMMENT '批量调出审批流程名称快照',
    `in_report_restriction` VARCHAR(32)  DEFAULT NULL            COMMENT '调入研报限制：none=不限制研究报告 / any=任意一篇研究报告 / internal=必须是内部研究报告',
    `out_report_restriction` VARCHAR(32)  DEFAULT NULL            COMMENT '调出研报限制：none=不限制研究报告 / any=任意一篇研究报告 / internal=必须是内部研究报告',
    `in_material_restriction` VARCHAR(32) DEFAULT NULL            COMMENT '调入其他材料限制：none=不限制其他材料 / any=任意一份其他材料 / internal=必须是内部研究报告',
    `out_material_restriction` VARCHAR(32) DEFAULT NULL           COMMENT '调出其他材料限制：none=不限制其他材料 / any=任意一份其他材料 / internal=必须是内部研究报告',
    `max_capacity`          BIGINT       DEFAULT NULL            COMMENT '最大上限数量（已停用，保留字段，前端不再展示、后端不再校验）',
    `lock_flag`             TINYINT      DEFAULT NULL            COMMENT '池锁定标志：0=未锁定 / 1=已锁定（锁定后不可调入/调出），空视为未锁定',
    `frozen_period_in`      INT          DEFAULT NULL            COMMENT '调入冻结期天数：入池后N天内不可调出，空表示不限制',
    `grade_astrict`         VARCHAR(256) DEFAULT NULL            COMMENT '股票入池评级限制：允许的股票研究评级code列表（逗号分隔），空表示不限制',
    `industry_code`         VARCHAR(100) DEFAULT NULL            COMMENT '行业限制：证券行业须匹配此值（当前与 rrs_securityinfo.industry_name 名称比对；老项目用 industrycode 编码前缀层级匹配，当前项目暂用名称精确匹配），空表示不限制',
    `industry_exponent`     INT          DEFAULT NULL            COMMENT '行业指数模式：!=0 时跳过行业校验（行业指数池不强制匹配），空视为 0',
    `fund_rate_limit`       VARCHAR(100) DEFAULT NULL            COMMENT '基金评分限制表达式（如 3<=#rate<=8），#rate 占位基金评分；调入校验基金证券评分须满足，空表示不限制',
    `open_day_adjust`       TINYINT      DEFAULT NULL            COMMENT '开放日校验开关：1=启用（调库日期须在 ip_pool_open_day 开放区间内），空/0=不限制',
    `outer_sort`            INT          DEFAULT NULL            COMMENT '投资池外部排序，用于顶级投资池展示顺序',
    `inner_sort`            INT          DEFAULT NULL            COMMENT '投资池内部排序，用于子级池展示顺序',
    `description`           VARCHAR(1000) DEFAULT NULL           COMMENT '投资池描述',
    `status`                VARCHAR(16)  DEFAULT NULL            COMMENT '状态：enabled=启用 / disabled=停用',
    `is_deleted`            TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`             DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`             DATETIME     DEFAULT NULL            COMMENT '修改时间',
    `opter_id`              VARCHAR(20)  DEFAULT NULL            COMMENT '经办人 ID',
    `opt_time`              DATETIME     DEFAULT NULL            COMMENT '经办时间',
    `oprt_type`             VARCHAR(20)  DEFAULT NULL            COMMENT '操作类型，存储英文：INSERT=新增 / UPDATE=修改 / DELETE=删除',
    PRIMARY KEY (`evt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池主表（操作审计）';

-- ----------------------------------------------------------------------------
-- 6. 投资池关系配置表（操作审计）
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_relation_evt` (
    `evt_id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '事件主键 ID',
    `id`                 BIGINT       DEFAULT NULL            COMMENT '主键 ID',
    `pool_id`            BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `relation_type`      VARCHAR(32)  DEFAULT NULL            COMMENT '关系类型：source=来源池 / in_restrict=调入限制池 / out_restrict=调出限制池 / in_linked=调入联动池 / out_linked=调出联动池 / in_mutex=调入互斥池 / out_mutex=调出互斥池 / in_soft_restrict=调入弹性禁投池 / out_soft_restrict=调出弹性禁投池',
    `relation_pool_id`   BIGINT       DEFAULT NULL            COMMENT '关联投资池 ID，关联 ip_investment_pool.id',
    `relation_pool_name` VARCHAR(128) DEFAULT NULL            COMMENT '关联投资池名称快照',
    `sort_order`         INT          DEFAULT NULL            COMMENT '排序序号',
    `remark`             VARCHAR(1000) DEFAULT NULL           COMMENT '备注',
    `is_deleted`         TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`          DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`          DATETIME     DEFAULT NULL            COMMENT '修改时间',
    `opter_id`           VARCHAR(20)  DEFAULT NULL            COMMENT '经办人 ID',
    `opt_time`           DATETIME     DEFAULT NULL            COMMENT '经办时间',
    `oprt_type`          VARCHAR(20)  DEFAULT NULL            COMMENT '操作类型，存储英文：INSERT=新增 / UPDATE=修改 / DELETE=删除',
    PRIMARY KEY (`evt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池关系配置表（操作审计）';

-- ----------------------------------------------------------------------------
-- 7. 投资池自动调入调出定时任务绑定表（操作审计）
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_auto_rule_evt` (
    `evt_id`     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '事件主键 ID',
    `id`         BIGINT       DEFAULT NULL            COMMENT '主键 ID',
    `pool_id`    BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `rule_type`  VARCHAR(16)  DEFAULT NULL            COMMENT '规则类型：auto_in=自动调入 / auto_out=自动调出',
    `rule_id`    BIGINT       DEFAULT NULL            COMMENT '关联定时任务 ID，对应 sys_scheduled_task.id',
    `task_code`  VARCHAR(50)  DEFAULT NULL            COMMENT '定时任务编码，对应 sys_scheduled_task.task_code，最长50字符',
    `rule_desc`  VARCHAR(1000) DEFAULT NULL           COMMENT '定时任务名称快照',
    `is_deleted` TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`  DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`  DATETIME     DEFAULT NULL            COMMENT '修改时间',
    `opter_id`   VARCHAR(20)  DEFAULT NULL            COMMENT '经办人 ID',
    `opt_time`   DATETIME     DEFAULT NULL            COMMENT '经办时间',
    `oprt_type`  VARCHAR(20)  DEFAULT NULL            COMMENT '操作类型，存储英文：INSERT=新增 / UPDATE=修改 / DELETE=删除',
    PRIMARY KEY (`evt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池自动调入调出定时任务绑定表（操作审计）';

-- ----------------------------------------------------------------------------
-- 8. 投资池权限配置表（操作审计）
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_permission_evt` (
    `evt_id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '事件主键 ID',
    `id`              BIGINT       DEFAULT NULL            COMMENT '主键 ID',
    `pool_id`         BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `permission_type` VARCHAR(32)  DEFAULT NULL            COMMENT '权限类型：viewable=可查看 / adjustable=可调整 / excel_importable=可Excel导入',
    `handler_type`    VARCHAR(16)  DEFAULT NULL            COMMENT '处理人类型：role=角色 / user=人员',
    `handler_id`      BIGINT       DEFAULT NULL            COMMENT '处理人 ID（角色 ID 或人员 ID）',
    `handler_name`    VARCHAR(128) DEFAULT NULL            COMMENT '处理人名称快照',
    `is_deleted`      TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`       DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`       DATETIME     DEFAULT NULL            COMMENT '修改时间',
    `opter_id`        VARCHAR(20)  DEFAULT NULL            COMMENT '经办人 ID',
    `opt_time`        DATETIME     DEFAULT NULL            COMMENT '经办时间',
    `oprt_type`       VARCHAR(20)  DEFAULT NULL            COMMENT '操作类型，存储英文：INSERT=新增 / UPDATE=修改 / DELETE=删除',
    PRIMARY KEY (`evt_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池权限配置表（操作审计）';

-- ----------------------------------------------------------------------------
-- 9. 投资池开放日配置表（open_day_adjust=1 的池按此表 begin_date~end_date 区间校验调库日期）
-- 开放日配置表（open_day_adjust=1 的池按此表 begin_date~end_date 区间校验调库日期）
-- ----------------------------------------------------------------------------
CREATE TABLE `ip_pool_open_day`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键 ID',
    `pool_id`     BIGINT       DEFAULT NULL            COMMENT '投资池 ID，关联 ip_investment_pool.id',
    `begin_date`  DATE         DEFAULT NULL            COMMENT '开放区间起始日期',
    `end_date`    DATE         DEFAULT NULL            COMMENT '开放区间结束日期',
    `description` VARCHAR(1000) DEFAULT NULL           COMMENT '描述',
    `is_deleted`  TINYINT(1)   DEFAULT NULL            COMMENT '逻辑删除标志：0=正常 / 1=已删除',
    `crte_time`   DATETIME     DEFAULT NULL            COMMENT '创建时间',
    `updt_time`   DATETIME     DEFAULT NULL            COMMENT '修改时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci
  COMMENT = '投资池开放日配置表（open_day_adjust=1 的池按此表 begin_date~end_date 区间校验调库日期）';
