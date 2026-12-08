-- ============================================================
-- 债券、主库公共业务表及 AIS 关联库表 - 二级索引创建脚本
-- MySQL version: 8.0.33
-- 说明：
--   1. 覆盖 znty_rrs（债券及公共业务表）、ais_inv_analysis（AIS 投资分析库）、ais_inv_ods（AIS 投资 ODS 库）
--   2. 审计表（*_evt）当前仅写入不查询，不建二级索引以减少写入放大
--   3. 所有索引均为普通二级索引（INDEX），不建物理外键与唯一索引，业务唯一性仍由应用层维护
--   4. 仅针对高区分度业务键（证券编码、主体/发行人编码、批次号、关联 ID 等）及高频排序时间列建索引，
--      排除高重复度状态/标记/删除位及投资池 ID 等低基数字段
--   5. 每条索引创建前先执行 DROP INDEX；MySQL 8.0 不支持 DROP INDEX IF EXISTS，
--      首次执行或部分索引不存在时请在客户端开启“遇到错误继续执行”（或 mysql --force）
--   6. 若生产环境中 v_inv_grade_result / company_observer_view 为视图（VIEW），对其建索引会被跳过，不影响其余表
--   7. 本脚本为独立运维脚本，不加入 ScriptTool 初始化/重置任务，已登记排除清单
-- ============================================================

USE `znty_rrs`;
SET NAMES utf8mb4;

-- ----------------------------------------------------------------------------
-- 一、证券主数据（rrs_external_import_schema.sql）
-- ----------------------------------------------------------------------------

-- 1. rrs_securityinfo（主键：wind_code）
-- 按发行人代码（主体编码）查询（主体禁投同步旗下债券、发行人维度查询）
DROP INDEX `idx_secinfo_issuer_code` ON `rrs_securityinfo`;
CREATE INDEX `idx_secinfo_issuer_code` ON `rrs_securityinfo` (`issuer_code`);

-- 按证券 ID 匹配（临时代码转正式代码及 Wind 代码同步）
DROP INDEX `idx_secinfo_sec_id` ON `rrs_securityinfo`;
CREATE INDEX `idx_secinfo_sec_id` ON `rrs_securityinfo` (`sec_id`);

-- ----------------------------------------------------------------------------
-- 二、债券/主体/ABS 调库与在池状态（rrs_security_pool_adjust_schema.sql）
-- ----------------------------------------------------------------------------

-- 2. ip_pool_status（主键：id）
-- 按证券编码/主体编码查在池状态、校验入出池互斥与重复
DROP INDEX `idx_ips_sec_code` ON `ip_pool_status`;
CREATE INDEX `idx_ips_sec_code` ON `ip_pool_status` (`security_code`);

-- 按入池时间分页排序（证券池/主体池/禁投池查询页）
DROP INDEX `idx_ips_entry_time` ON `ip_pool_status`;
CREATE INDEX `idx_ips_entry_time` ON `ip_pool_status` (`entry_time`);

-- 按调库日志 ID 关联回查与更新
DROP INDEX `idx_ips_adjust_log_id` ON `ip_pool_status`;
CREATE INDEX `idx_ips_adjust_log_id` ON `ip_pool_status` (`adjust_log_id`);

-- 按调整批次号定位在池记录
DROP INDEX `idx_ips_batch_no` ON `ip_pool_status`;
CREATE INDEX `idx_ips_batch_no` ON `ip_pool_status` (`adjust_batch_no`);

-- 3. ip_adjust_log（主键：id）
-- 按证券编码/主体编码校验在途单及查调库历史、临时代码替换
DROP INDEX `idx_ial_sec_code` ON `ip_adjust_log`;
CREATE INDEX `idx_ial_sec_code` ON `ip_adjust_log` (`security_code`);

-- 按 CRMW 凭证编码查询 CRMW 调库日志
DROP INDEX `idx_ial_crmw_scode` ON `ip_adjust_log`;
CREATE INDEX `idx_ial_crmw_scode` ON `ip_adjust_log` (`crmw_scode`);

-- 按调整批次号查询（审批流转、我的事宜、批次占坑校验）
DROP INDEX `idx_ial_batch_no` ON `ip_adjust_log`;
CREATE INDEX `idx_ial_batch_no` ON `ip_adjust_log` (`adjust_batch_no`);

-- 按提交时间查询与排序调库历史
DROP INDEX `idx_ial_submit_time` ON `ip_adjust_log`;
CREATE INDEX `idx_ial_submit_time` ON `ip_adjust_log` (`submit_time`);

-- 按发起人与提交时间查询（我的事宜-我发起的）
DROP INDEX `idx_ial_adjuster_submit` ON `ip_adjust_log`;
CREATE INDEX `idx_ial_adjuster_submit` ON `ip_adjust_log` (`adjuster_id`, `submit_time`);

-- 4. ip_adjust_step（主键：id）
-- 按调整批次号查询审批步骤（审批流转、在途待办判断）
DROP INDEX `idx_ias_batch_no` ON `ip_adjust_step`;
CREATE INDEX `idx_ias_batch_no` ON `ip_adjust_step` (`adjust_batch_no`);

-- 按审批人与调整批次号查询（我的事宜-待我审批/我已审批）
DROP INDEX `idx_ias_handler_batch` ON `ip_adjust_step`;
CREATE INDEX `idx_ias_handler_batch` ON `ip_adjust_step` (`handler_id`, `adjust_batch_no`);

-- 按调库日志 ID 查询审批轨迹
DROP INDEX `idx_ias_adjust_log_id` ON `ip_adjust_step`;
CREATE INDEX `idx_ias_adjust_log_id` ON `ip_adjust_step` (`adjust_log_id`);

-- 按流程节点 ID 关联查询审批配置与退回路由
DROP INDEX `idx_ias_flow_node_id` ON `ip_adjust_step`;
CREATE INDEX `idx_ias_flow_node_id` ON `ip_adjust_step` (`flow_node_id`);

-- ----------------------------------------------------------------------------
-- 三、CRMW 在池状态与调库快照（rrs_crmw_pool_status_schema.sql、rrs_adjust_snapshot_schema.sql）
-- ----------------------------------------------------------------------------

-- 5. ip_pool_status_crmw（主键：id）
-- 按 CRMW 凭证编码 + 标的证券编码查重与状态落地
DROP INDEX `idx_ipsc_crmw_sec` ON `ip_pool_status_crmw`;
CREATE INDEX `idx_ipsc_crmw_sec` ON `ip_pool_status_crmw` (`crmw_scode`, `security_code`);

-- 按标的证券编码查询（标的到期/禁投触发 CRMW 自动出池、临时代码转换）
DROP INDEX `idx_ipsc_sec_code` ON `ip_pool_status_crmw`;
CREATE INDEX `idx_ipsc_sec_code` ON `ip_pool_status_crmw` (`security_code`);

-- 按入池时间分页排序
DROP INDEX `idx_ipsc_entry_time` ON `ip_pool_status_crmw`;
CREATE INDEX `idx_ipsc_entry_time` ON `ip_pool_status_crmw` (`entry_time`);

-- 按调库日志 ID 关联回查
DROP INDEX `idx_ipsc_adjust_log_id` ON `ip_pool_status_crmw`;
CREATE INDEX `idx_ipsc_adjust_log_id` ON `ip_pool_status_crmw` (`adjust_log_id`);

-- 6. ip_adjust_security_snapshot（主键：id）
-- 按调库日志 ID 加载证券审批快照
DROP INDEX `idx_ass_adjust_log_id` ON `ip_adjust_security_snapshot`;
CREATE INDEX `idx_ass_adjust_log_id` ON `ip_adjust_security_snapshot` (`adjust_log_id`);

-- 按证券编码回查（临时代码替换、ABS 发行人信息补齐）
DROP INDEX `idx_ass_wind_code` ON `ip_adjust_security_snapshot`;
CREATE INDEX `idx_ass_wind_code` ON `ip_adjust_security_snapshot` (`wind_code`);

-- 按发行人代码（主体编码）回查快照
DROP INDEX `idx_ass_issuer_code` ON `ip_adjust_security_snapshot`;
CREATE INDEX `idx_ass_issuer_code` ON `ip_adjust_security_snapshot` (`issuer_code`);

-- 7. ip_adjust_security_snapshot_crmw（主键：id）
-- 按调库日志 ID 加载 CRMW 审批快照
DROP INDEX `idx_assc_adjust_log_id` ON `ip_adjust_security_snapshot_crmw`;
CREATE INDEX `idx_assc_adjust_log_id` ON `ip_adjust_security_snapshot_crmw` (`adjust_log_id`);

-- 按标的证券编码回查（临时代码替换、ABS 发行人补齐）
DROP INDEX `idx_assc_wind_code` ON `ip_adjust_security_snapshot_crmw`;
CREATE INDEX `idx_assc_wind_code` ON `ip_adjust_security_snapshot_crmw` (`wind_code`);

-- 按 CRMW 凭证编码回查快照
DROP INDEX `idx_assc_crmw_scode` ON `ip_adjust_security_snapshot_crmw`;
CREATE INDEX `idx_assc_crmw_scode` ON `ip_adjust_security_snapshot_crmw` (`crmw_scode`);

-- 按发行人代码（主体编码）回查快照
DROP INDEX `idx_assc_issuer_code` ON `ip_adjust_security_snapshot_crmw`;
CREATE INDEX `idx_assc_issuer_code` ON `ip_adjust_security_snapshot_crmw` (`issuer_code`);

-- ----------------------------------------------------------------------------
-- 四、投资池配置与自选池（rrs_pool_init_schema.sql、rrs_my_security_pool_schema.sql）
-- ----------------------------------------------------------------------------

-- 8. ip_investment_pool（主键：id）
-- 按池编码查询投资池定义（唯一业务键）
DROP INDEX `idx_iip_pool_code` ON `ip_investment_pool`;
CREATE INDEX `idx_iip_pool_code` ON `ip_investment_pool` (`pool_code`);

-- 9. ip_pool_auto_rule（主键：id）
-- 按定时任务编码查绑定自动规则
DROP INDEX `idx_ipar_task_code` ON `ip_pool_auto_rule`;
CREATE INDEX `idx_ipar_task_code` ON `ip_pool_auto_rule` (`task_code`);

-- 10. my_security_pool（主键：id）
-- 按用户与证券编码查询（证券池查询关联自选标记、自选增删）
DROP INDEX `idx_msp_user_sec` ON `my_security_pool`;
CREATE INDEX `idx_msp_user_sec` ON `my_security_pool` (`user_id`, `security_code`);

-- 按证券编码更新自选记录（临时代码转正式代码）
DROP INDEX `idx_msp_sec_code` ON `my_security_pool`;
CREATE INDEX `idx_msp_sec_code` ON `my_security_pool` (`security_code`);

-- ----------------------------------------------------------------------------
-- 五、信用债评级规则与预警（rrs_credit_bond_grade_rule_schema.sql、rrs_grade_rule_alert_schema.sql、rrs_crmw_rule_alert_schema.sql）
-- ----------------------------------------------------------------------------

-- 11. credit_bond_term_bucket（主键：id）
-- 按期限分档编码匹配
DROP INDEX `idx_cbtb_bucket_code` ON `credit_bond_term_bucket`;
CREATE INDEX `idx_cbtb_bucket_code` ON `credit_bond_term_bucket` (`bucket_code`);

-- 12. credit_bond_inner_rating_grade（主键：id）
-- 按内部评级编码匹配
DROP INDEX `idx_cbirg_grade_code` ON `credit_bond_inner_rating_grade`;
CREATE INDEX `idx_cbirg_grade_code` ON `credit_bond_inner_rating_grade` (`grade_code`);

-- 13. credit_bond_pool_grade_rule（主键：id）
-- 按期限分档 + 内部评级匹配准入池规则
DROP INDEX `idx_cbpgr_bucket_grade` ON `credit_bond_pool_grade_rule`;
CREATE INDEX `idx_cbpgr_bucket_grade` ON `credit_bond_pool_grade_rule` (`term_bucket_id`, `inner_rating_grade_id`);

-- 14. ip_grade_rule_alert（主键：id）
-- 按证券编码查重、更新及临时代码转换
DROP INDEX `idx_igra_sec_code` ON `ip_grade_rule_alert`;
CREATE INDEX `idx_igra_sec_code` ON `ip_grade_rule_alert` (`security_code`);

-- 按发行人代码（主体编码）查询预警
DROP INDEX `idx_igra_issuer_code` ON `ip_grade_rule_alert`;
CREATE INDEX `idx_igra_issuer_code` ON `ip_grade_rule_alert` (`issuer_code`);

-- 按最近扫描时间排序预警列表
DROP INDEX `idx_igra_last_scan_time` ON `ip_grade_rule_alert`;
CREATE INDEX `idx_igra_last_scan_time` ON `ip_grade_rule_alert` (`last_scan_time`);

-- 15. ip_crmw_rule_alert（主键：id）
-- 按 CRMW 凭证编码查询预警
DROP INDEX `idx_icra_crmw_scode` ON `ip_crmw_rule_alert`;
CREATE INDEX `idx_icra_crmw_scode` ON `ip_crmw_rule_alert` (`crmw_scode`);

-- 按标的证券编码筛选预警
DROP INDEX `idx_icra_sec_code` ON `ip_crmw_rule_alert`;
CREATE INDEX `idx_icra_sec_code` ON `ip_crmw_rule_alert` (`security_code`);

-- 按发行人代码（主体编码）筛选预警
DROP INDEX `idx_icra_issuer_code` ON `ip_crmw_rule_alert`;
CREATE INDEX `idx_icra_issuer_code` ON `ip_crmw_rule_alert` (`issuer_code`);

-- 按最近扫描时间排序预警列表
DROP INDEX `idx_icra_last_scan_time` ON `ip_crmw_rule_alert`;
CREATE INDEX `idx_icra_last_scan_time` ON `ip_crmw_rule_alert` (`last_scan_time`);

-- ----------------------------------------------------------------------------
-- 六、临时代码管理与批量导入临时表（rrs_temp_security_code_schema.sql、rrs_import_temp_schema.sql）
-- ----------------------------------------------------------------------------

-- 16. rrs_temp_security_code（主键：id）
-- 按临时证券编码查询与查重
DROP INDEX `idx_rtsc_temp_code` ON `rrs_temp_security_code`;
CREATE INDEX `idx_rtsc_temp_code` ON `rrs_temp_security_code` (`temp_security_code`);

-- 按正式证券编码反查临时代码记录
DROP INDEX `idx_rtsc_sec_code` ON `rrs_temp_security_code`;
CREATE INDEX `idx_rtsc_sec_code` ON `rrs_temp_security_code` (`security_code`);

-- 按主体编码查询临时代码记录
DROP INDEX `idx_rtsc_temp_comp_code` ON `rrs_temp_security_code`;
CREATE INDEX `idx_rtsc_temp_comp_code` ON `rrs_temp_security_code` (`temp_company_code`);

-- 按证券 ID 同步匹配（Wind 代码变更任务）
DROP INDEX `idx_rtsc_sec_id` ON `rrs_temp_security_code`;
CREATE INDEX `idx_rtsc_sec_id` ON `rrs_temp_security_code` (`sec_id`);

-- 17. rrs_temp_security_code_update_log（主键：id）
-- 按临时证券编码与替换时间查替换历史
DROP INDEX `idx_rtscul_temp_time` ON `rrs_temp_security_code_update_log`;
CREATE INDEX `idx_rtscul_temp_time` ON `rrs_temp_security_code_update_log` (`temp_security_code`, `replace_time`);

-- 按正式证券编码反查替换历史
DROP INDEX `idx_rtscul_sec_code` ON `rrs_temp_security_code_update_log`;
CREATE INDEX `idx_rtscul_sec_code` ON `rrs_temp_security_code_update_log` (`security_code`);

-- 18. sys_imp_tmp（主键：id）
-- 按导入批次号查询与更新
DROP INDEX `idx_sit_imp_id` ON `sys_imp_tmp`;
CREATE INDEX `idx_sit_imp_id` ON `sys_imp_tmp` (`imp_id`);

-- 按经办人与导入时间查询导入批次历史
DROP INDEX `idx_sit_opter_time` ON `sys_imp_tmp`;
CREATE INDEX `idx_sit_opter_time` ON `sys_imp_tmp` (`opter_id`, `imp_time`);

-- 19. sys_imp_tmp_detl（主键：id）
-- 按批次号查询明细并按行号排序
DROP INDEX `idx_sitd_imp_row` ON `sys_imp_tmp_detl`;
CREATE INDEX `idx_sitd_imp_row` ON `sys_imp_tmp_detl` (`imp_id`, `row_no`);

-- 20. sys_imp_tmp_chk_detl（主键：id）
-- 按导入批次主键与校验版本分页查询校验快照
DROP INDEX `idx_sitcd_batch_ver_sort` ON `sys_imp_tmp_chk_detl`;
CREATE INDEX `idx_sitcd_batch_ver_sort` ON `sys_imp_tmp_chk_detl` (`imp_tmp_id`, `check_version`, `sort_no`);

-- 按导入批次主键、校验版本与调整组聚合校验结果
DROP INDEX `idx_sitcd_batch_ver_grp` ON `sys_imp_tmp_chk_detl`;
CREATE INDEX `idx_sitcd_batch_ver_grp` ON `sys_imp_tmp_chk_detl` (`imp_tmp_id`, `check_version`, `adjust_group_key`);

-- ----------------------------------------------------------------------------
-- 七、系统附件与风控报告（rrs_sys_attachment_schema.sql）
-- ----------------------------------------------------------------------------

-- 21. sys_attachment（主键：id）
-- 按业务表名与主记录 ID 批量查询附件
DROP INDEX `idx_sa_tbl_main` ON `sys_attachment`;
CREATE INDEX `idx_sa_tbl_main` ON `sys_attachment` (`table_name`, `main_id`);

-- 按来源附件 ID 关联报告库原件
DROP INDEX `idx_sa_source_id` ON `sys_attachment`;
CREATE INDEX `idx_sa_source_id` ON `sys_attachment` (`source_attachment_id`);

-- 22. rrs_report_in（主键：id）
-- 按证券编码与创建时间查询内部报告
DROP INDEX `idx_rri_sec_crte` ON `rrs_report_in`;
CREATE INDEX `idx_rri_sec_crte` ON `rrs_report_in` (`security_code`, `crte_time`);

-- 按主体编码与创建时间查询内部报告
DROP INDEX `idx_rri_comp_crte` ON `rrs_report_in`;
CREATE INDEX `idx_rri_comp_crte` ON `rrs_report_in` (`company_code`, `crte_time`);

-- 23. rrs_report_out（主键：id）
-- 按证券编码与创建时间查询外部报告
DROP INDEX `idx_rro_sec_crte` ON `rrs_report_out`;
CREATE INDEX `idx_rro_sec_crte` ON `rrs_report_out` (`security_code`, `crte_time`);

-- 按主体编码与创建时间查询外部报告
DROP INDEX `idx_rro_comp_crte` ON `rrs_report_out`;
CREATE INDEX `idx_rro_comp_crte` ON `rrs_report_out` (`company_code`, `crte_time`);

-- ----------------------------------------------------------------------------
-- 八、审批流程定义（rrs_flow_definition_schema.sql）
-- ----------------------------------------------------------------------------

-- 24. wf_flow_definition（主键：id）
-- 按 flow_key 查询流程定义
DROP INDEX `idx_wfd_flow_key` ON `wf_flow_definition`;
CREATE INDEX `idx_wfd_flow_key` ON `wf_flow_definition` (`flow_key`);

-- 25. wf_flow_version（主键：id）
-- 按流程 ID 与版本号查最新/已发布版本
DROP INDEX `idx_wfv_flow_ver` ON `wf_flow_version`;
CREATE INDEX `idx_wfv_flow_ver` ON `wf_flow_version` (`flow_id`, `ver_num`);

-- 按 flow_key 查流程版本
DROP INDEX `idx_wfv_flow_key` ON `wf_flow_version`;
CREATE INDEX `idx_wfv_flow_key` ON `wf_flow_version` (`flow_key`);

-- 26. wf_flow_node（主键：id）
-- 按版本 ID 加载节点
DROP INDEX `idx_wfn_ver_id` ON `wf_flow_node`;
CREATE INDEX `idx_wfn_ver_id` ON `wf_flow_node` (`version_id`);

-- 按流程 ID 与版本 ID 查节点
DROP INDEX `idx_wfn_flow_ver` ON `wf_flow_node`;
CREATE INDEX `idx_wfn_flow_ver` ON `wf_flow_node` (`flow_id`, `version_id`);

-- 27. wf_node_approval_config（主键：id）
-- 按节点 ID 查审批配置
DROP INDEX `idx_wnac_node_id` ON `wf_node_approval_config`;
CREATE INDEX `idx_wnac_node_id` ON `wf_node_approval_config` (`node_id`);

-- 28. wf_node_approval_handler（主键：id）
-- 按审批配置 ID 查审批人
DROP INDEX `idx_wnah_cfg_id` ON `wf_node_approval_handler`;
CREATE INDEX `idx_wnah_cfg_id` ON `wf_node_approval_handler` (`approval_config_id`);

-- 29. wf_node_auto_config（主键：id）
-- 按节点 ID 查自动节点配置
DROP INDEX `idx_wnautoc_node_id` ON `wf_node_auto_config`;
CREATE INDEX `idx_wnautoc_node_id` ON `wf_node_auto_config` (`node_id`);

-- 30. wf_node_notify_config（主键：id）
-- 按节点 ID 查抄送通知配置
DROP INDEX `idx_wnnc_node_id` ON `wf_node_notify_config`;
CREATE INDEX `idx_wnnc_node_id` ON `wf_node_notify_config` (`node_id`);

-- 31. wf_node_condition_config（主键：id）
-- 按节点 ID 查条件节点配置
DROP INDEX `idx_wncc_node_id` ON `wf_node_condition_config`;
CREATE INDEX `idx_wncc_node_id` ON `wf_node_condition_config` (`node_id`);

-- 32. wf_flow_edge（主键：id）
-- 按版本 ID 与起始节点查询出边（审批流转与我的事宜）
DROP INDEX `idx_wfe_ver_from` ON `wf_flow_edge`;
CREATE INDEX `idx_wfe_ver_from` ON `wf_flow_edge` (`version_id`, `from_node_id`);

-- 按流程 ID 与版本 ID 加载全部连线
DROP INDEX `idx_wfe_flow_ver` ON `wf_flow_edge`;
CREATE INDEX `idx_wfe_flow_ver` ON `wf_flow_edge` (`flow_id`, `version_id`);

-- 33. wf_edge_cond_rule（主键：id）
-- 按连线 ID 查条件规则
DROP INDEX `idx_wecr_edge_id` ON `wf_edge_cond_rule`;
CREATE INDEX `idx_wecr_edge_id` ON `wf_edge_cond_rule` (`edge_id`);

-- 34. wf_role_dict（主键：id）
-- 按角色编码查角色字典
DROP INDEX `idx_wrd_role_code` ON `wf_role_dict`;
CREATE INDEX `idx_wrd_role_code` ON `wf_role_dict` (`role_code`);

-- ----------------------------------------------------------------------------
-- 九、风控规则引擎与测试用例（rrs_rule_schema.sql）
-- ----------------------------------------------------------------------------

-- 35. rule_category（主键：id）
-- 按分类编码查询
DROP INDEX `idx_rc_cat_code` ON `rule_category`;
CREATE INDEX `idx_rc_cat_code` ON `rule_category` (`category_code`);

-- 36. rule_definition（主键：id）
-- 按创建时间倒序查规则列表
DROP INDEX `idx_rd_crte_time` ON `rule_definition`;
CREATE INDEX `idx_rd_crte_time` ON `rule_definition` (`crte_time`);

-- 37. rule_param（主键：id）
-- 按规则 ID 查规则参数
DROP INDEX `idx_rp_rule_id` ON `rule_param`;
CREATE INDEX `idx_rp_rule_id` ON `rule_param` (`rule_id`);

-- 38. rule_param_option（主键：id）
-- 按参数 ID 查参数选项
DROP INDEX `idx_rpo_param_id` ON `rule_param_option`;
CREATE INDEX `idx_rpo_param_id` ON `rule_param_option` (`param_id`);

-- 39. rule_preset_option_item（主键：id）
-- 按预设选项集 ID 查预设选项
DROP INDEX `idx_rpoi_set_id` ON `rule_preset_option_item`;
CREATE INDEX `idx_rpoi_set_id` ON `rule_preset_option_item` (`set_id`);

-- 40. rule_test_case（主键：id）
-- 按规则 ID 查测试用例
DROP INDEX `idx_rtc_rule_id` ON `rule_test_case`;
CREATE INDEX `idx_rtc_rule_id` ON `rule_test_case` (`rule_id`);

-- 41. rule_test_case_param（主键：id）
-- 按测试用例 ID 查用例参数
DROP INDEX `idx_rtcp_case_id` ON `rule_test_case_param`;
CREATE INDEX `idx_rtcp_case_id` ON `rule_test_case_param` (`case_id`);

-- 42. rule_test_run（主键：id）
-- 按用例 ID 与开始时间查执行记录
DROP INDEX `idx_rtr_case_start` ON `rule_test_run`;
CREATE INDEX `idx_rtr_case_start` ON `rule_test_run` (`case_id`, `start_time`);

-- 按规则 ID 与开始时间查执行记录
DROP INDEX `idx_rtr_rule_start` ON `rule_test_run`;
CREATE INDEX `idx_rtr_rule_start` ON `rule_test_run` (`rule_id`, `start_time`);

-- 43. rule_test_run_log（主键：id）
-- 按执行记录 ID 与日志时间查步骤日志
DROP INDEX `idx_rtrl_run_time` ON `rule_test_run_log`;
CREATE INDEX `idx_rtrl_run_time` ON `rule_test_run_log` (`run_id`, `log_time`);

-- ----------------------------------------------------------------------------
-- 十、字典表与定时任务（rrs_dict_schema.sql、rrs_scheduled_task_schema.sql）
-- ----------------------------------------------------------------------------

-- 44. dict_external_rating_agency（主键：id）
-- 按外部评级机构代码映射
DROP INDEX `idx_dera_agency_code` ON `dict_external_rating_agency`;
CREATE INDEX `idx_dera_agency_code` ON `dict_external_rating_agency` (`b_info_creditratingagency`);

-- 按 Wind 机构代码映射
DROP INDEX `idx_dera_comp_code` ON `dict_external_rating_agency`;
CREATE INDEX `idx_dera_comp_code` ON `dict_external_rating_agency` (`s_info_compcode`);

-- 45. dict_security_type（主键：id）
-- 按证券类型编码关联查询（全库高频 JOIN，本表唯一业务键）
DROP INDEX `idx_dst_sec_type` ON `dict_security_type`;
CREATE INDEX `idx_dst_sec_type` ON `dict_security_type` (`security_type`);

-- 46. sys_scheduled_task（主键：id）
-- 按任务编码查询与更新调度配置
DROP INDEX `idx_sst_task_code` ON `sys_scheduled_task`;
CREATE INDEX `idx_sst_task_code` ON `sys_scheduled_task` (`task_code`);

-- 47. sys_scheduled_task_run_log（主键：id）
-- 按任务编码与开始时间分页查执行日志
DROP INDEX `idx_sstrl_code_start` ON `sys_scheduled_task_run_log`;
CREATE INDEX `idx_sstrl_code_start` ON `sys_scheduled_task_run_log` (`task_code`, `start_time`);

-- ----------------------------------------------------------------------------
-- 十一、AIS 投资分析库（ais_inv_analysis_schema.sql）
-- ----------------------------------------------------------------------------
USE `ais_inv_analysis`;
SET NAMES utf8mb4;

-- 48. t_inv_company（主键：id）
-- 按 Wind 主体编码关联查询（全库高频 JOIN）
DROP INDEX `idx_tic_wind_code` ON `t_inv_company`;
CREATE INDEX `idx_tic_wind_code` ON `t_inv_company` (`wind_code`);

-- 按主体编码查询
DROP INDEX `idx_tic_code` ON `t_inv_company`;
CREATE INDEX `idx_tic_code` ON `t_inv_company` (`code`);

-- 按主体全称查询
DROP INDEX `idx_tic_full_name` ON `t_inv_company`;
CREATE INDEX `idx_tic_full_name` ON `t_inv_company` (`full_name`);

-- 49. t_inv_grade_result（主键：id）
-- 按主体 ID 与时间戳查询最新主体评级结果
DROP INDEX `idx_tigr_company_ts` ON `t_inv_grade_result`;
CREATE INDEX `idx_tigr_company_ts` ON `t_inv_grade_result` (`company_id`, `ts`);

-- 50. v_inv_grade_result（无主键，本地表模拟视图；生产如为 VIEW 可跳过）
-- 按 Wind 主体代码与更新时间查最新内评分
DROP INDEX `idx_vigr_windcode_ts` ON `v_inv_grade_result`;
CREATE INDEX `idx_vigr_windcode_ts` ON `v_inv_grade_result` (`windcode`, `ts`);

-- 51. company_observer_view（无主键；生产如为 VIEW 可跳过）
-- 按主体 ID 关联主体基础信息表
DROP INDEX `idx_cov_company_id` ON `company_observer_view`;
CREATE INDEX `idx_cov_company_id` ON `company_observer_view` (`company_id`);

-- 按主体编码查询观察名单
DROP INDEX `idx_cov_company_code` ON `company_observer_view`;
CREATE INDEX `idx_cov_company_code` ON `company_observer_view` (`company_code`);

-- 52. t_sys_role（主键：id）
-- 按角色编码查询
DROP INDEX `idx_tsr_code` ON `t_sys_role`;
CREATE INDEX `idx_tsr_code` ON `t_sys_role` (`code`);

-- 按父级角色 ID 查上级部门
DROP INDEX `idx_tsr_parent_id` ON `t_sys_role`;
CREATE INDEX `idx_tsr_parent_id` ON `t_sys_role` (`parent_id`);

-- 53. t_sys_user（主键：id）
-- 按用户 ID 查询
DROP INDEX `idx_tsu_user_id` ON `t_sys_user`;
CREATE INDEX `idx_tsu_user_id` ON `t_sys_user` (`user_id`);

-- 按登录用户名查询
DROP INDEX `idx_tsu_user_name` ON `t_sys_user`;
CREATE INDEX `idx_tsu_user_name` ON `t_sys_user` (`user_name`);

-- 54. t_sys_user_role（主键：id）
-- 按用户 ID 与角色 ID 查询用户角色（登录/业务权限判断高频）
DROP INDEX `idx_tsur_user_role` ON `t_sys_user_role`;
CREATE INDEX `idx_tsur_user_role` ON `t_sys_user_role` (`user_id`, `role_id`);

-- 按角色 ID 反查用户（审批人/待办分发）
DROP INDEX `idx_tsur_role_id` ON `t_sys_user_role`;
CREATE INDEX `idx_tsur_role_id` ON `t_sys_user_role` (`role_id`);

-- 55. t_sys_resource（主键：id）
-- 按父级资源 ID 查询资源树
DROP INDEX `idx_tsres_parent_id` ON `t_sys_resource`;
CREATE INDEX `idx_tsres_parent_id` ON `t_sys_resource` (`parent_id`);

-- 56. t_sys_permission（主键：id）
-- 按资源 ID 查询权限
DROP INDEX `idx_tsp_resource_id` ON `t_sys_permission`;
CREATE INDEX `idx_tsp_resource_id` ON `t_sys_permission` (`resource_id`);

-- 按权限编码查询
DROP INDEX `idx_tsp_code` ON `t_sys_permission`;
CREATE INDEX `idx_tsp_code` ON `t_sys_permission` (`code`);

-- ----------------------------------------------------------------------------
-- 十二、AIS 投资 ODS 库（ais_inv_ods_schema.sql）
-- ----------------------------------------------------------------------------
USE `ais_inv_ods`;
SET NAMES utf8mb4;

-- 57. wind_cbondissuer（主键：object_id）
-- 按 Wind 证券编码查发行主体/原始权益人（ABS 身份核对高频）
DROP INDEX `idx_wci_windcode` ON `wind_cbondissuer`;
CREATE INDEX `idx_wci_windcode` ON `wind_cbondissuer` (`s_info_windcode`);

-- 按发行主体编码查关联债券
DROP INDEX `idx_wci_compcode` ON `wind_cbondissuer`;
CREATE INDEX `idx_wci_compcode` ON `wind_cbondissuer` (`s_info_compcode`);

-- 58. wind_cbondissuerrating（主键：object_id）
-- 按发行主体编码与评级日期查询外部主体评级（近 1 年外评下调、取最新外评高频）
DROP INDEX `idx_wcir_comp_ann` ON `wind_cbondissuerrating`;
CREATE INDEX `idx_wcir_comp_ann` ON `wind_cbondissuerrating` (`s_info_compcode`, `ann_dt`);

-- 59. wind_windcustomcode（主键：OBJECT_ID）
-- 按 Wind 证券编码查询跨市场证券映射
DROP INDEX `idx_wwcc_windcode` ON `wind_windcustomcode`;
CREATE INDEX `idx_wwcc_windcode` ON `wind_windcustomcode` (`S_INFO_WINDCODE`);

-- 按 ISIN 编码关联跨市场同券
DROP INDEX `idx_wwcc_isincode` ON `wind_windcustomcode`;
CREATE INDEX `idx_wwcc_isincode` ON `wind_windcustomcode` (`S_INFO_ISINCODE`);

-- 按发行主体编码查询
DROP INDEX `idx_wwcc_compcode` ON `wind_windcustomcode`;
CREATE INDEX `idx_wwcc_compcode` ON `wind_windcustomcode` (`S_INFO_COMPCODE`);

-- 说明：wind_companyfinancial 联合主键已为 (COMPANYCODE, REPORTDATE)，无需额外二级索引

-- 60. wind_cbondchangewindcode（无主键）
-- 按证券 ID 与变更日期取最新换码记录
DROP INDEX `idx_wccw_sec_change` ON `wind_cbondchangewindcode`;
CREATE INDEX `idx_wccw_sec_change` ON `wind_cbondchangewindcode` (`SEC_ID`, `CHANGE_DATE`);

-- 按变更日期扫描近期换码记录
DROP INDEX `idx_wccw_change_date` ON `wind_cbondchangewindcode`;
CREATE INDEX `idx_wccw_change_date` ON `wind_cbondchangewindcode` (`CHANGE_DATE`);

-- 按变更前 Wind 证券编码查询
DROP INDEX `idx_wccw_old_code` ON `wind_cbondchangewindcode`;
CREATE INDEX `idx_wccw_old_code` ON `wind_cbondchangewindcode` (`S_INFO_OLDWINDCODE`);

-- 按变更后 Wind 证券编码查询
DROP INDEX `idx_wccw_new_code` ON `wind_cbondchangewindcode`;
CREATE INDEX `idx_wccw_new_code` ON `wind_cbondchangewindcode` (`S_INFO_NEWWINDCODE`);

-- 61. wind_compintroduction（无主键，全量主体表）
-- 按主体编码关联查询（全库高频 JOIN）
DROP INDEX `idx_wcomp_comp_id` ON `wind_compintroduction`;
CREATE INDEX `idx_wcomp_comp_id` ON `wind_compintroduction` (`COMP_ID`);

-- 按主体全称匹配（主体 Excel 导入与身份核对）
DROP INDEX `idx_wcomp_comp_name` ON `wind_compintroduction`;
CREATE INDEX `idx_wcomp_comp_name` ON `wind_compintroduction` (`COMP_NAME`);

-- 按统一社会信用代码精准匹配主体
DROP INDEX `idx_wcomp_reg_num` ON `wind_compintroduction`;
CREATE INDEX `idx_wcomp_reg_num` ON `wind_compintroduction` (`REGISTERNUMBER`);

-- ----------------------------------------------------------------------------
-- 核对汇总：列出三库中各表的二级索引数量（不含 PRIMARY）
-- ----------------------------------------------------------------------------
SELECT table_schema AS `数据库名`,
       table_name AS `表名称`,
       COUNT(DISTINCT index_name) AS `二级索引数量`
FROM information_schema.statistics
WHERE table_schema IN ('znty_rrs', 'ais_inv_analysis', 'ais_inv_ods')
  AND index_name != 'PRIMARY'
GROUP BY table_schema, table_name
ORDER BY table_schema ASC, `二级索引数量` DESC, table_name ASC;
