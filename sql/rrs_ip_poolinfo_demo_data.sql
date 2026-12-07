-- ============================================================
-- znty-rrs 携宁老系统投资池表 - 演示数据脚本
-- MySQL version: 8.0.33
-- 说明：
--   1. 基于携宁老系统（SIRM）投资池样例整理，覆盖债券（type=0）、股票（type=1）、基金（type=2）
--   2. 补齐对应父级目录节点（25/26/27/90/95/111），保证 parentid 层级关系完整
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs`
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 清空业务表
-- ----------------------------------------------------------------------------
-- 清空携宁老系统投资池表
TRUNCATE TABLE `ip_poolinfo`;

-- ----------------------------------------------------------------------------
-- 携宁老系统投资池样例（42 条）
-- ----------------------------------------------------------------------------
INSERT INTO `ip_poolinfo` (
    `objid`, `name`, `type`, `description`, `parentid`, `seqkey`, `wfmodein`, `wfmodeout`,
    `createuser`, `maxcount`, `rschdocmode`, `rschdocoutmode`, `limitedassign`, `doctypeid`,
    `exportpath`, `relatedtrade`, `stockrate`, `stockamount`, `printurl`, `limitedassignout`,
    `tempassignmode`, `stockrateglobal`, `calculateprofit`, `poolgroupid`, `frozenperiodin`,
    `industrycode`, `securityscore`, `expiredate`, `listexpiredate`, `forecastlimit`,
    `lockflag`, `industryexponent`, `opendayadjust`, `batchwfmodein`, `batchwfmodeout`,
    `ismanage`, `gradeastrict`, `createtimestamp`, `updatetimestamp`, `version`, `entityname`,
    `poolorder`, `sqlseq`, `sqlkey`, `reportcolumnids`, `pffundforecastlimit`, `removetag`,
    `wfreportin`, `wfreportout`, `poollevel`, `fundratelimit`, `hspoolname`, `easymodein`,
    `easymodeout`, `normremindlimitpoolids`, `bondpoolorder`
) VALUES
(16, '公司股票库', 1, NULL, -1, '0001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 1, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, NULL),
(17, '基础库', 1, NULL, 16, '00010001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 2, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司股票基础库', NULL, NULL, NULL, NULL),
(18, '重点库', 1, NULL, 16, '00010002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 3, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司股票重点库', NULL, NULL, NULL, NULL),
(19, '核心库', 1, NULL, 16, '00010003', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 4, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司股票核心库', NULL, NULL, NULL, NULL),
(23, '限制类股票库', 1, NULL, 16, '00010004', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 5, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司限制库', NULL, NULL, NULL, NULL),
(25, '信用债库', 0, NULL, -1, '0002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 6, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, 1),
(33, '三级库', 0, NULL, 25, '00020003', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 7, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 2),
(34, '四级库', 0, NULL, 25, '00020004', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 8, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 3),
(35, '流通受限库', 0, NULL, 25, '00020005', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 9, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 4),
(26, '中证兴业中高等级信用债指数库', 0, NULL, -1, '0003', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 10, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, 5),
(36, '一级库', 0, NULL, 26, '00030001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 11, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '中证兴业中高等级信用债指数一级库', NULL, NULL, NULL, 6),
(37, '二级库', 0, NULL, 26, '00030002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 12, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '中证兴业中高等级信用债指数二级库', NULL, NULL, NULL, 7),
(39, '四级库', 0, NULL, 26, '00030004', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 13, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '中证兴业中高等级信用债指数四级库', NULL, NULL, NULL, 8),
(27, '债券产品库', 0, NULL, -1, '0004', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 14, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, 9),
(42, '嘉兴银行1号', 0, NULL, 27, '00040001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 15, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '嘉兴银行1号一级库', NULL, NULL, NULL, 10),
(43, '稳富12号', 0, NULL, 27, '00040002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 16, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '稳富12号信用债一级库', NULL, NULL, NULL, 11),
(50, '稳富58号', 0, NULL, 27, '00040009', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 17, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '稳富58号债券产品库', NULL, NULL, NULL, 12),
(51, '兴金490号', 0, NULL, 27, '00040010', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 18, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '兴金490一级库', NULL, NULL, NULL, 13),
(84, '兴富99号', 0, NULL, 27, '00040021', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 19, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '兴富99号大库', NULL, NULL, NULL, 14),
(94, '兴富101号', 0, NULL, 27, '00040022', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 20, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '兴富101号大库', NULL, NULL, NULL, 15),
(122, '兴业稳盈', 0, NULL, 27, '00040025', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 21, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '兴业稳盈大库', NULL, NULL, NULL, 16),
(58, '白名单库', 1, NULL, -1, '0006', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 22, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, NULL),
(59, '黑名单质押库', 0, NULL, -1, '0007', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 23, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, '质押黑名单库', NULL, NULL, NULL, 17),
(111, '基金库', 2, NULL, -1, '0009', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 24, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, NULL),
(112, '中证500ETF发起式联接基础基金库', 2, NULL, 111, '000900040001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 25, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '兴业中证500ETF', NULL, NULL, NULL, NULL),
(71, '股票产品库(A股)', 1, NULL, -1, '0014', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 26, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, NULL),
(73, '兴业安保优选股票池', 1, NULL, 71, '00110002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 27, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '兴业安保优选股票池', NULL, NULL, NULL, NULL),
(77, '兴业高端制造股票池', 1, NULL, 71, '00110006', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 28, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '高端制造股票池', NULL, NULL, NULL, NULL),
(89, '数字经济优选', 1, NULL, 71, '00110012', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 29, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '数字经济股票池', NULL, NULL, NULL, NULL),
(90, '公司港股库', 1, NULL, -1, '0012', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 30, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, NULL),
(91, '港股基础库', 1, NULL, 90, '00120001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 31, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司港股基础库', NULL, NULL, NULL, NULL),
(92, '港股重点库', 1, NULL, 90, '00120002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 32, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司港股重点库', NULL, NULL, NULL, NULL),
(93, '港股核心库', 1, NULL, 90, '00120003', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 33, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '公司港股核心库', NULL, NULL, NULL, NULL),
(95, '交易对手额度库', 0, NULL, -1, '0013', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 34, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, 18),
(108, '交易对手额度十一级库', 0, NULL, 95, '00130011', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 35, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, '交易对手额度十一级库', NULL, NULL, NULL, 19),
(124, '境外债', 0, NULL, -1, '0016', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 36, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, 20),
(125, '境外债一级库', 0, NULL, 124, '00160001', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 37, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 21),
(126, '境外债二级库', 0, NULL, 124, '00160002', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 38, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 22),
(127, '境外债三级库', 0, NULL, 124, '00160003', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 39, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 23),
(128, '境外债四级库', 0, NULL, 124, '00160004', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 40, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 24),
(129, '境外债五级库', 0, NULL, 124, '00160005', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 41, NULL, NULL, NULL, 0, '0', 0, 0, 2, NULL, NULL, NULL, NULL, NULL, 25),
(130, '信用债大库(new)', 0, NULL, -1, '0017', NULL, NULL, 1, -1, 0, 0, 0, NULL, NULL, 0, NULL, NULL, NULL, 0, 0, NULL, 0, NULL, NULL, NULL, NULL, NULL, NULL, 0, 0, 0, 0, NULL, NULL, 0, NULL, '2026-05-12 09:36:46', '2026-05-12 11:35:04', 1, 'PoolInfo', 42, NULL, NULL, NULL, 0, '0', 0, 0, 1, NULL, NULL, NULL, NULL, NULL, 26);
