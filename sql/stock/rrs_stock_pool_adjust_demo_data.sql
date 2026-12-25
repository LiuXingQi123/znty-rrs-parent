-- ============================================================
-- znty-rrs 股票调库日志、审批步骤、当前池状态、单笔快照与自选股演示数据
-- MySQL version: 8.0.33
-- 独立股票脚本，不纳入 INIT_SCHEMA / INIT_DEMO / RESET_ALL。
-- 说明：
--   1. 覆盖全部 6 种审核状态（00/11/20/21/99/-1）与全部 6 种调整类型
--      （手工调整/联动调整/互斥调整/手动批量调整/Excel导入/清空目标池）
--   2. 覆盖特殊校验前置场景：
--      - 同顶级池组在途冲突（STOCK001.SH 在 109 审批中，STOCK007.SH 在 108 调出审批中）
--      - 驳回待修改（STOCK002.SZ 在 109 停在 11504 修改节点）
--      - 冻结期内不可调出（STOCK019.SH 在 109 仅入池 3 天 < 30 天）与已过冻结期（STOCK010.SH 入池 45 天）
--      - 满容池（123 兴业安保优选股票池 max_capacity=2，已有 STOCK018.SZ 与 STOCK019.SH）
--      - 硬性调入限制（STOCK007.SH 在 108 限制库，调入 106/107/109 拦截）
--      - 硬性调出限制（STOCK018.SZ 同时在 124 与 109，调出 124 受 out_restrict=109 阻断）
--      - 弹性调入提示 & 调出互斥阻断（STOCK021.SH 同时在 133 与 108）
--   3. 仅单笔手工/联动/互斥日志写入 ip_adjust_stock_snapshot（含历史价格快照差异）；
--      手动批量调整/Excel导入/清空目标池不写快照（详情页自动回退实时主档）
-- ============================================================
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 清空业务表
-- ----------------------------------------------------------------------------
-- 前置：公共池/流程/AIS用户已初始化，股票基础 Demo 已执行。
-- 一般115/116、快速117/118、批量119/120、清空直通127；只审批通过的调入记录保留当前池状态。
-- 仅移除股票日志附件关联，禁止清空公共报告库及其他资产自选记录。
-- 清理系统附件关联表（按原有条件）
DELETE FROM `sys_attachment` WHERE `table_name` = 'ip_adjust_log_stock';
-- 清空股票调库信息快照表
TRUNCATE TABLE `ip_adjust_stock_snapshot`;
-- 清空股票调库审批步骤记录表
TRUNCATE TABLE `ip_adjust_step_stock`;
-- 清空股票当前池状态表
TRUNCATE TABLE `ip_pool_status_stock`;
-- 清空股票调库记录表
TRUNCATE TABLE `ip_adjust_log_stock`;

-- ----------------------------------------------------------------------------
-- 股票调库记录样例（37 条）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_adjust_log_stock` (
    `id`, `stock_code`, `stock_name`, `stock_short_name`, `security_type`, `industry_code`,
    `industry_name`, `latest_rating`, `previous_rating`, `adjust_type`, `adjust_mode`,
    `adjust_batch_no`, `target_pool_id`, `target_pool_name`, `pool_type`, `flow_id`, `flow_key`,
    `flow_type`, `audit_status`, `adjuster_id`, `adjuster_name`, `adjust_reason`, `adjust_advice`,
    `submit_time`, `audit_time`, `entry_time`, `is_deleted`, `crte_time`, `updt_time`
) VALUES
(1, 'STOCK001.SH', '晨曦林业股份有限公司', '晨曦林业', 'a_share', 'A02', '林业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_001', 106, '基础库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(2, 'STOCK002.SZ', '海蓝渔业股份有限公司', '海蓝渔业', 'a_share', 'A04', '渔业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_002', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY), 0, DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY)),
(3, 'STOCK003.SH', '远景科技股份有限公司', '远景科技', 'a_share', 'I65', '软件和信息技术服务业', 'neutral', 'overweight', '手工调整', '调入', 'STOCK_DEMO_003', 107, '重点库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), 0, DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY)),
(4, 'STOCK004.SZ', '华信制造股份有限公司', '华信制造', 'a_share', 'C35', '专用设备制造业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_004', 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '独立股票调库演示：20（历史已入核心库，已过冻结期）', '演示研究意见', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), 0, DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY)),
(5, 'STOCK005.HK', '港湾医药控股有限公司', '港湾医药', 'hk_share', 'C27', '医药制造业', 'buy', 'neutral', '手工调整', '调入', 'STOCK_DEMO_005', 141, '港股基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY), 0, DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY)),
(6, 'STOCK006.HK', '星河科技控股有限公司', '星河科技', 'hk_share', 'I65', '软件和信息技术服务业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_006', 120, '兴业科技创新产品库H股', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '独立股票调库演示：20（符合科技行业限制）', '演示研究意见', DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), 0, DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY)),
(7, 'STOCK007.SH', '青山食品股份有限公司', '青山食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', '手工调整', '调入', 'STOCK_DEMO_007', 108, '限制类股票库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '触发风控纳入限制类股票库，同步互斥调出基础库', '演示研究意见', DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), 0, DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY)),
(8, 'STOCK008.SZ', '丰禾农业股份有限公司', '丰禾农业', 'a_share', 'A01', '农业', 'neutral', NULL, '手工调整', '调入', 'STOCK_DEMO_008', 106, '基础库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), 0, DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY)),
(9, 'STOCK009.HK', '海岳工业控股有限公司', '海岳工业', 'hk_share', 'C35', '专用设备制造业', 'neutral', 'buy', '手工调整', '调入', 'STOCK_DEMO_009', 121, '兴业先进制造产品库H股', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), 0, DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY)),
(10, 'STOCK010.SH', '安宁能源股份有限公司', '安宁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'buy', '手工调整', '调入', 'STOCK_DEMO_010', 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '能源龙头买入评级，纳入核心库（入池45天已过冻结期）', '演示研究意见', DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), 0, DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(11, 'STOCK001.SH', '晨曦林业股份有限公司', '晨曦林业', 'a_share', 'A02', '林业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_011', 107, '重点库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY), 0, DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY)),
(12, 'STOCK003.SH', '远景科技股份有限公司', '远景科技', 'a_share', 'I65', '软件和信息技术服务业', 'neutral', 'overweight', '手工调整', '调入', 'STOCK_DEMO_012', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 21 DAY), DATE_SUB(NOW(), INTERVAL 21 DAY), DATE_SUB(NOW(), INTERVAL 21 DAY), 0, DATE_SUB(NOW(), INTERVAL 21 DAY), DATE_SUB(NOW(), INTERVAL 21 DAY)),
(13, 'STOCK013.SZ', '零成交工业股份有限公司', '零成交工业', 'a_share', 'C35', '专用设备制造业', 'neutral', NULL, '手工调整', '调入', 'STOCK_DEMO_013', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '零成交边界股快速入库', '演示研究意见', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), 0, DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY)),
(14, 'STOCK014.SH', '缺行情林业股份有限公司', '缺行情林业', 'a_share', 'A02', '林业', NULL, NULL, '手工调整', '调入', 'STOCK_DEMO_014', 107, '重点库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '缺行情空值边界股快速入库', '演示研究意见', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(15, 'STOCK003.SH', '远景科技股份有限公司', '远景科技', 'a_share', 'I65', '软件和信息技术服务业', 'neutral', 'overweight', '手工调整', '调出', 'STOCK_DEMO_015', 106, '基础库', 'stock', 118, 'stock:fast-outbound', 'fastOutbound', '20', '2', '研究员1', '快速调出基础库演示', '演示研究意见', DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), 0, DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY)),
(16, 'STOCK001.SH', '晨曦林业股份有限公司', '晨曦林业', 'a_share', 'A02', '林业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_016', 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '00', '2', '研究员1', '核心库入库审批中（研究员4待复核；测试同池组在途冲突）', '建议纳入核心库', DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(17, 'STOCK002.SZ', '海蓝渔业股份有限公司', '海蓝渔业', 'a_share', 'A04', '渔业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_017', 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '11', '5', '研究员4', '申请调入核心库，待修改重提', '请补充内部股票研究报告', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, 0, DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(18, 'STOCK004.SZ', '华信制造股份有限公司', '华信制造', 'a_share', 'C35', '专用设备制造业', 'underweight', 'neutral', '手工调整', '调入', 'STOCK_DEMO_018', 107, '重点库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '21', '5', '研究员4', '独立股票调库演示：21 审批驳回', '评级偏弱，不同意调入', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), NULL, 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(19, 'STOCK005.HK', '港湾医药控股有限公司', '港湾医药', 'hk_share', 'C27', '医药制造业', 'buy', 'neutral', '手工调整', '调入', 'STOCK_DEMO_019', 142, '港股核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '99', '2', '研究员1', '独立股票调库演示：99 发起人撤回', '发起人主动撤回', DATE_SUB(NOW(), INTERVAL 14 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 13 DAY)),
(20, 'STOCK006.HK', '星河科技控股有限公司', '星河科技', 'hk_share', 'I65', '软件和信息技术服务业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_020', 143, '港股重点库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '-1', '5', '研究员4', '独立股票调库演示：-1 无效草稿', '作废记录', DATE_SUB(NOW(), INTERVAL 13 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 13 DAY), DATE_SUB(NOW(), INTERVAL 13 DAY)),
(21, 'STOCK007.SH', '青山食品股份有限公司', '青山食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', '手工调整', '调出', 'STOCK_DEMO_021', 108, '限制类股票库', 'stock', 116, 'stock:normal-outbound', 'normalOutbound', '00', '2', '研究员1', '限制库调出审批中（研究员4待复核）', '观察期内申请调出', DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(22, 'STOCK010.SH', '安宁能源股份有限公司', '安宁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'buy', '手工调整', '调出', 'STOCK_DEMO_022', 109, '核心库', 'stock', 116, 'stock:normal-outbound', 'normalOutbound', '21', '5', '研究员4', '独立股票调库演示：21 调出驳回', '继续保留核心配置', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), NULL, 0, DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(23, 'STOCK009.HK', '海岳工业控股有限公司', '海岳工业', 'hk_share', 'C35', '专用设备制造业', 'neutral', 'buy', '手工调整', '调出', 'STOCK_DEMO_023', 121, '兴业先进制造产品库H股', 'stock_product', 116, 'stock:normal-outbound', 'normalOutbound', '20', '2', '研究员1', '独立股票调库演示：20 审批通过调出', '策略调整出池', DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
-- 补充 24~35：覆盖来源池配套、互斥调整、联动调整、满容池(批量)、冻结期内核心库、Excel导入(软限制/调出互斥)、清空目标池
(24, 'STOCK007.SH', '青山食品股份有限公司', '青山食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', '互斥调整', '调出', 'STOCK_DEMO_007', 106, '基础库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '调入限制类股票库触发互斥调出基础库', '互斥联动生效', DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), 0, DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY)),
(25, 'STOCK010.SH', '安宁能源股份有限公司', '安宁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'buy', '手工调整', '调入', 'STOCK_DEMO_025', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '安宁能源纳入基础库（作为核心库来源池）', '快速通过', DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY), 0, DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY)),
(26, 'STOCK004.SZ', '华信制造股份有限公司', '华信制造', 'a_share', 'C35', '专用设备制造业', 'underweight', 'neutral', '手工调整', '调入', 'STOCK_DEMO_026', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '华信制造纳入基础库（作为核心库来源池）', '快速通过', DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), 0, DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY)),
(27, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_027', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '清洁能源纳入基础库', '快速通过', DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY), 0, DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY)),
(28, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_028', 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '清洁能源纳入核心库（配合124测试out_restrict硬性调出限制）', '审批通过', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(29, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_029', 124, '兴业高端制造股票池', 'stock_product', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '清洁能源纳入高端制造股票池（在109核心库时调出124触发out_restrict阻断）', '快速通过', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY)),
(30, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手动批量调整', '调入', 'STOCK_BATCH_030', 123, '兴业安保优选股票池', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入安保优选股票池（样本1，不写快照）', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(31, 'STOCK019.SH', '新途智能汽车股份有限公司', '新途汽车', 'a_share', 'C36', '汽车制造业', 'buy', NULL, '手动批量调整', '调入', 'STOCK_BATCH_031', 123, '兴业安保优选股票池', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入安保优选股票池（样本2，不写快照）', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(32, 'STOCK019.SH', '新途智能汽车股份有限公司', '新途汽车', 'a_share', 'C36', '汽车制造业', 'buy', NULL, '手工调整', '调入', 'STOCK_DEMO_032', 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '新途汽车调入核心库（仅入池3天 -> 处于30天冻结期内不可调出）', '审批通过', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), 0, DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
(33, 'STOCK019.SH', '新途智能汽车股份有限公司', '新途汽车', 'a_share', 'C36', '汽车制造业', 'buy', NULL, '手工调整', '调入', 'STOCK_DEMO_033', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '先行纳入基础库作为核心库来源池', '快速通过', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), 0, DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
(34, 'STOCK021.SH', '风控预警食品股份有限公司', '预警食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', 'Excel导入', '调入', 'STOCK_EXCEL_034', 133, '稳睿888禁投库', 'stock_product', 119, 'stock:batch-inbound', 'batchInbound', '20', '5', '研究员4', 'Excel导入稳睿888禁投库（不写快照；用于127软限制与out_mutex测试）', '导入直通生效', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(35, 'STOCK021.SH', '风控预警食品股份有限公司', '预警食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', 'Excel导入', '调入', 'STOCK_EXCEL_035', 108, '限制类股票库', 'stock', 119, 'stock:batch-inbound', 'batchInbound', '20', '5', '研究员4', 'Excel导入限制类股票库（配合133测试out_mutex调出互斥阻断）', '导入直通生效', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(36, 'STOCK009.HK', '海岳工业控股有限公司', '海岳工业', 'hk_share', 'C35', '专用设备制造业', 'neutral', 'buy', '清空目标池', '调出', 'STOCK_CLEAR_036', 141, '港股基础库', 'stock', 127, 'stock:no-approval', 'batchOutbound', '20', '1', '管理员', 'Excel导入清空目标池演示记录', '清空直通完成', DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), 0, DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY)),
(37, 'STOCK014.SH', '缺行情林业股份有限公司', '缺行情林业', 'a_share', 'A02', '林业', NULL, NULL, '联动调整', '调入', 'STOCK_DEMO_014', 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '调入重点库(107)触发联动调入基础库(106)', '联动通过', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY));

-- ----------------------------------------------------------------------------
-- 股票调库审批步骤记录样例（82 条）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_adjust_step_stock` (
    `id`, `adjust_log_id`, `adjust_batch_no`, `flow_node_id`, `node_code`, `node_label`,
    `node_type`, `approval_strategy`, `sort_order`, `step_status`, `handler_id`, `handler_name`,
    `process_action`, `process_comment`, `start_time`, `process_time`, `crte_time`, `updt_time`
) VALUES
(1, 1, 'STOCK_DEMO_001', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY)),
(2, 1, 'STOCK_DEMO_001', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(3, 1, 'STOCK_DEMO_001', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(4, 1, 'STOCK_DEMO_001', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(5, 2, 'STOCK_DEMO_002', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY)),
(6, 3, 'STOCK_DEMO_003', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY)),
(7, 3, 'STOCK_DEMO_003', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY)),
(8, 3, 'STOCK_DEMO_003', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY)),
(9, 3, 'STOCK_DEMO_003', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY)),
(10, 4, 'STOCK_DEMO_004', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(11, 4, 'STOCK_DEMO_004', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY)),
(12, 4, 'STOCK_DEMO_004', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY)),
(13, 4, 'STOCK_DEMO_004', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY)),
(14, 5, 'STOCK_DEMO_005', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY)),
(15, 6, 'STOCK_DEMO_006', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 30 DAY)),
(16, 6, 'STOCK_DEMO_006', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY)),
(17, 6, 'STOCK_DEMO_006', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY)),
(18, 6, 'STOCK_DEMO_006', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY)),
(19, 7, 'STOCK_DEMO_007', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 28 DAY)),
(20, 7, 'STOCK_DEMO_007', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY)),
(21, 7, 'STOCK_DEMO_007', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY)),
(22, 7, 'STOCK_DEMO_007', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY)),
(23, 8, 'STOCK_DEMO_008', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 26 DAY)),
(24, 8, 'STOCK_DEMO_008', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY)),
(25, 8, 'STOCK_DEMO_008', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY)),
(26, 8, 'STOCK_DEMO_008', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY)),
(27, 9, 'STOCK_DEMO_009', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY)),
(28, 9, 'STOCK_DEMO_009', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY)),
(29, 9, 'STOCK_DEMO_009', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY)),
(30, 9, 'STOCK_DEMO_009', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY), DATE_SUB(NOW(), INTERVAL 24 DAY)),
(31, 10, 'STOCK_DEMO_010', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY)),
(32, 10, 'STOCK_DEMO_010', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(33, 10, 'STOCK_DEMO_010', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(34, 10, 'STOCK_DEMO_010', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(35, 11, 'STOCK_DEMO_011', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY)),
(36, 12, 'STOCK_DEMO_012', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 21 DAY), DATE_SUB(NOW(), INTERVAL 21 DAY), DATE_SUB(NOW(), INTERVAL 21 DAY), DATE_SUB(NOW(), INTERVAL 21 DAY)),
(37, 13, 'STOCK_DEMO_013', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY)),
(38, 14, 'STOCK_DEMO_014', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(39, 15, 'STOCK_DEMO_015', 11802, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY)),
(40, 16, 'STOCK_DEMO_016', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(41, 16, 'STOCK_DEMO_016', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'pending', '5', '研究员4', NULL, NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(42, 17, 'STOCK_DEMO_017', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(43, 17, 'STOCK_DEMO_017', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'reject', '3', '研究员2', 'reject', '补充研究意见与报告', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(44, 17, 'STOCK_DEMO_017', 11504, 'n104', '研究员A修改', 'approval', 'initiator', 4, 'pending', '5', '研究员4', NULL, NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(45, 18, 'STOCK_DEMO_018', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY)),
(46, 18, 'STOCK_DEMO_018', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过，转总监审批', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(74, 18, 'STOCK_DEMO_018', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'reject', '17', '研究总监1', 'reject', '评级偏弱，不同意本次调整', DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(47, 19, 'STOCK_DEMO_019', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(48, 19, 'STOCK_DEMO_019', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'canceled', NULL, NULL, NULL, '发起人撤回', DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 13 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 13 DAY)),
(49, 21, 'STOCK_DEMO_021', 11602, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(50, 21, 'STOCK_DEMO_021', 11603, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'pending', '5', '研究员4', NULL, NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(51, 22, 'STOCK_DEMO_022', 11602, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY)),
(52, 22, 'STOCK_DEMO_022', 11603, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过，转总监审批', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(75, 22, 'STOCK_DEMO_022', 11605, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'reject', '17', '研究总监1', 'reject', '继续保留核心配置，驳回调出', DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(53, 23, 'STOCK_DEMO_023', 11602, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(54, 23, 'STOCK_DEMO_023', 11603, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(55, 23, 'STOCK_DEMO_023', 11605, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(56, 23, 'STOCK_DEMO_023', 11606, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(57, 25, 'STOCK_DEMO_025', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '快速提交', DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY)),
(58, 26, 'STOCK_DEMO_026', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '快速提交', DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY)),
(59, 27, 'STOCK_DEMO_027', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '快速提交', DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY)),
(60, 28, 'STOCK_DEMO_028', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY)),
(61, 28, 'STOCK_DEMO_028', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(62, 28, 'STOCK_DEMO_028', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(63, 28, 'STOCK_DEMO_028', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(64, 29, 'STOCK_DEMO_029', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '快速提交', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY)),
(65, 30, 'STOCK_BATCH_030', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '手动批量提交', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(76, 30, 'STOCK_BATCH_030', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(77, 30, 'STOCK_BATCH_030', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(78, 30, 'STOCK_BATCH_030', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(66, 31, 'STOCK_BATCH_031', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '手动批量提交', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(79, 31, 'STOCK_BATCH_031', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(80, 31, 'STOCK_BATCH_031', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(81, 31, 'STOCK_BATCH_031', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(67, 32, 'STOCK_DEMO_032', 11502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '发起人提交', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY)),
(68, 32, 'STOCK_DEMO_032', 11503, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
(69, 32, 'STOCK_DEMO_032', 11505, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '18', '研究总监2', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
(70, 32, 'STOCK_DEMO_032', 11506, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动审批完成', DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
(71, 34, 'STOCK_EXCEL_034', 11902, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', 'Excel导入提交', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(72, 35, 'STOCK_EXCEL_035', 11902, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', 'Excel导入提交', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(73, 36, 'STOCK_CLEAR_036', 12702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '1', '管理员', 'submit', '清空目标池直通提交', DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY)),
(82, 33, 'STOCK_DEMO_033', 11702, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '快速提交基础库', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY));

-- ----------------------------------------------------------------------------
-- 股票当前池状态样例（24 条，严格对齐审核通过的调入日志且无重复）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_pool_status_stock` (
    `id`, `stock_code`, `stock_name`, `stock_short_name`, `security_type`, `industry_code`,
    `industry_name`, `latest_rating`, `previous_rating`, `adjust_type`, `adjust_mode`,
    `adjust_batch_no`, `adjust_log_id`, `target_pool_id`, `target_pool_name`, `pool_type`,
    `flow_id`, `flow_key`, `flow_type`, `audit_status`, `adjuster_id`, `adjuster_name`,
    `adjust_reason`, `adjust_advice`, `submit_time`, `audit_time`, `entry_time`, `is_deleted`,
    `crte_time`, `updt_time`
) VALUES
(1, 'STOCK001.SH', '晨曦林业股份有限公司', '晨曦林业', 'a_share', 'A02', '林业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_001', 1, 106, '基础库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(2, 'STOCK002.SZ', '海蓝渔业股份有限公司', '海蓝渔业', 'a_share', 'A04', '渔业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_002', 2, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY), 0, DATE_SUB(NOW(), INTERVAL 38 DAY), DATE_SUB(NOW(), INTERVAL 38 DAY)),
(3, 'STOCK003.SH', '远景科技股份有限公司', '远景科技', 'a_share', 'I65', '软件和信息技术服务业', 'neutral', 'overweight', '手工调整', '调入', 'STOCK_DEMO_003', 3, 107, '重点库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY), 0, DATE_SUB(NOW(), INTERVAL 36 DAY), DATE_SUB(NOW(), INTERVAL 35 DAY)),
(4, 'STOCK004.SZ', '华信制造股份有限公司', '华信制造', 'a_share', 'C35', '专用设备制造业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_004', 4, 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '独立股票调库演示：20（历史已入核心库，已过冻结期）', '演示研究意见', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY), 0, DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 44 DAY)),
(5, 'STOCK005.HK', '港湾医药控股有限公司', '港湾医药', 'hk_share', 'C27', '医药制造业', 'buy', 'neutral', '手工调整', '调入', 'STOCK_DEMO_005', 5, 141, '港股基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY), 0, DATE_SUB(NOW(), INTERVAL 32 DAY), DATE_SUB(NOW(), INTERVAL 32 DAY)),
(6, 'STOCK006.HK', '星河科技控股有限公司', '星河科技', 'hk_share', 'I65', '软件和信息技术服务业', 'overweight', 'buy', '手工调整', '调入', 'STOCK_DEMO_006', 6, 120, '兴业科技创新产品库H股', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '独立股票调库演示：20（符合科技行业限制）', '演示研究意见', DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY), 0, DATE_SUB(NOW(), INTERVAL 30 DAY), DATE_SUB(NOW(), INTERVAL 29 DAY)),
(7, 'STOCK007.SH', '青山食品股份有限公司', '青山食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', '手工调整', '调入', 'STOCK_DEMO_007', 7, 108, '限制类股票库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '触发风控纳入限制类股票库，同步互斥调出基础库', '演示研究意见', DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY), 0, DATE_SUB(NOW(), INTERVAL 28 DAY), DATE_SUB(NOW(), INTERVAL 27 DAY)),
(8, 'STOCK008.SZ', '丰禾农业股份有限公司', '丰禾农业', 'a_share', 'A01', '农业', 'neutral', NULL, '手工调整', '调入', 'STOCK_DEMO_008', 8, 106, '基础库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY), 0, DATE_SUB(NOW(), INTERVAL 26 DAY), DATE_SUB(NOW(), INTERVAL 25 DAY)),
(9, 'STOCK010.SH', '安宁能源股份有限公司', '安宁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'buy', '手工调整', '调入', 'STOCK_DEMO_010', 10, 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '能源龙头买入评级，纳入核心库（入池45天已过冻结期）', '演示研究意见', DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), 0, DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(10, 'STOCK001.SH', '晨曦林业股份有限公司', '晨曦林业', 'a_share', 'A02', '林业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_011', 11, 107, '重点库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '独立股票调库演示：20', '演示研究意见', DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY), 0, DATE_SUB(NOW(), INTERVAL 22 DAY), DATE_SUB(NOW(), INTERVAL 22 DAY)),
(11, 'STOCK013.SZ', '零成交工业股份有限公司', '零成交工业', 'a_share', 'C35', '专用设备制造业', 'neutral', NULL, '手工调整', '调入', 'STOCK_DEMO_013', 13, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '零成交边界股快速入库', '演示研究意见', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), 0, DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY)),
(12, 'STOCK014.SH', '缺行情林业股份有限公司', '缺行情林业', 'a_share', 'A02', '林业', NULL, NULL, '手工调整', '调入', 'STOCK_DEMO_014', 14, 107, '重点库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '缺行情空值边界股快速入库', '演示研究意见', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(13, 'STOCK010.SH', '安宁能源股份有限公司', '安宁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'buy', '手工调整', '调入', 'STOCK_DEMO_025', 25, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '安宁能源纳入基础库（作为核心库来源池）', '快速通过', DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY), 0, DATE_SUB(NOW(), INTERVAL 48 DAY), DATE_SUB(NOW(), INTERVAL 48 DAY)),
(14, 'STOCK004.SZ', '华信制造股份有限公司', '华信制造', 'a_share', 'C35', '专用设备制造业', 'underweight', 'neutral', '手工调整', '调入', 'STOCK_DEMO_026', 26, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '华信制造纳入基础库（作为核心库来源池）', '快速通过', DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), 0, DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY)),
(15, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_027', 27, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '清洁能源纳入基础库', '快速通过', DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY), 0, DATE_SUB(NOW(), INTERVAL 42 DAY), DATE_SUB(NOW(), INTERVAL 42 DAY)),
(16, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_028', 28, 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '5', '研究员4', '清洁能源纳入核心库（配合124测试out_restrict硬性调出限制）', '审批通过', DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY), 0, DATE_SUB(NOW(), INTERVAL 40 DAY), DATE_SUB(NOW(), INTERVAL 39 DAY)),
(17, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手工调整', '调入', 'STOCK_DEMO_029', 29, 124, '兴业高端制造股票池', 'stock_product', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '清洁能源纳入高端制造股票池（在109核心库时调出124触发out_restrict阻断）', '快速通过', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY)),
(18, 'STOCK018.SZ', '华润清洁能源股份有限公司', '清洁能源', 'a_share', 'D44', '电力、热力生产和供应业', 'buy', 'overweight', '手动批量调整', '调入', 'STOCK_BATCH_030', 30, 123, '兴业安保优选股票池', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入安保优选股票池（样本1，不写快照）', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(19, 'STOCK019.SH', '新途智能汽车股份有限公司', '新途汽车', 'a_share', 'C36', '汽车制造业', 'buy', NULL, '手动批量调整', '调入', 'STOCK_BATCH_031', 31, 123, '兴业安保优选股票池', 'stock_product', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入安保优选股票池（样本2，不写快照）', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), 0, DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(20, 'STOCK019.SH', '新途智能汽车股份有限公司', '新途汽车', 'a_share', 'C36', '汽车制造业', 'buy', NULL, '手工调整', '调入', 'STOCK_DEMO_032', 32, 109, '核心库', 'stock', 115, 'stock:normal-inbound', 'normalInbound', '20', '2', '研究员1', '新途汽车调入核心库（仅入池3天 -> 处于30天冻结期内不可调出）', '审批通过', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), 0, DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
(21, 'STOCK019.SH', '新途智能汽车股份有限公司', '新途汽车', 'a_share', 'C36', '汽车制造业', 'buy', NULL, '手工调整', '调入', 'STOCK_DEMO_033', 33, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '2', '研究员1', '先行纳入基础库作为核心库来源池', '快速通过', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), 0, DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
(22, 'STOCK021.SH', '风控预警食品股份有限公司', '预警食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', 'Excel导入', '调入', 'STOCK_EXCEL_034', 34, 133, '稳睿888禁投库', 'stock_product', 119, 'stock:batch-inbound', 'batchInbound', '20', '5', '研究员4', 'Excel导入稳睿888禁投库（不写快照；用于127软限制与out_mutex测试）', '导入直通生效', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(23, 'STOCK021.SH', '风控预警食品股份有限公司', '预警食品', 'a_share', 'C14', '食品制造业', 'sell', 'underweight', 'Excel导入', '调入', 'STOCK_EXCEL_035', 35, 108, '限制类股票库', 'stock', 119, 'stock:batch-inbound', 'batchInbound', '20', '5', '研究员4', 'Excel导入限制类股票库（配合133测试out_mutex调出互斥阻断）', '导入直通生效', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(24, 'STOCK014.SH', '缺行情林业股份有限公司', '缺行情林业', 'a_share', 'A02', '林业', NULL, NULL, '联动调整', '调入', 'STOCK_DEMO_014', 37, 106, '基础库', 'stock', 117, 'stock:fast-inbound', 'fastInbound', '20', '5', '研究员4', '调入重点库(107)触发联动调入基础库(106)', '联动通过', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY));

-- ----------------------------------------------------------------------------
-- 股票调库信息快照样例（仅单笔手工/联动/互斥日志写快照；批量/Excel/清空不写快照）
-- 注：对部分历史单笔记录构造略不同于最新主档的“提交时价格/市值”以直观验证历史快照冻结效果
-- ----------------------------------------------------------------------------
INSERT INTO `ip_adjust_stock_snapshot` (
    `adjust_log_id`, `submitter_id`, `submit_time`, `stock_code`, `stock_name`, `stock_short_name`,
    `industry_code`, `industry_name`, `security_type`, `security_status`, `market_code`,
    `currency_code`, `list_date`, `delist_date`, `previous_close_price`, `high_price`, `low_price`,
    `average_price`, `turnover_rate`, `trade_volume`, `trade_market_value`, `total_shares`,
    `total_market_value`, `circulating_a_shares`, `a_share_market_value`, `latest_rating`,
    `previous_rating`, `data_date`, `is_deleted`, `crte_time`, `updt_time`
)
SELECT l.`id`, l.`adjuster_id`, l.`submit_time`, s.`stock_code`, s.`stock_name`, s.`stock_short_name`,
       l.`industry_code`, l.`industry_name`, s.`security_type`, s.`security_status`, s.`market_code`,
       s.`currency_code`, s.`list_date`, s.`delist_date`,
       CASE WHEN l.`id` = 1 THEN 10.250000
            WHEN l.`id` = 10 THEN 18.600000
            WHEN l.`id` = 32 THEN 26.800000
            ELSE s.`previous_close_price` END,
       CASE WHEN l.`id` = 1 THEN 10.750000
            WHEN l.`id` = 10 THEN 19.300000
            WHEN l.`id` = 32 THEN 27.600000
            ELSE s.`high_price` END,
       CASE WHEN l.`id` = 1 THEN 10.050000
            WHEN l.`id` = 10 THEN 18.200000
            WHEN l.`id` = 32 THEN 26.300000
            ELSE s.`low_price` END,
       CASE WHEN l.`id` = 1 THEN 10.400000
            WHEN l.`id` = 10 THEN 18.750000
            WHEN l.`id` = 32 THEN 26.950000
            ELSE s.`average_price` END,
       s.`turnover_rate`, s.`trade_volume`,
       s.`trade_market_value`, s.`total_shares`,
       CASE WHEN l.`id` = 1 THEN 1035.2500
            WHEN l.`id` = 10 THEN 2046.0000
            WHEN l.`id` = 32 THEN 6968.0000
            ELSE s.`total_market_value` END,
       s.`circulating_a_shares`, s.`a_share_market_value`, l.`latest_rating`,
       l.`previous_rating`, s.`data_date`, 0, l.`crte_time`, l.`updt_time`
FROM `ip_adjust_log_stock` l
INNER JOIN `rrs_stockinfo` s ON s.`stock_code` = l.`stock_code` AND s.`is_deleted` = 0
WHERE l.`adjust_type` IN ('手工调整', '联动调整', '互斥调整')
ORDER BY l.`id` ASC;

-- ----------------------------------------------------------------------------
-- 我的证券池样例（幂等追加股票自选，含 41 位超长代码股票，不清空或覆盖现有债券/基金收藏）
-- ----------------------------------------------------------------------------
INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK001.SH', 'a_share', 'SSE', '2', 'use', '股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK001.SH' AND `user_id` = '2' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK003.SH', 'a_share', 'SSE', '2', 'use', '股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK003.SH' AND `user_id` = '2' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK005.HK', 'hk_share', 'HKEX', '2', 'use', '股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK005.HK' AND `user_id` = '2' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK002.SZ', 'a_share', 'SZSE', '5', 'use', '股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK002.SZ' AND `user_id` = '5' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK006.HK', 'hk_share', 'HKEX', '5', 'use', '股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK006.HK' AND `user_id` = '5' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK_LONG_DEMO_CODE_2026_EXTENDED_001.SZ', 'a_share', 'SZSE', '1', 'use', '超长代码股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK_LONG_DEMO_CODE_2026_EXTENDED_001.SZ' AND `user_id` = '1' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'STOCK001.SH', 'a_share', 'SSE', '1', 'use', '管理员在池股票自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'STOCK001.SH' AND `user_id` = '1' AND `status` = 'use'
);

-- ----------------------------------------------------------------------------
-- 股票调库报告附件绑定样例（8 条，含在途 id=16 满足核心库内部报告校验）
-- ----------------------------------------------------------------------------
INSERT INTO `sys_attachment` (
    `table_name`, `main_id`, `attachment_category`, `file_type`, `original_file_name`,
    `new_file_name`, `file_size`, `content_type`, `full_url`, `file_name`, `uploader_id`,
    `is_deleted`, `crte_time`, `updt_time`
) VALUES
('ip_adjust_log_stock', 3, 'stock_report_in', 'pdf', '远景科技软件行业内部研究报告.pdf', 'report_file_in_stock_003.pdf', 1640000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260922/report_file_in_stock_003.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 4, 'stock_report_hand', 'pdf', '华信制造核心库入库研究报告.pdf', 'stock_report_hand_4.pdf', 1320000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260918/stock_report_hand_4.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 10, 'stock_report_in', 'pdf', '安宁能源核心库出池内部评估报告.pdf', 'report_file_in_stock_010.pdf', 1310000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260926/report_file_in_stock_010.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 11, 'stock_report_in', 'pdf', '晨曦林业内部深度入库报告.pdf', 'report_file_in_stock_001.pdf', 1520000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/report_file_in_stock_001.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 14, 'stock_report_hand', 'pdf', '缺行情林业重点库入库说明报告.pdf', 'stock_report_hand_14.pdf', 780000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260921/stock_report_hand_14.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 16, 'stock_report_in', 'pdf', '晨曦林业内部深度入库报告.pdf', 'report_file_in_stock_001.pdf', 1520000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/report_file_in_stock_001.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 28, 'stock_report_hand', 'pdf', '清洁能源核心库入库研究报告.pdf', 'stock_report_hand_28.pdf', 1460000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/stock_report_hand_28.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 32, 'stock_report_hand', 'pdf', '新途汽车核心库入库研究报告.pdf', 'stock_report_hand_32.pdf', 1510000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260924/stock_report_hand_32.pdf', '2', 0, NOW(), NOW());
