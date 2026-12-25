-- ============================================================
-- znty-rrs 基金调库运行表演示数据
-- MySQL version: 8.0.33
-- 说明：
--   1. 覆盖全部 6 种审核状态（00/11/20/21/99/-1）与全部 6 种调整类型
--      （手工调整/联动调整/互斥调整/手动批量调整/Excel导入/清空目标池）
--   2. 覆盖特殊校验前置场景：
--      - 同顶级池组在途冲突（FUND001.SH 在 145 审批中）
--      - 临时代码 O32 人工待办（TFUND001 在 145 停在 12106 O32 节点）
--      - 临时代码在池待转正（TFUND002 在 145 有效在池）
--      - 驳回待修改（FUND003.OF 在 149 停在 12104 修改节点）
--      - 冻结期内不可调出（FUND002.SZ 在 146 仅入池 2 天 < 30 天）与已过冻结期（FUND006.SH 入池 45 天）
--      - 满容池（151 max_capacity=2，已有 FUND002.SZ 与 FUND006.SH）
--      - 硬性调入限制（FUND007.SZ 在 158 禁止控制2000，调入 145 拦截）
--      - 弹性调入提示 & 调出互斥阻断（FUND010.SZ 同时在 159 与 146）
--   3. 单笔手工/联动/互斥日志均写入 ip_adjust_fund_snapshot（含与当前主档不同的历史净值/规模快照便于对比），
--      手动批量调整/Excel导入/清空目标池不写快照（详情页自动回退实时主档）
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 清空业务表
-- ----------------------------------------------------------------------------
-- 清理系统附件关联表（仅移除基金调库日志绑定）
DELETE FROM `sys_attachment` WHERE `table_name` = 'ip_adjust_log_fund';
-- 清空基金调库信息快照表
TRUNCATE TABLE `ip_adjust_fund_snapshot`;
-- 清空基金调库审批步骤记录表
TRUNCATE TABLE `ip_adjust_step_fund`;
-- 清空基金当前池状态表
TRUNCATE TABLE `ip_pool_status_fund`;
-- 清空基金调库记录表
TRUNCATE TABLE `ip_adjust_log_fund`;

-- ----------------------------------------------------------------------------
-- 基金调库记录样例（19 条）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_adjust_log_fund` (
    `id`, `fund_code`, `fund_name`, `fund_short_name`, `security_type`, `fund_score`,
    `fund_investment_type`, `need_risk_leader_approval`, `adjust_type`, `adjust_mode`,
    `adjust_batch_no`, `target_pool_id`, `target_pool_name`, `pool_type`, `flow_id`, `flow_key`,
    `flow_type`, `audit_status`, `adjuster_id`, `adjuster_name`, `adjust_reason`, `adjust_advice`,
    `submit_time`, `audit_time`, `entry_time`, `is_deleted`, `crte_time`, `updt_time`
) VALUES
-- 1. FUND001.SH：00 流程中（研究员B复核待办；测试同顶级池组 144 在途冲突）
(910001, 'FUND001.SH', '沪深300交易型开放式指数基金', '沪深300ETF', 'etf_fund', 82.5000, 'stock', 1, '手工调整', '调入', 'FUND-20260922-001', 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '00', '2', '研究员1', '纳入基础基金池观察与管理', '流动性与跟踪误差表现良好', NOW(), NULL, NULL, 0, NOW(), NOW()),
-- 2. FUND002.SZ：20 通过调入 145（先入基础池作为 146 来源）
(910002, 'FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 85.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260922-002', 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '成长主题表现稳健，纳入基础基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), 0, DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY)),
-- 3. FUND002.SZ：20 通过调入 146 核心池（仅入池 2 天 -> 处于 30 天冻结期内不可调出）
(910003, 'FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 88.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260922-003', 146, '母公司核心基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '基金长期表现稳定，评分满足60<=#rate<=100，申请调入核心基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), 0, DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
-- 4. FUND003.OF：11 驳回待修改（研究员4修改待办，可测试修改重提/增删附件/终止）
(910004, 'FUND003.OF', '稳健收益开放式证券投资基金', '稳健收益', 'open_fund', 75.0000, 'money_market', 0, '手工调整', '调入', 'FUND-20260922-004', 149, '兴易多策略1号基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '11', '5', '研究员4', '申请纳入产品基础基金库', '材料不完整，请补充基金报告后重新提交', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, 0, DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
-- 5. FUND004.HK：21 审批驳回终态
(910005, 'FUND004.HK', '香港市场交易型开放式基金', '香港ETF', 'qdii_fund', 69.0000, 'other', 1, '手工调整', '调入', 'FUND-20260922-005', 151, '沪深300ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '21', '5', '研究员4', '申请纳入产品基础基金库', '不符合当前产品配置要求，审批驳回', DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), NULL, 0, DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
-- 6. FUND001.SH：99 发起人已撤回终态（复核前撤回，无审批/驳回记录，audit_time 为空）
(910006, 'FUND001.SH', '沪深300交易型开放式指数基金', '沪深300ETF', 'etf_fund', 82.5000, 'stock', 0, '手工调整', '调入', 'FUND-20260922-006', 153, '中证500ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '99', '2', '研究员1', '申请纳入产品基础基金库', '发起人主动撤回', DATE_SUB(NOW(), INTERVAL 4 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
-- 7. FUND006.SH：20 通过调入 145（入池 50 天，由 TFUND005 转正历史关联）
(910007, 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 86.0000, 'stock', 0, '手工调整', '调入', 'FUND-20260801-007', 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '红利低波策略稳定，纳入基础基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), 0, DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY)),
-- 8. FUND006.SH：20 通过调入 146 核心池（入池 45 天 -> 已过 30 天冻结期，允许调出测试）
(910008, 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 91.5000, 'stock', 1, '手工调整', '调入', 'FUND-20260806-008', 146, '母公司核心基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '核心红利标的，申请调入核心基金池', '审批通过，纳入核心配置', DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), 0, DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
-- 9. FUND002.SZ + 10. FUND006.SH：手动批量调整调入 151（使 151 达到 max_capacity=2 满容状态；批量不写快照）
(910009, 'FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 80.0000, 'equity_hybrid', 0, '手动批量调整', '调入', 'FUND-BATCH-009', 151, '沪深300ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入产品联接基础库（样本1）', '审批通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(910010, 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 80.0000, 'stock', 0, '手动批量调整', '调入', 'FUND-BATCH-010', 151, '沪深300ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入产品联接基础库（样本2）', '审批通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
-- 11. FUND007.SZ：20 通过调入 158 禁止控制2000（测试 145 基础池的 in_restrict 硬性限制）
(910011, 'FUND007.SZ', '量化增强混合型上市开放式基金', '量化增强LOF', 'lof_fund', 55.0000, 'bond_hybrid', 1, '手工调整', '调入', 'FUND-20260915-011', 158, '量化和指数产品禁止库控制2000', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '5', '研究员4', '量化控制要求，纳入禁止控制2000池', '审批通过', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), 0, DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
-- 12. FUND010.SZ：同批次手工调入 149 + 联动调入 145（演示联动调整）
(910012, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 78.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260910-012', 149, '兴易多策略1号基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '消费优选策略纳入多策略基础库，联动基础池', '审批通过', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(910013, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 78.0000, 'equity_hybrid', 0, '联动调整', '调入', 'FUND-20260910-012', 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '消费优选策略纳入多策略基础库，联动基础池', '联动审批通过', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
-- 14. FUND010.SZ：Excel导入调入 146 核心池 & 159 禁止控制ST池（用于测试 153 弹性限制 & 159 out_mutex 阻断；Excel 不写快照）
(910014, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 82.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260914-014', 146, '母公司核心基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '基础池来源校验通过，手工调入核心基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(910015, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 65.0000, 'equity_hybrid', 0, 'Excel导入', '调入', 'FUND-EXCEL-015', 159, '量化和指数产品禁止库控制ST', 'fund', 125, 'fund:batch-inbound', 'batchInbound', '20', '5', '研究员4', 'Excel导入纳入ST控制池（用于测试软警告与调出互斥）', '导入直通生效', DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), 0, DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY)),
-- 16. TFUND001：00 流程中且停在 12106 O32 人工审批节点（测试临时代码 O32 人工审批 & 在途转正更新快照）
(910016, 'TFUND001', '拟发科创混合', '拟发科创混合', 'open_fund', 76.0000, 'equity_hybrid', 1, '手工调整', '调入', 'FUND-TEMP-016', 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '00', '2', '研究员1', '临时代码基金预审入池，已过复核与总监审批，待O32人工确认', '复核及总监已通过，转O32人工处理', DATE_SUB(NOW(), INTERVAL 2 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 2 DAY), NOW()),
-- 17. TFUND002：20 通过调入 145（在池临时代码，测试在池转正式生成临时出+正式入）
(910017, 'TFUND002', '拟发沪港深红利', '拟发沪港深红利', 'etf_fund', 81.0000, 'stock', 0, '手工调整', '调入', 'FUND-TEMP-017', 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '临时代码ETF预入基础基金池', 'O32人工审批通过并入池', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), 0, DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY)),
-- 18. FUND004.HK：清空目标池演示（20 调出）+ 19. FUND011.SZ：-1 无效记录样例
(910018, 'FUND004.HK', '香港市场交易型开放式基金', '香港ETF', 'qdii_fund', 68.0000, 'other', 0, '清空目标池', '调出', 'FUND-CLEAR-018', 153, '中证500ETF发起式联接基础基金库', 'fund', 128, 'fund:no-approval', 'batchOutbound', '20', '1', '管理员', 'Excel导入清空目标池演示记录', '清空直通完成', DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY), 0, DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY)),
(910019, 'FUND011.SZ', '零规模零溢价边界封闭式基金', '零值边界基金', 'closed_fund', 0.0000, 'other', 0, '手工调整', '调入', 'FUND-INVALID-019', 153, '中证500ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '-1', '5', '研究员4', '无效草稿测试记录（不阻塞同池组在途）', '作废样本', DATE_SUB(NOW(), INTERVAL 9 DAY), NULL, NULL, 0, DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY));

-- ----------------------------------------------------------------------------
-- 基金当前池状态样例（12 条，严格对齐审核通过的调入日志且无重复）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_pool_status_fund` (
    `id`, `fund_code`, `fund_name`, `fund_short_name`, `security_type`, `fund_score`,
    `fund_investment_type`, `need_risk_leader_approval`, `adjust_type`, `adjust_mode`,
    `adjust_batch_no`, `adjust_log_id`, `target_pool_id`, `target_pool_name`, `pool_type`,
    `flow_id`, `flow_key`, `flow_type`, `audit_status`, `adjuster_id`, `adjuster_name`,
    `adjust_reason`, `adjust_advice`, `submit_time`, `audit_time`, `entry_time`, `is_deleted`,
    `crte_time`, `updt_time`
) VALUES
(911001, 'FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 85.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260922-002', 910002, 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '成长主题表现稳健，纳入基础基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), 0, DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY)),
(911002, 'FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 88.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260922-003', 910003, 146, '母公司核心基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '基金长期表现稳定，评分满足60<=#rate<=100，申请调入核心基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), 0, DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(911003, 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 86.0000, 'stock', 0, '手工调整', '调入', 'FUND-20260801-007', 910007, 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '红利低波策略稳定，纳入基础基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), 0, DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY)),
(911004, 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 91.5000, 'stock', 1, '手工调整', '调入', 'FUND-20260806-008', 910008, 146, '母公司核心基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '核心红利标的，申请调入核心基金池', '审批通过，纳入核心配置', DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), 0, DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(911005, 'FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 80.0000, 'equity_hybrid', 0, '手动批量调整', '调入', 'FUND-BATCH-009', 910009, 151, '沪深300ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入产品联接基础库（样本1）', '审批通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(911006, 'FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 80.0000, 'stock', 0, '手动批量调整', '调入', 'FUND-BATCH-010', 910010, 151, '沪深300ETF发起式联接基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '手动批量调入产品联接基础库（样本2）', '审批通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), 0, DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(911007, 'FUND007.SZ', '量化增强混合型上市开放式基金', '量化增强LOF', 'lof_fund', 55.0000, 'bond_hybrid', 1, '手工调整', '调入', 'FUND-20260915-011', 910011, 158, '量化和指数产品禁止库控制2000', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '5', '研究员4', '量化控制要求，纳入禁止控制2000池', '审批通过', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), 0, DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(911008, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 78.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260910-012', 910012, 149, '兴易多策略1号基础基金库', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '消费优选策略纳入多策略基础库，联动基础池', '审批通过', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(911009, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 78.0000, 'equity_hybrid', 0, '联动调整', '调入', 'FUND-20260910-012', 910013, 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '消费优选策略纳入多策略基础库，联动基础池', '联动审批通过', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), 0, DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(911010, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 82.0000, 'equity_hybrid', 0, '手工调整', '调入', 'FUND-20260914-014', 910014, 146, '母公司核心基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '基础池来源校验通过，手工调入核心基金池', '审批通过', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), 0, DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(911011, 'FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 65.0000, 'equity_hybrid', 0, 'Excel导入', '调入', 'FUND-EXCEL-015', 910015, 159, '量化和指数产品禁止库控制ST', 'fund', 125, 'fund:batch-inbound', 'batchInbound', '20', '5', '研究员4', 'Excel导入纳入ST控制池（用于测试软警告与调出互斥）', '导入直通生效', DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), 0, DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY)),
(911012, 'TFUND002', '拟发沪港深红利', '拟发沪港深红利', 'etf_fund', 81.0000, 'stock', 0, '手工调整', '调入', 'FUND-TEMP-017', 910017, 145, '母公司基础基金池', 'fund', 121, 'fund:normal-inbound', 'normalInbound', '20', '2', '研究员1', '临时代码ETF预入基础基金池', 'O32人工审批通过并入池', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), 0, DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY));

-- ----------------------------------------------------------------------------
-- 基金调库审批步骤记录样例（56 条）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_adjust_step_fund` (
    `id`, `adjust_log_id`, `adjust_batch_no`, `flow_node_id`, `node_code`, `node_label`,
    `node_type`, `approval_strategy`, `sort_order`, `step_status`, `handler_id`, `handler_name`,
    `process_action`, `process_comment`, `start_time`, `process_time`, `crte_time`, `updt_time`
) VALUES
-- 910001 (00 复核待办)
(912001, 910001, 'FUND-20260922-001', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', NOW(), NOW(), NOW(), NOW()),
(912002, 910001, 'FUND-20260922-001', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'pending', '5', '研究员4', NULL, NULL, NOW(), NULL, NOW(), NOW()),
-- 910002 (20 通过)
(912003, 910002, 'FUND-20260922-002', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY)),
(912004, 910002, 'FUND-20260922-002', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY)),
(912005, 910002, 'FUND-20260922-002', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY)),
(912006, 910002, 'FUND-20260922-002', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '正式代码O32自动通过', DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY), DATE_SUB(NOW(), INTERVAL 9 DAY)),
-- 910003 (20 通过，冻结期内)
(912007, 910003, 'FUND-20260922-003', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
(912008, 910003, 'FUND-20260922-003', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(912009, 910003, 'FUND-20260922-003', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(912010, 910003, 'FUND-20260922-003', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '正式代码O32自动通过', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
-- 910004 (11 驳回待修改)
(912011, 910004, 'FUND-20260922-004', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(912012, 910004, 'FUND-20260922-004', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'reject', '3', '研究员2', 'reject', '材料不完整，请补充', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(912013, 910004, 'FUND-20260922-004', 12104, 'n104', '研究员A修改', 'approval', 'initiator', 4, 'pending', '5', '研究员4', NULL, NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
-- 910005 (21 审批驳回)
(912014, 910005, 'FUND-20260922-005', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY)),
(912015, 910005, 'FUND-20260922-005', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '初审通过', DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
(912016, 910005, 'FUND-20260922-005', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'reject', '17', '研究总监1', 'reject', '不符合当前产品配置要求', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
-- 910006 (99 撤回)
(912017, 910006, 'FUND-20260922-006', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY)),
(912018, 910006, 'FUND-20260922-006', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'canceled', '5', '研究员4', NULL, '发起人撤回，待办取消', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY)),
-- 910007 (20 通过)
(912019, 910007, 'FUND-20260801-007', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 52 DAY), DATE_SUB(NOW(), INTERVAL 52 DAY)),
(912020, 910007, 'FUND-20260801-007', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '3', '研究员2', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 51 DAY), DATE_SUB(NOW(), INTERVAL 51 DAY), DATE_SUB(NOW(), INTERVAL 51 DAY), DATE_SUB(NOW(), INTERVAL 51 DAY)),
(912021, 910007, 'FUND-20260801-007', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY)),
(912022, 910007, 'FUND-20260801-007', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY), DATE_SUB(NOW(), INTERVAL 50 DAY)),
-- 910008 (20 通过，已过冻结期)
(912023, 910008, 'FUND-20260806-008', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY), DATE_SUB(NOW(), INTERVAL 47 DAY)),
(912024, 910008, 'FUND-20260806-008', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '4', '研究员3', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY), DATE_SUB(NOW(), INTERVAL 46 DAY)),
(912025, 910008, 'FUND-20260806-008', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '18', '研究总监2', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
(912026, 910008, 'FUND-20260806-008', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY), DATE_SUB(NOW(), INTERVAL 45 DAY)),
-- 910009 & 910010 (批量入库直通)
(912027, 910009, 'FUND-BATCH-009', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '手动批量提交', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912048, 910009, 'FUND-BATCH-009', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912049, 910009, 'FUND-BATCH-009', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912050, 910009, 'FUND-BATCH-009', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912028, 910010, 'FUND-BATCH-010', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '手动批量提交', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912051, 910010, 'FUND-BATCH-010', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912052, 910010, 'FUND-BATCH-010', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
(912053, 910010, 'FUND-BATCH-010', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY), DATE_SUB(NOW(), INTERVAL 8 DAY)),
-- 910011 (20 通过进入禁止控制2000池)
(912029, 910011, 'FUND-20260915-011', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY)),
(912030, 910011, 'FUND-20260915-011', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '2', '研究员1', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(912031, 910011, 'FUND-20260915-011', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
(912032, 910011, 'FUND-20260915-011', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY), DATE_SUB(NOW(), INTERVAL 11 DAY)),
-- 910012 / 910013 (同批联动调整共享步骤)
(912033, 910012, 'FUND-20260910-012', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金联动调库申请', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY)),
(912034, 910012, 'FUND-20260910-012', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 20 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(912035, 910012, 'FUND-20260910-012', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
(912036, 910012, 'FUND-20260910-012', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY), DATE_SUB(NOW(), INTERVAL 19 DAY)),
-- 910014 & 910015 (Excel 导入直通)
(912037, 910014, 'FUND-20260914-014', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交基金调库申请', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY)),
(912054, 910014, 'FUND-20260914-014', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 15 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(912055, 910014, 'FUND-20260914-014', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(912056, 910014, 'FUND-20260914-014', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'auto_process', NULL, NULL, 'auto_process', '自动通过', DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY), DATE_SUB(NOW(), INTERVAL 14 DAY)),
(912038, 910015, 'FUND-EXCEL-015', 12502, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '5', '研究员4', 'submit', 'Excel导入提交', DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY), DATE_SUB(NOW(), INTERVAL 18 DAY)),
-- 910016 (TFUND001 停在 O32 人工审批待办，候选人为研究总监1/2/3即17/18/19)
(912039, 910016, 'FUND-TEMP-016', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交临时代码基金调库申请', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY)),
(912040, 910016, 'FUND-TEMP-016', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '5', '研究员4', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(912041, 910016, 'FUND-TEMP-016', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '总监审批通过', DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
(912042, 910016, 'FUND-TEMP-016', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'pending', '18', '研究总监2', NULL, NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), NULL, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY)),
-- 910017 (TFUND002 已通过 O32 人工审批并入池)
(912043, 910017, 'FUND-TEMP-017', 12102, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '2', '研究员1', 'submit', '提交临时代码基金调库申请', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY)),
(912044, 910017, 'FUND-TEMP-017', 12103, 'n103', '研究员B复核', 'approval', 'preempt', 3, 'approve', '3', '研究员2', 'approve', '复核通过', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY)),
(912045, 910017, 'FUND-TEMP-017', 12105, 'n105', '研究总监审批', 'approval', 'preempt', 5, 'approve', '17', '研究总监1', 'approve', '审批通过', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY)),
(912046, 910017, 'FUND-TEMP-017', 12106, 'n106', 'O32自动审批', 'approval', 'o32', 6, 'approve', '18', '研究总监2', 'approve', '临时代码O32人工确认通过', DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY), DATE_SUB(NOW(), INTERVAL 4 DAY)),
-- 910018 (清空目标池直通)
(912047, 910018, 'FUND-CLEAR-018', 12802, 'n102', '研究员A发起', 'approval', 'initiator', 2, 'submit', '1', '管理员', 'submit', '清空目标池直通提交', DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 7 DAY));

-- ----------------------------------------------------------------------------
-- 基金调库信息快照样例（仅单笔手工/联动/互斥日志写快照；批量/Excel/清空不写快照）
-- 注：对部分历史单笔记录构造略不同于最新主档的“提交时净值/规模”以直观验证历史快照冻结效果
-- ----------------------------------------------------------------------------
INSERT INTO `ip_adjust_fund_snapshot` (
    `adjust_log_id`, `submitter_id`, `submit_time`, `fund_code`, `fund_name`, `fund_short_name`,
    `security_type`, `security_status`, `market_code`, `currency_code`, `establishment_date`,
    `list_date`, `delist_date`, `fund_company_code`, `fund_company_name`, `is_h`, `is_hksc`,
    `latest_nav`, `fund_manager_names`, `fund_administrator`, `fund_custodian`, `accumulated_nav`,
    `investment_style`, `trade_price`, `issue_scale`, `issue_term`, `daily_ten_thousand_income`,
    `seven_day_annualized_yield`, `latest_scale`, `previous_close_price`, `premium_discount_rate`,
    `data_date`, `is_deleted`, `crte_time`, `updt_time`
)
SELECT l.`id`, l.`adjuster_id`, l.`submit_time`, f.`fund_code`, f.`fund_name`, f.`fund_short_name`,
       f.`security_type`, f.`security_status`, f.`market_code`, f.`currency_code`, f.`establishment_date`,
       f.`list_date`, f.`delist_date`, f.`fund_company_code`, f.`fund_company_name`, f.`is_h`, f.`is_hksc`,
       CASE WHEN l.`id` IN (910002, 910003) THEN 1.482000
            WHEN l.`id` IN (910007, 910008) THEN 1.795000
            ELSE f.`latest_nav` END,
       f.`fund_manager_names`, f.`fund_administrator`, f.`fund_custodian`, f.`accumulated_nav`,
       f.`investment_style`, f.`trade_price`, f.`issue_scale`, f.`issue_term`, f.`daily_ten_thousand_income`,
       f.`seven_day_annualized_yield`,
       CASE WHEN l.`id` IN (910002, 910003) THEN 41.2000
            WHEN l.`id` IN (910007, 910008) THEN 85.0000
            ELSE f.`latest_scale` END,
       f.`previous_close_price`, f.`premium_discount_rate`,
       f.`data_date`, 0, l.`crte_time`, l.`updt_time`
FROM `ip_adjust_log_fund` l
INNER JOIN `rrs_fundinfo` f ON f.`fund_code` = l.`fund_code` AND f.`is_deleted` = 0
WHERE l.`adjust_type` IN ('手工调整', '联动调整', '互斥调整')
ORDER BY l.`id` ASC;

-- ----------------------------------------------------------------------------
-- 我的基金自选样例（幂等追加，不清空或覆盖现有债券/股票收藏；含 40 位超长代码基金）
-- ----------------------------------------------------------------------------
INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'FUND002.SZ', 'lof_fund', 'SZSE', '2', 'use', '基金自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'FUND002.SZ' AND `user_id` = '2' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'FUND006.SH', 'etf_fund', 'SSE', '2', 'use', '基金自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'FUND006.SH' AND `user_id` = '2' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'FUND010.SZ', 'lof_fund', 'SZSE', '5', 'use', '基金自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'FUND010.SZ' AND `user_id` = '5' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'FUND_LONG_DEMO_CODE_2026_EXTENDED_001.OF', 'open_fund', 'OTC', '1', 'use', '超长代码基金自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'FUND_LONG_DEMO_CODE_2026_EXTENDED_001.OF' AND `user_id` = '1' AND `status` = 'use'
);

INSERT INTO `my_security_pool` (
    `security_code`, `security_type`, `market`, `user_id`, `status`, `remark`, `create_time`,
    `update_time`
)
SELECT 'FUND002.SZ', 'lof_fund', 'SZSE', '1', 'use', '管理员在池基金自选演示', NOW(), NOW()
WHERE NOT EXISTS
(
    SELECT 1 FROM `my_security_pool`
    WHERE `security_code` = 'FUND002.SZ' AND `user_id` = '1' AND `status` = 'use'
);

-- ----------------------------------------------------------------------------
-- 基金调库报告附件绑定样例（6 条）
-- ----------------------------------------------------------------------------
INSERT INTO `sys_attachment` (
    `table_name`, `main_id`, `attachment_category`, `file_type`, `original_file_name`,
    `new_file_name`, `file_size`, `content_type`, `full_url`, `file_name`, `uploader_id`,
    `is_deleted`, `crte_time`, `updt_time`
) VALUES
('ip_adjust_log_fund', 910003, 'fund_report_in', 'pdf', '成长LOF核心池入池内部评估报告.pdf', 'report_file_in_fund_002.pdf', 1350000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260912/report_file_in_fund_002.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_fund', 910008, 'fund_report_in', 'pdf', '红利低波ETF内部出池复盘报告.pdf', 'report_file_in_fund_006.pdf', 1120000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260916/report_file_in_fund_006.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_fund', 910012, 'fund_report_hand', 'pdf', '消费优选LOF多策略入池研究报告.pdf', 'fund_report_hand_910012.pdf', 1080000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260910/fund_report_hand_910012.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_fund', 910014, 'fund_report_in', 'pdf', '消费优选LOF核心池内部评估报告.pdf', 'report_file_in_fund_010.pdf', 1240000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/report_file_in_fund_010.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_fund', 910016, 'fund_report_in', 'pdf', '拟发科创混合临时基金内部预研报告.pdf', 'report_file_in_tfund_001.pdf', 890000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/report_file_in_tfund_001.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_fund', 910017, 'fund_report_hand', 'pdf', '拟发沪港深红利临时基金预研报告.pdf', 'fund_report_hand_910017.pdf', 920000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/fund_report_hand_910017.pdf', '2', 0, NOW(), NOW());
