-- ============================================================
-- znty-rrs 系统附件关联表 - 演示数据脚本
-- MySQL version: 8.0.33
-- 说明：报告与附件的证券/主体代码对齐 rrs_securityinfo、t_inv_company；
--       报告 security_type 使用证券大类编码
--       ip_adjust_log 附件 main_id 对齐调库日志 1/2/3/7
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 清空业务表
-- ----------------------------------------------------------------------------
-- 清空外部报告库表
TRUNCATE TABLE `rrs_report_out`;
-- 清空内部报告库表
TRUNCATE TABLE `rrs_report_in`;
-- 清空系统附件关联表
TRUNCATE TABLE `sys_attachment`;

-- ----------------------------------------------------------------------------
-- 内部报告库样例（21 条）
-- ----------------------------------------------------------------------------
INSERT INTO `rrs_report_in` (
    `author_name`, `report_title`, `report_type`, `security_code`, `company_code`, `security_type`,
    `data_source`, `is_deleted`, `crte_time`, `updt_time`
) VALUES
('张明远', '交投中票入库分析报告', 'bond_in_report', 'MTN001.IB', 'C10001', 'bond', 'uploaded', 0, '2026-05-08 09:00:00', '2026-05-08 09:00:00'),
('李思涵', '交投信用债入库报告', 'bond_in_report', 'XYB001.IB', 'C10001', 'bond', 'uploaded', 0, '2026-05-12 14:20:00', '2026-05-12 14:20:00'),
('王建强', '某资ABS二级库跟踪报告', 'bond_in_report', '108008901.IB', 'C10008', 'bond', 'uploaded', 0, '2026-05-15 11:15:00', '2026-05-15 11:15:00'),
('赵晓峰', '能源公司债入库报告', 'bond_in_report', 'GSB001.SH', 'C10003', 'bond', 'uploaded', 0, '2026-05-22 15:10:00', '2026-05-22 15:10:00'),
('陈雨欣', '地产短融风险跟踪报告', 'bond_out_report', 'CP001.IB', 'C10005', 'bond', 'migrated', 0, '2026-05-25 13:35:00', '2026-05-25 13:35:00'),
('刘志伟', '科技可转债跟踪报告', 'bond_in_report', 'CB001.SH', 'C10007', 'bond', 'uploaded', 0, '2026-05-27 10:00:00', '2026-05-27 10:00:00'),
('周明华', '交投集团主体信用风险专项报告', 'other_report', 'C10001', 'C10001', 'company', 'migrated', 0, '2026-05-29 13:30:00', '2026-05-29 13:30:00'),
('测试用户', '已删除内部报告测试数据', 'other_report', 'MTN001.IB', 'C10001', 'bond', 'uploaded', 1, '2026-06-15 09:00:00', '2026-06-15 09:00:00'),
-- 基金内部报告样例（ID 9~14，用于测试基金 internal/any 研报限制）
('研究员1', '沪深300ETF内部投资价值分析报告', 'fund_in_report', 'FUND001.SH', NULL, 'fund', 'uploaded', 0, '2026-09-10 09:00:00', '2026-09-10 09:00:00'),
('研究员1', '成长LOF核心池入池内部评估报告', 'fund_in_report', 'FUND002.SZ', NULL, 'fund', 'uploaded', 0, '2026-09-12 10:30:00', '2026-09-12 10:30:00'),
('研究员4', '稳健收益货币基金内部跟踪报告', 'fund_in_report', 'FUND003.OF', NULL, 'fund', 'uploaded', 0, '2026-09-14 14:00:00', '2026-09-14 14:00:00'),
('研究员1', '红利低波ETF内部出池复盘报告', 'fund_out_report', 'FUND006.SH', NULL, 'fund', 'uploaded', 0, '2026-09-16 11:00:00', '2026-09-16 11:00:00'),
('研究员1', '中证500ETF内部入池调研报告', 'fund_in_report', 'FUND008.SH', NULL, 'fund', 'uploaded', 0, '2026-09-18 15:20:00', '2026-09-18 15:20:00'),
('研究员4', '拟发科创混合临时基金内部预研报告', 'fund_in_report', 'TFUND001', NULL, 'fund', 'uploaded', 0, '2026-09-19 09:40:00', '2026-09-19 09:40:00'),
-- 股票内部报告样例（ID 15~20，用于测试股票 internal/any 研报限制）
('研究员1', '晨曦林业内部深度入库报告', 'stock_in_report', 'STOCK001.SH', NULL, 'stock', 'uploaded', 0, '2026-09-20 09:30:00', '2026-09-20 09:30:00'),
('研究员4', '海蓝渔业核心库内部补充报告', 'stock_in_report', 'STOCK002.SZ', NULL, 'stock', 'uploaded', 0, '2026-09-21 10:15:00', '2026-09-21 10:15:00'),
('研究员1', '远景科技软件行业内部研究报告', 'stock_in_report', 'STOCK003.SH', NULL, 'stock', 'uploaded', 0, '2026-09-22 14:10:00', '2026-09-22 14:10:00'),
('权益1', '仁和医药核心管线内部入库报告', 'stock_in_report', 'STOCK016.SZ', NULL, 'stock', 'uploaded', 0, '2026-09-24 11:20:00', '2026-09-24 11:20:00'),
('研究员1', '智云科技云计算内部研究报告', 'stock_in_report', 'STOCK017.SH', NULL, 'stock', 'uploaded', 0, '2026-09-25 16:00:00', '2026-09-25 16:00:00'),
('研究员4', '安宁能源核心库出池内部评估报告', 'stock_out_report', 'STOCK010.SH', NULL, 'stock', 'uploaded', 0, '2026-09-26 13:45:00', '2026-09-26 13:45:00'),
('研究员1', '消费优选LOF核心池内部评估报告', 'fund_in_report', 'FUND010.SZ', NULL, 'fund', 'uploaded', 0, '2026-09-19 10:30:00', '2026-09-19 10:30:00');

-- ----------------------------------------------------------------------------
-- 外部报告库样例（18 条）
-- ----------------------------------------------------------------------------
INSERT INTO `rrs_report_out` (
    `author_name`, `source_org_name`, `report_title`, `report_type`, `security_code`,
    `company_code`, `security_type`, `data_source`, `is_deleted`, `crte_time`, `updt_time`
) VALUES
('中金证券', '中金证券', '交投中票外部跟踪报告', 'bond_in_report', 'MTN001.IB', 'C10001', 'bond', 'migrated', 0, '2026-05-28 10:05:00', '2026-05-28 10:05:00'),
('中信证券', '中信证券', '交投信用债外部入库报告', 'bond_in_report', 'XYB001.IB', 'C10001', 'bond', 'migrated', 0, '2026-06-01 09:25:00', '2026-06-01 09:25:00'),
('华泰证券', '华泰证券', '交通基础设施主体研究报告', 'other_report', 'C10001', 'C10001', 'company', 'uploaded', 0, '2026-06-03 14:00:00', '2026-06-03 14:00:00'),
('联合资信', '联合资信', '某资ABS信用跟踪报告', 'bond_in_report', '108008901.IB', 'C10008', 'bond', 'uploaded', 0, '2026-06-05 16:30:00', '2026-06-05 16:30:00'),
('标准普尔', '标准普尔', '地产公司主体风险评估报告', 'other_report', 'C10005', 'C10005', 'company', 'migrated', 0, '2026-06-08 11:20:00', '2026-06-08 11:20:00'),
('招商证券', '招商证券', '科技可转债外部研究报告', 'bond_in_report', 'CB001.SH', 'C10007', 'bond', 'uploaded', 0, '2026-06-10 15:45:00', '2026-06-10 15:45:00'),
('申万宏源', '申万宏源', '国贸资产证券化配置报告', 'bond_in_report', 'ABN002.IB', 'C10009', 'bond', 'migrated', 0, '2026-06-12 10:50:00', '2026-06-12 10:50:00'),
('测试机构', '测试机构', '已删除外部报告测试数据', 'other_report', 'MTN001.IB', 'C10001', 'bond', 'uploaded', 1, '2026-06-15 09:00:00', '2026-06-15 09:00:00'),
-- 基金外部报告样例（ID 9~13）
('海通基金研究', '海通证券', '沪深300ETF外部业绩归因报告', 'fund_in_report', 'FUND001.SH', NULL, 'fund', 'migrated', 0, '2026-09-11 10:00:00', '2026-09-11 10:00:00'),
('招商基金研究', '招商证券', '成长LOF外部基金经理尽调报告', 'fund_in_report', 'FUND002.SZ', NULL, 'fund', 'uploaded', 0, '2026-09-13 11:20:00', '2026-09-13 11:20:00'),
('天相投顾', '天相投顾', '稳健收益货币基金流动性评估报告', 'fund_in_report', 'FUND003.OF', NULL, 'fund', 'migrated', 0, '2026-09-15 15:00:00', '2026-09-15 15:00:00'),
('中金研究', '中金证券', '香港ETF港股通配置外部报告', 'fund_in_report', 'FUND004.HK', NULL, 'fund', 'uploaded', 0, '2026-09-17 09:50:00', '2026-09-17 09:50:00'),
('晨星研究', '晨星资讯', '中证500ETF外部风险收益评价报告', 'other_report', 'FUND008.SH', NULL, 'fund', 'uploaded', 0, '2026-09-19 14:30:00', '2026-09-19 14:30:00'),
-- 股票外部报告样例（ID 14~18）
('中信证券', '中信证券', '晨曦林业外部买入评级研报', 'stock_in_report', 'STOCK001.SH', NULL, 'stock', 'migrated', 0, '2026-09-21 09:00:00', '2026-09-21 09:00:00'),
('华泰证券', '华泰证券', '港湾医药港股外部跟踪研报', 'stock_in_report', 'STOCK005.HK', NULL, 'stock', 'uploaded', 0, '2026-09-22 11:10:00', '2026-09-22 11:10:00'),
('广发证券', '广发证券', '仁和医药创新药管线外部研报', 'stock_in_report', 'STOCK016.SZ', NULL, 'stock', 'uploaded', 0, '2026-09-24 14:25:00', '2026-09-24 14:25:00'),
('国泰君安', '国泰君安', '智云科技AI算力外部深度研报', 'stock_in_report', 'STOCK017.SH', NULL, 'stock', 'migrated', 0, '2026-09-25 16:40:00', '2026-09-25 16:40:00'),
('高盛研究', '高盛亚洲', '维港医药港股出海外部点评', 'other_report', 'STOCK020.HK', NULL, 'stock', 'uploaded', 0, '2026-09-27 10:05:00', '2026-09-27 10:05:00');

-- ----------------------------------------------------------------------------
-- 系统附件关联样例（8 条）
-- ----------------------------------------------------------------------------
INSERT INTO `sys_attachment` (
    `table_name`, `main_id`, `attachment_category`, `file_type`, `original_file_name`,
    `new_file_name`, `file_size`, `content_type`, `full_url`, `file_name`, `uploader_id`,
    `is_deleted`, `crte_time`, `updt_time`
) VALUES
('ip_adjust_log', 1, 'credit_report_hand', 'pdf', 'report_mtn001.pdf', 'credit_report_20260301090000_1.pdf', 1536000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260301/credit_report_20260301090000_1.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 1, 'material_hand', 'pdf', 'material_mtn001.pdf', 'material_20260301090000_1.pdf', 512000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260301/material_20260301090000_1.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 2, 'credit_report_hand', 'pdf', 'report_xyb001.pdf', 'credit_report_20260302100000_2.pdf', 2048000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260302/credit_report_20260302100000_2.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 2, 'material_hand', 'pdf', 'material_xyb001.pdf', 'material_20260302100000_2.pdf', 768000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260302/material_20260302100000_2.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 3, 'credit_report_hand', 'pdf', 'report_abs001.pdf', 'credit_report_20260303160000_3.pdf', 1024000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260303/credit_report_20260303160000_3.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 3, 'material_hand', 'pdf', 'material_abs001.pdf', 'material_20260303160000_3.pdf', 614400, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260303/material_20260303160000_3.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 7, 'credit_report_hand', 'pdf', 'report_crmw001.pdf', 'credit_report_20260301093000_7.pdf', 1843200, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260301/credit_report_20260301093000_7.pdf', '1', 0, NOW(), NOW()),
('ip_adjust_log', 7, 'material_hand', 'pdf', 'material_crmw001.pdf', 'material_20260301093000_7.pdf', 409600, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260301/material_20260301093000_7.pdf', '1', 0, NOW(), NOW());

-- ----------------------------------------------------------------------------
-- 系统附件关联样例（38 条）
-- ----------------------------------------------------------------------------
INSERT INTO `sys_attachment` (
    `table_name`, `main_id`, `attachment_category`, `file_type`, `original_file_name`,
    `new_file_name`, `file_size`, `content_type`, `full_url`, `file_name`, `uploader_id`,
    `is_deleted`, `crte_time`, `updt_time`
) VALUES
('rrs_report_in', 1, 'report_in', 'pdf', '交投中票入库分析报告.pdf', 'report_file_in_20260508090000_1.pdf', 1536000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260508/report_file_in_20260508090000_1.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 2, 'report_in', 'pdf', '交投信用债入库报告.pdf', 'report_file_in_20260512142000_2.pdf', 2048000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260512/report_file_in_20260512142000_2.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 3, 'report_in', 'pdf', '某资ABS二级库跟踪报告.pdf', 'report_file_in_20260515111500_3.pdf', 1843200, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260515/report_file_in_20260515111500_3.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 4, 'report_in', 'pdf', '能源公司债入库报告.pdf', 'report_file_in_20260522151000_4.pdf', 1433600, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260522/report_file_in_20260522151000_4.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 5, 'report_in', 'pdf', '地产短融风险跟踪报告.pdf', 'report_file_in_20260525133500_5.pdf', 1320960, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260525/report_file_in_20260525133500_5.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 6, 'report_in', 'pdf', '科技可转债跟踪报告.pdf', 'report_file_in_20260527100000_6.pdf', 1740800, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260527/report_file_in_20260527100000_6.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 7, 'report_in', 'pdf', '交投集团主体信用风险专项报告.pdf', 'report_file_in_20260529133000_7.pdf', 1126400, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260529/report_file_in_20260529133000_7.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 1, 'report_out', 'pdf', '交投中票外部跟踪报告.pdf', 'report_file_out_20260528100500_1.pdf', 1638400, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260528/report_file_out_20260528100500_1.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 2, 'report_out', 'pdf', '交投信用债外部入库报告.pdf', 'report_file_out_20260601092500_2.pdf', 1945600, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260601/report_file_out_20260601092500_2.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 3, 'report_out', 'pdf', '交通基础设施主体研究报告.pdf', 'report_file_out_20260603140000_3.pdf', 1228800, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260603/report_file_out_20260603140000_3.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 4, 'report_out', 'pdf', '某资ABS信用跟踪报告.pdf', 'report_file_out_20260605163000_4.pdf', 2150400, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260605/report_file_out_20260605163000_4.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 5, 'report_out', 'pdf', '地产公司主体风险评估报告.pdf', 'report_file_out_20260608112000_5.pdf', 1843200, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260608/report_file_out_20260608112000_5.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 6, 'report_out', 'pdf', '科技可转债外部研究报告.pdf', 'report_file_out_20260610154500_6.pdf', 1761280, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260610/report_file_out_20260610154500_6.pdf', '1', 0, NOW(), NOW()),
('rrs_report_in', 2, 'report_in', 'pdf', '交投信用债补充分析.pdf', 'report_file_in_20260512142000_2_supplement.pdf', 102400, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260512/report_file_in_20260512142000_2_supplement.pdf', '1', 0, NOW(), NOW()),
('rrs_report_out', 7, 'report_out', 'pdf', '国贸ABN配置报告.pdf', 'report_file_out_20260612105000_7.pdf', 1515520, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260612/report_file_out_20260612105000_7.pdf', '1', 0, NOW(), NOW()),
-- 基金与股票内外报告配套 PDF 附件（供报告选择器勾选与预览）
('rrs_report_in', 9, 'report_in', 'pdf', '沪深300ETF内部投资价值分析报告.pdf', 'report_file_in_fund_001.pdf', 1280000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260910/report_file_in_fund_001.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 10, 'report_in', 'pdf', '成长LOF核心池入池内部评估报告.pdf', 'report_file_in_fund_002.pdf', 1350000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260912/report_file_in_fund_002.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 11, 'report_in', 'pdf', '稳健收益货币基金内部跟踪报告.pdf', 'report_file_in_fund_003.pdf', 980000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260914/report_file_in_fund_003.pdf', '5', 0, NOW(), NOW()),
('rrs_report_in', 12, 'report_in', 'pdf', '红利低波ETF内部出池复盘报告.pdf', 'report_file_in_fund_006.pdf', 1120000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260916/report_file_in_fund_006.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 13, 'report_in', 'pdf', '中证500ETF内部入池调研报告.pdf', 'report_file_in_fund_008.pdf', 1410000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260918/report_file_in_fund_008.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 14, 'report_in', 'pdf', '拟发科创混合临时基金内部预研报告.pdf', 'report_file_in_tfund_001.pdf', 890000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/report_file_in_tfund_001.pdf', '5', 0, NOW(), NOW()),
('rrs_report_in', 15, 'report_in', 'pdf', '晨曦林业内部深度入库报告.pdf', 'report_file_in_stock_001.pdf', 1520000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/report_file_in_stock_001.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 16, 'report_in', 'pdf', '海蓝渔业核心库内部补充报告.pdf', 'report_file_in_stock_002.pdf', 1180000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260921/report_file_in_stock_002.pdf', '5', 0, NOW(), NOW()),
('rrs_report_in', 17, 'report_in', 'pdf', '远景科技软件行业内部研究报告.pdf', 'report_file_in_stock_003.pdf', 1640000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260922/report_file_in_stock_003.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 18, 'report_in', 'pdf', '仁和医药核心管线内部入库报告.pdf', 'report_file_in_stock_016.pdf', 1780000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260924/report_file_in_stock_016.pdf', '11', 0, NOW(), NOW()),
('rrs_report_in', 19, 'report_in', 'pdf', '智云科技云计算内部研究报告.pdf', 'report_file_in_stock_017.pdf', 1490000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260925/report_file_in_stock_017.pdf', '2', 0, NOW(), NOW()),
('rrs_report_in', 20, 'report_in', 'pdf', '安宁能源核心库出池内部评估报告.pdf', 'report_file_in_stock_010.pdf', 1310000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260926/report_file_in_stock_010.pdf', '5', 0, NOW(), NOW()),
('rrs_report_out', 9, 'report_out', 'pdf', '沪深300ETF外部业绩归因报告.pdf', 'report_file_out_fund_001.pdf', 1420000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260911/report_file_out_fund_001.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 10, 'report_out', 'pdf', '成长LOF外部基金经理尽调报告.pdf', 'report_file_out_fund_002.pdf', 1360000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260913/report_file_out_fund_002.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 11, 'report_out', 'pdf', '稳健收益货币基金流动性评估报告.pdf', 'report_file_out_fund_003.pdf', 1050000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260915/report_file_out_fund_003.pdf', '5', 0, NOW(), NOW()),
('rrs_report_out', 12, 'report_out', 'pdf', '香港ETF港股通配置外部报告.pdf', 'report_file_out_fund_004.pdf', 1580000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260917/report_file_out_fund_004.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 13, 'report_out', 'pdf', '中证500ETF外部风险收益评价报告.pdf', 'report_file_out_fund_008.pdf', 1290000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/report_file_out_fund_008.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 14, 'report_out', 'pdf', '晨曦林业外部买入评级研报.pdf', 'report_file_out_stock_001.pdf', 1620000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260921/report_file_out_stock_001.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 15, 'report_out', 'pdf', '港湾医药港股外部跟踪研报.pdf', 'report_file_out_stock_005.pdf', 1470000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260922/report_file_out_stock_005.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 16, 'report_out', 'pdf', '仁和医药创新药管线外部研报.pdf', 'report_file_out_stock_016.pdf', 1830000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260924/report_file_out_stock_016.pdf', '11', 0, NOW(), NOW()),
('rrs_report_out', 17, 'report_out', 'pdf', '智云科技AI算力外部深度研报.pdf', 'report_file_out_stock_017.pdf', 1540000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260925/report_file_out_stock_017.pdf', '2', 0, NOW(), NOW()),
('rrs_report_out', 18, 'report_out', 'pdf', '维港医药港股出海外部点评.pdf', 'report_file_out_stock_020.pdf', 1390000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260927/report_file_out_stock_020.pdf', '11', 0, NOW(), NOW()),
('rrs_report_in', 21, 'report_in', 'pdf', '消费优选LOF核心池内部评估报告.pdf', 'report_file_in_fund_010.pdf', 1240000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/report_file_in_fund_010.pdf', '2', 0, NOW(), NOW());

-- ----------------------------------------------------------------------------
-- 基金与股票调库报告附件绑定样例（14 条）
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
('ip_adjust_log_fund', 910017, 'fund_report_hand', 'pdf', '拟发沪港深红利临时基金预研报告.pdf', 'fund_report_hand_910017.pdf', 920000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/fund_report_hand_910017.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 3, 'stock_report_in', 'pdf', '远景科技软件行业内部研究报告.pdf', 'report_file_in_stock_003.pdf', 1640000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260922/report_file_in_stock_003.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 4, 'stock_report_hand', 'pdf', '华信制造核心库入库研究报告.pdf', 'stock_report_hand_4.pdf', 1320000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260918/stock_report_hand_4.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 10, 'stock_report_in', 'pdf', '安宁能源核心库出池内部评估报告.pdf', 'report_file_in_stock_010.pdf', 1310000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260926/report_file_in_stock_010.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 11, 'stock_report_in', 'pdf', '晨曦林业内部深度入库报告.pdf', 'report_file_in_stock_001.pdf', 1520000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/report_file_in_stock_001.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 14, 'stock_report_hand', 'pdf', '缺行情林业重点库入库说明报告.pdf', 'stock_report_hand_14.pdf', 780000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260921/stock_report_hand_14.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 16, 'stock_report_in', 'pdf', '晨曦林业内部深度入库报告.pdf', 'report_file_in_stock_001.pdf', 1520000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260920/report_file_in_stock_001.pdf', '2', 0, NOW(), NOW()),
('ip_adjust_log_stock', 28, 'stock_report_hand', 'pdf', '清洁能源核心库入库研究报告.pdf', 'stock_report_hand_28.pdf', 1460000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260919/stock_report_hand_28.pdf', '5', 0, NOW(), NOW()),
('ip_adjust_log_stock', 32, 'stock_report_hand', 'pdf', '新途汽车核心库入库研究报告.pdf', 'stock_report_hand_32.pdf', 1510000, 'application/pdf', '/api/v1/attachments/downloadAttachment', '20260924/stock_report_hand_32.pdf', '2', 0, NOW(), NOW());
