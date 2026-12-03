-- ============================================================
-- znty-rrs 通用导入临时表 - 演示数据脚本
-- MySQL version: 8.0.33
-- 说明：sys_imp_tmp / sys_imp_tmp_detl / sys_imp_tmp_chk_detl 通常运行时写入，Demo 默认不灌业务数据
-- ============================================================

CREATE DATABASE IF NOT EXISTS `znty_rrs` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE `znty_rrs`;
SET NAMES utf8mb4;

-- 无演示数据（保留脚本以便 ScriptTool 成对注册）
