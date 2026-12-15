-- ============================================================
-- znty-rrs 基金基础信息表演示数据
-- MySQL version: 8.0.33
-- 说明：
--   1. 本脚本仅维护 rrs_fundinfo 演示数据（20 条）
--   2. 覆盖五类基金品种（etf/lof/open/qdii/closed）、四类市场（SSE/SZSE/OTC/HKEX）、
--      三类币种（CNY/HKD/USD）、四类证券状态（L/N/D/U）、货币基金万份收益/七日年化、
--      零值/空值边界、超长代码（>32位）、临时基金占位主档及无调库历史的洁净转正候选基金
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 清空业务表
-- ----------------------------------------------------------------------------
-- 清空基金基础信息表
TRUNCATE TABLE `rrs_fundinfo`;

-- ----------------------------------------------------------------------------
-- 基金基础信息样例（20 条）
-- ----------------------------------------------------------------------------
INSERT INTO `rrs_fundinfo` (
    `fund_code`, `fund_name`, `fund_short_name`, `security_type`, `security_status`, `market_code`,
    `currency_code`, `establishment_date`, `list_date`, `delist_date`, `fund_company_code`,
    `fund_company_name`, `is_h`, `is_hksc`, `latest_nav`, `fund_manager_names`,
    `fund_administrator`, `fund_custodian`, `accumulated_nav`, `investment_style`, `trade_price`,
    `issue_scale`, `issue_term`, `daily_ten_thousand_income`, `seven_day_annualized_yield`,
    `latest_scale`, `previous_close_price`, `premium_discount_rate`, `data_date`, `source_system`,
    `security_source`, `memo`, `is_deleted`, `crte_time`, `updt_time`
) VALUES
('FUND001.SH', '沪深300交易型开放式指数基金', '沪深300ETF', 'etf_fund', 'L', 'SSE', 'CNY', '2012-05-04', '2012-05-28', NULL, 'FC001', '兴盛基金管理有限公司', 0, 0, 4.215600, '张明,李华', '兴盛基金管理有限公司', '华东商业银行股份有限公司', 4.850000, '指数型', 4.230000, 100.0000, '不定期', NULL, NULL, 328.4500, 4.220000, 0.341585, '2026-09-21', 'DEMO', 'official', '上交所场内ETF，存在00在途流程，用于测试同池组在途冲突校验', 0, NOW(), NOW()),
('FUND002.SZ', '成长主题上市开放式基金', '成长LOF', 'lof_fund', 'L', 'SZSE', 'CNY', '2015-03-10', '2015-04-01', NULL, 'FC002', '恒泰资产管理有限公司', 0, 0, 1.563200, '陈静', '恒泰资产管理有限公司', '华南股份制银行股份有限公司', 2.103400, '成长型', 1.550000, 30.0000, '不定期', NULL, NULL, 45.3300, 1.545000, -0.844421, '2026-09-21', 'DEMO', 'official', '深交所场内LOF，在146核心池处于30天冻结期内，且在151满容池', 0, NOW(), NOW()),
('FUND003.OF', '稳健收益开放式证券投资基金', '稳健收益', 'open_fund', 'L', 'OTC', 'CNY', '2018-06-15', NULL, NULL, 'FC003', '华盈公募基金管理有限公司', 0, 0, 1.000000, '王强,赵敏', '华盈公募基金管理有限公司', '中州国有商业银行股份有限公司', 1.234500, '货币型', NULL, 50.0000, '不定期', 0.532100, 1.854000, 126.7800, NULL, NULL, '2026-09-21', 'DEMO', 'official', '场外货币基金，存在11驳回待修改流程；调入157仅场内池可测市场不匹配', 0, NOW(), NOW()),
('FUND004.HK', '香港市场交易型开放式基金', '香港ETF', 'qdii_fund', 'L', 'HKEX', 'HKD', '2020-08-20', '2020-09-01', NULL, 'FC004', '远洋国际基金管理有限公司', 1, 1, 12.345000, '周宇,林峰', '远洋国际基金管理有限公司', '港城托管银行有限公司', 15.678000, '指数型', 12.420000, 25.0000, '不定期', NULL, NULL, 86.3200, 12.380000, 0.607534, '2026-09-21', 'DEMO', 'official', '港交所港股通QDII基金，可测港币展示及市场限制', 0, NOW(), NOW()),
('FUND005.SH', '已终止封闭式证券投资基金', '封闭基金', 'closed_fund', 'D', 'SSE', 'CNY', '2008-01-10', '2008-02-01', '2024-12-31', 'FC005', '安和证券投资基金管理有限公司', 0, 0, 1.225000, '刘洋', '安和证券投资基金管理有限公司', '安信证券托管有限公司', 3.650000, '平衡型', 1.220000, 20.0000, '15年', NULL, NULL, 0.0000, 1.218000, -0.408163, '2024-12-31', 'DEMO', 'official', '已终止(D)状态基金，用于测试非L状态拦截', 0, NOW(), NOW()),
('FUND006.SH', '红利低波交易型开放式指数基金', '红利低波ETF', 'etf_fund', 'L', 'SSE', 'CNY', '2019-04-18', '2019-05-10', NULL, 'FC001', '兴盛基金管理有限公司', 0, 0, 1.886000, '张明,孙颖', '兴盛基金管理有限公司', '华东商业银行股份有限公司', 2.412000, '价值型', 1.891000, 42.0000, '不定期', NULL, NULL, 92.6000, 1.880000, 0.265111, '2026-09-21', 'DEMO', 'official', '对应TFUND005转正目标正式基金；已在145基础池、146核心池(过冻结期)及151满容池', 0, NOW(), NOW()),
('FUND007.SZ', '量化增强混合型上市开放式基金', '量化增强LOF', 'lof_fund', 'L', 'SZSE', 'CNY', '2021-01-12', '2021-02-05', NULL, 'FC002', '恒泰资产管理有限公司', 0, 0, 1.142000, '陈静,周涛', '恒泰资产管理有限公司', '华南股份制银行股份有限公司', 1.385000, '平衡型', 1.139000, 18.0000, '不定期', NULL, NULL, 28.9000, 1.140000, -0.262697, '2026-09-21', 'DEMO', 'official', '已在158禁止控制2000池，调入145基础池可触发硬性in_restrict限制', 0, NOW(), NOW()),
('FUND008.SH', '中证500交易型开放式指数基金', '中证500ETF', 'etf_fund', 'L', 'SSE', 'CNY', '2016-09-20', '2016-10-18', NULL, 'FC001', '兴盛基金管理有限公司', 0, 0, 6.128000, '李华', '兴盛基金管理有限公司', '华东商业银行股份有限公司', 6.842000, '指数型', 6.135000, 65.0000, '不定期', NULL, NULL, 185.2000, 6.110000, 0.114230, '2026-09-21', 'DEMO', 'official', '洁净正式基金（无任何历史调库记录），可直接用于临时代码转正或自由调入测试', 0, NOW(), NOW()),
('FUND009.OF', '兴业现金增利货币市场基金', '现金增利货币', 'open_fund', 'L', 'OTC', 'CNY', '2017-11-08', NULL, NULL, 'FC003', '华盈公募基金管理有限公司', 0, 0, 1.000000, '赵敏', '华盈公募基金管理有限公司', '中州国有商业银行股份有限公司', 1.198000, '货币型', NULL, 80.0000, '不定期', 0.489200, 1.725000, 215.4000, NULL, NULL, '2026-09-21', 'DEMO', 'official', '洁净场外货币基金（无历史调库记录），可直接用于临时代码转正或评分/开放日测试', 0, NOW(), NOW()),
('FUND010.SZ', '消费优选上市开放式证券投资基金', '消费优选LOF', 'lof_fund', 'L', 'SZSE', 'CNY', '2020-03-25', '2020-04-20', NULL, 'FC002', '恒泰资产管理有限公司', 0, 0, 1.325000, '林岚', '恒泰资产管理有限公司', '华南股份制银行股份有限公司', 1.612000, '成长型', 1.321000, 22.0000, '不定期', NULL, NULL, 36.8000, 1.318000, -0.301887, '2026-09-21', 'DEMO', 'official', '已在159禁止控制ST池与146核心池，可测试153弹性限制及159调出互斥阻断', 0, NOW(), NOW()),
('FUND011.SZ', '零规模零溢价边界封闭式基金', '零值边界基金', 'closed_fund', 'L', 'SZSE', 'CNY', '2022-07-01', '2022-07-18', NULL, 'FC005', '安和证券投资基金管理有限公司', 0, 0, 0.000000, '刘洋', '安和证券投资基金管理有限公司', '安信证券托管有限公司', 0.000000, '平衡型', 0.000000, 0.0000, '3年', NULL, NULL, 0.0000, 0.000000, 0.000000, '2026-09-21', 'DEMO', 'official', '全零数值边界样例，用于验证页面零值不被误判为空值', 0, NOW(), NOW()),
('FUND012.OF', '全球科技美元QDII开放式基金', '全球科技QDII', 'qdii_fund', 'L', 'OTC', 'USD', '2023-02-14', NULL, NULL, 'FC004', '远洋国际基金管理有限公司', 0, 0, NULL, NULL, '远洋国际基金管理有限公司', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, '2026-09-21', 'DEMO', 'official', '美元币种且缺净值/缺规模/缺经理空值边界样例', 0, NOW(), NOW()),
('FUND013.OF', '待成立债券型开放式基金', '待成立债基', 'open_fund', 'N', 'OTC', 'CNY', '2027-01-15', NULL, NULL, 'FC003', '华盈公募基金管理有限公司', 0, 0, NULL, '王强', '华盈公募基金管理有限公司', '中州国有商业银行股份有限公司', NULL, '债券型', NULL, 15.0000, '不定期', NULL, NULL, NULL, NULL, NULL, '2026-09-21', 'DEMO', 'official', '待成立(N)状态基金，用于验证基金状态展示与边界场景', 0, NOW(), NOW()),
('FUND014.OF', '未知状态开放式测试基金', '未知状态基金', 'open_fund', 'U', 'OTC', 'CNY', '2024-05-01', NULL, NULL, 'FC003', '华盈公募基金管理有限公司', 0, 0, 1.052000, '王强', '华盈公募基金管理有限公司', '中州国有商业银行股份有限公司', 1.089000, '平衡型', NULL, 10.0000, '不定期', NULL, NULL, 12.3000, NULL, NULL, '2026-09-21', 'DEMO', 'official', '未知(U)状态基金，用于验证基金状态展示与边界场景', 0, NOW(), NOW()),
('FUND_LONG_DEMO_CODE_2026_EXTENDED_001.OF', '超长代码兼容测试开放式证券投资基金', '超长代码基金', 'open_fund', 'L', 'OTC', 'CNY', '2025-01-15', NULL, NULL, 'FC003', '华盈公募基金管理有限公司', 0, 0, 1.268000, '赵敏', '华盈公募基金管理有限公司', '中州国有商业银行股份有限公司', 1.312000, '成长型', NULL, 12.0000, '不定期', NULL, NULL, 24.6000, NULL, NULL, '2026-09-21', 'DEMO', 'official', '40位超长基金代码样本，验证fund_code及my_security_pool.security_code(100)兼容', 0, NOW(), NOW()),
('TFUND001', '拟发科创混合', '拟发科创混合', 'open_fund', 'L', 'OTC', 'CNY', '2026-10-30', NULL, NULL, NULL, NULL, 0, 0, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'MANUAL', 'temporary', '在途审批(O32人工待办)的临时基金，用于测试O32人工审核与在途转正同步更新快照', 0, NOW(), NOW()),
('TFUND002', '拟发沪港深红利', '拟发沪港深红利', 'etf_fund', 'L', 'SSE', 'CNY', '2026-11-15', NULL, NULL, NULL, NULL, 0, 0, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'MANUAL', 'temporary', '已在145基础池的临时基金，用于测试在池临时代码转正（临时出+正式入）', 0, NOW(), NOW()),
('TFUND003', '拟发绿债指数', '拟发绿债指数', 'open_fund', 'L', 'OTC', 'CNY', '2026-12-20', NULL, NULL, NULL, NULL, 0, 0, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'MANUAL', 'temporary', '无任何调库引用的临时基金（含预计发行日期），可直接测试物理删除/取消发行/新发起', 0, NOW(), NOW()),
('TFUND004', '已取消临时基', '已取消临时基', 'lof_fund', 'D', 'SZSE', 'CNY', '2026-08-15', NULL, NULL, NULL, NULL, 0, 0, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'MANUAL', 'temporary', '已取消发行的临时占位主档(D)，对应rrs_temp_fund_code.status=cancelled', 0, NOW(), NOW()),
('TFUND005', '拟发红利低波ETF', '拟发红利低波ETF', 'etf_fund', 'D', 'SSE', 'CNY', '2026-07-01', NULL, NULL, NULL, NULL, 0, 0, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 'MANUAL', 'temporary', '已转正为FUND006.SH并停用的临时占位主档(D)，对应rrs_temp_fund_code.status=updated', 0, NOW(), NOW());
