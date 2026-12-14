# 智慧风控平台功能需求说明

本目录按前端业务页面整理需求，当前覆盖 45 个功能。接口统一使用 `POST`，返回 `ApiResponse<T>`；成功时 `success=true`、`message=success`。

| 序号 | 功能 | 前端页面 | 需求文档 | 接口测试 |
|---|---|---|---|---|
| 01 | 流程定义 | `flow_definition.html` | [01-flow-definition.md](01-flow-definition.md) | `FlowDefinitionApiTest` |
| 02 | 投资池维护 | `investment_pool.html` | [02-investment-pool.md](02-investment-pool.md) | `InvestmentPoolApiTest` |
| 03 | 规则管理中心 | `rule_manager.html` | [03-rule-manager.md](03-rule-manager.md) | `RuleManagerApiTest` |
| 04 | 证券池调库申请（调入/调出） | `security_pool_adjust.html` | [04-security-pool-adjust.md](04-security-pool-adjust.md) | `SecurityPoolAdjustApiTest` / `SecurityPoolAdjustFinancialPersistenceTest` / `SecurityPoolAdjustFinancialMapperSqlTest` |
| 05 | 证券池调库审核（审批流转） | `security_pool_adjust_approve.html` | [05-security-pool-adjust-approve.md](05-security-pool-adjust-approve.md) | `SecurityPoolAdjustApproveApiTest` |
| 06 | 我的事宜 | `my_matters.html` | [06-my-matters.md](06-my-matters.md) | `MyMattersApiTest` / `MyMattersServiceTest` / `MyMattersMapperSqlTest` |
| 07 | 证券池查询 | `security_pool_query.html` | [07-security-pool-query.md](07-security-pool-query.md) | `SecurityPoolQueryApiTest` |
| 08 | 禁投池查询 | `forbidden_pool_query.html` | [08-forbidden-pool-query.md](08-forbidden-pool-query.md) | `ForbiddenPoolQueryApiTest` |
| 09 | 主体池查询 | `company_pool_query.html` | [09-company-pool-query.md](09-company-pool-query.md) | `CompanyPoolQueryApiTest` |
| 10 | 证券池调整历史 | `security_pool_adjust_history.html` | [10-adjust-history.md](10-adjust-history.md) | `SecurityPoolAdjustHistoryApiTest` |
| 11 | 证券池调库详情 | `security_pool_adjust_detail.html` | [11-security-pool-adjust-detail.md](11-security-pool-adjust-detail.md) | `SecurityPoolAdjustDetailApiTest` |
| 12 | 证券池批量调整（批量调入/调出） | `batch_security_pool_adjust.html` | [12-batch-security-pool-adjust.md](12-batch-security-pool-adjust.md) | `BatchSecurityPoolAdjustApiTest` |
| 13 | 禁投池历史 | `forbidden_pool_history.html` | [13-forbidden-pool-history.md](13-forbidden-pool-history.md) | `ForbiddenPoolHistoryApiTest` |
| 14 | 主体池调整历史 | `company_pool_adjust_history.html` | [14-company-pool-adjust-history.md](14-company-pool-adjust-history.md) | `CompanyPoolAdjustHistoryApiTest` |
| 15 | 禁投池调整申请（主体级 调入/调出） | `forbidden_pool_adjust.html`（Tab「主体」） | [15-forbidden-pool-adjust.md](15-forbidden-pool-adjust.md) | `ForbiddenPoolAdjustApiTest` |
| 16 | 禁投池调整审核（审批流转） | `forbidden_pool_adjust_approve.html` | [16-forbidden-pool-adjust-approve.md](16-forbidden-pool-adjust-approve.md) | `ForbiddenPoolAdjustFlowServiceTest` |
| 17 | 禁投池调整详情 | `forbidden_pool_adjust_detail.html` | [17-forbidden-pool-adjust-detail.md](17-forbidden-pool-adjust-detail.md) | `ForbiddenPoolAdjustApiTest` |
| 18 | CRMW池查询 | `crmw_pool_query.html` | [18-crmw-pool-query.md](18-crmw-pool-query.md) | — |
| 19 | CRMW池调库申请（调入/调出） | `crmw_pool_adjust.html` | [19-crmw-pool-adjust.md](19-crmw-pool-adjust.md) | `CrmwPoolAdjustApiTest` |
| 20 | CRMW池调库审核（审批流转） | `crmw_pool_adjust_approve.html` | [20-crmw-pool-adjust-approve.md](20-crmw-pool-adjust-approve.md) | `CrmwPoolAdjustFlowApiTest` |
| 21 | CRMW池调库详情 | `crmw_pool_adjust_detail.html` | [21-crmw-pool-adjust-detail.md](21-crmw-pool-adjust-detail.md) | — |
| 22 | CRMW池调整历史 | `crmw_pool_adjust_history.html` | [22-crmw-pool-adjust-history.md](22-crmw-pool-adjust-history.md) | — |
| 23 | 信用债评级准入规则（主体内评分档矩阵） | `credit_bond_grade_rule.html` | [23-credit-bond-grade-rule.md](23-credit-bond-grade-rule.md) | — |
| 24 | 临时代码管理 | `temp_security_code.html` | [24-temp-security-code.md](24-temp-security-code.md) | — |
| 25 | 投资池开放日维护 | `pool_open_day.html` | [25-pool-open-day.md](25-pool-open-day.md) | `PoolOpenDayApiTest` |
| 26 | 禁投池调整 · ABS债申请（债级 调入/调出） | `forbidden_pool_adjust.html`（Tab「ABS债」） | [26-forbidden-abs-pool-adjust.md](26-forbidden-abs-pool-adjust.md) | `ForbiddenAbsPoolAdjustApiTest` |
| 27 | 存量证券批量调整（产品库 + 调入来源池） | `stock_security_batch_adjust.html` | [27-stock-security-batch-adjust.md](27-stock-security-batch-adjust.md) | `StockSecurityBatchAdjustServiceTest` |
| 28 | 证券池 Excel 导入 | `security_pool_excel_import.html` | [28-security-pool-excel-import.md](28-security-pool-excel-import.md) | `SecurityPoolExcelImportServiceTest` / `CommonFileControllerTest` |
| 29 | 定时任务管理（可视化启停/cron/执行） | `scheduled_task.html` | [29-scheduled-task.md](29-scheduled-task.md) | `ScheduledTaskServiceTest` / `AutoAdjustServiceTest` / `CrmwExpiredAutoOutServiceTest` / `CompanyOuterRatingNotAaMinusAutoOutServiceTest` / `CompanyOuterRatingAaMinusAutoInServiceTest` / `CompanySamePoolBondAutoInServiceTest` / `CompanyNewBondAutoInServiceTest` / `CompanyNotInPoolBondAutoOutServiceTest` / `WindCodeSyncServiceTest` / `TempSecurityCodePersistenceTest`（`GradeRuleAlertService` 暂无独立测试） |
| 30 | 恒生格式手动导出 | `hs_pool_manual_export.html` | [30-hs-pool-manual-export.md](30-hs-pool-manual-export.md) | `HsPoolManualExportServiceTest` |
| 31 | CRMW池批量调整（批量调入/调出） | `batch_crmw_pool_adjust.html` | [31-batch-crmw-pool-adjust.md](31-batch-crmw-pool-adjust.md) | `BatchCrmwPoolAdjustApiTest` / `BatchCrmwPoolAdjustServiceTest` |
| 32 | CRMW池 Excel 导入 | `crmw_pool_excel_import.html` | [32-crmw-pool-excel-import.md](32-crmw-pool-excel-import.md) | `CrmwPoolExcelImportServiceTest` / `CrmwPoolExcelImportApiTest` / `CommonFileServiceTest` |
| 33 | 基金池调整申请（调入/调出） | `fund_pool_adjust.html` | [33-fund-pool-adjust.md](33-fund-pool-adjust.md) | `FundPoolAdjustApiTest` / `FundPoolAdjustServiceTest` |
| 34 | 基金池查询 | `fund_pool_query.html` | [34-fund-pool-query.md](34-fund-pool-query.md) | `FundPoolQueryApiTest` / `FundPoolQueryServiceTest` |
| 35 | 基金池调整历史 | `fund_pool_adjust_history.html` | [35-fund-pool-adjust-history.md](35-fund-pool-adjust-history.md) | `FundPoolAdjustHistoryApiTest` / `FundPoolAdjustHistoryServiceTest` |
| 36 | 基金池调库审核与详情 | `fund_pool_adjust_approve.html` / `fund_pool_adjust_detail.html` | [36-fund-pool-adjust-approve-detail.md](36-fund-pool-adjust-approve-detail.md) | 待补充 |
| 37 | 基金净值导出 | `fund_nav_export.html` | [37-fund-nav-export.md](37-fund-nav-export.md) | — |
| 38 | 基金池 Excel 导入 | `fund_pool_excel_import.html` | [38-fund-pool-excel-import.md](38-fund-pool-excel-import.md) | `FundPoolExcelImportServiceTest` / `FundPoolExcelImportApiTest` / `FundPoolExcelImportPersistenceTest` / `CommonFileServiceTest` |
| 39 | 基金临时代码管理 | `temp_fund_code.html` | [39-temp-fund-code.md](39-temp-fund-code.md) | `TempFundCodeApiTest` / `TempFundCodeServiceTest` / `TempFundCodePersistenceTest` |
| 40 | 基金池批量调整（批量调入/调出） | `batch_fund_pool_adjust.html` | [40-batch-fund-pool-adjust.md](40-batch-fund-pool-adjust.md) | `BatchFundPoolAdjustApiTest` / `BatchFundPoolAdjustServiceTest` / `BatchFundPoolAdjustMapperTest` |
| 45 | 股票池批量调整（批量调入/调出） | `batch_stock_pool_adjust.html` | [45-batch-stock-pool-adjust.md](45-batch-stock-pool-adjust.md) | `BatchStockPoolAdjustApiTest` / `BatchStockPoolAdjustServiceTest` / `BatchStockPoolAdjustMapperTest` |
| 46 | 股票池 Excel 导入 | `stock_pool_excel_import.html` | [46-stock-pool-excel-import.md](46-stock-pool-excel-import.md) | `StockPoolExcelImportServiceTest` / `StockPoolExcelImportApiTest` / `StockPoolExcelImportPersistenceTest` / `StockPoolAdjustExcelSubmitServiceTest` / `CommonFileServiceTest` |
| 47 | CRMW规则提醒 | `my_matters.html?tab=crmwRuleAlert` | [47-crmw-rule-alert.md](47-crmw-rule-alert.md) | `CrmwRuleAlertTaskServiceTest` / `CrmwRuleAlertServiceTest` / `CrmwRuleAlertMapperTest` / `CrmwRuleAlertApiTest` |
| 48 | CRMW关联禁投自动出库 | `scheduled_task.html` | [48-crmw-forbidden-auto-out.md](48-crmw-forbidden-auto-out.md) | `CrmwForbiddenAutoOutServiceTest` / `CrmwForbiddenAutoOutMapperTest` |
| 49 | 研报查询 | `report_query.html` | [49-report-query.md](49-report-query.md) | `ReportQueryApiTest` / `ReportQueryMapperSqlTest` |

## 脚本工具数据初始化

- 前端入口：`docs/script_tool.html`，操作说明：`docs/module-tables-index.html#script-tool-initialization`。
- 以债券、基金、股票、全部四个 Tab 展示；同模块建表语句在左、Demo 数据在右，维护任务独立分区。
- 债券批量新增 `INIT_BOND_SCHEMA / INIT_BOND_DEMO`：通用业务、债券/主体/CRMW 和外部证券基础信息；不执行 AIS、基金/股票专属脚本，公共池、流程、附件、自选等共享数据会重置。
- 基金和股票复用 `INIT_FUND_SCHEMA / INIT_FUND_DEMO`、`INIT_STOCK_SCHEMA / INIT_STOCK_DEMO`，保留独立资产范围；要求公共池、流程、用户等配置已初始化，股票还要求附件与自选表已存在。
- 全库 `INIT_ALL_SCHEMA / INIT_ALL_DEMO` 用于本地完整环境：包含 `sql/`（含 `fund/`、`stock/`）全部建表和 Demo 脚本，覆盖 `znty_rrs`、`ais_inv_analysis`、`ais_inv_ods`，包括 AIS 用户角色与 Wind 基础数据。先执行公共脚本，再执行基金和股票专属脚本；空库先全库建表，再全库 Demo。`tool_table_row_counts.sql` 为查询工具，`tool_report_source_upgrade.sql`、`tool_abs_issuer_column_upgrade.sql` 为存量迁移工具，不参与初始化。
- 旧 `INIT_SCHEMA / INIT_DEMO / RESET_ALL` 执行范围不变，旧重建任务显示名称改为「重建通用业务演示环境」，避免与全库初始化混淆。
- Demo 按完整业务状态配套：`rrs_securityinfo`、`ip_adjust_security_snapshot` 及 `ip_adjust_security_snapshot_crmw` 新增 `abs_issuer / abs_issuer_code` 存放 ABS 实际发行人（计划管理人/信托/SPV，仅页面展示）；`issuer / issuer_code / inner_issuer_rating / rating_bondissuer / rating_bondissuer_agency` 五字段对 ABS 表示已认定的权益人/自选权益人（上游新 ABS 到来时五字段留空、实际发行人落 `abs_issuer / abs_issuer_code`，审批通过覆盖回写五字段）。`108008901.IB` 已在二级库，主档与审批快照均使用 `C10008`；其余 5 条从未成功入库的 ABS 主档五字段留空。在途场景只写自己的申请快照，不提前改主档身份。
- ABS 权益人采用「**在库或在途锁定，全部出库解锁**」规则：当 ABS 在 `ip_pool_status` 或 `ip_pool_status_crmw` 存在生效在库记录，或存在 `audit_status IN ('00','11')` 的在途申请时，锁定同一权益人不可修改；全部出库且无在途时解锁（主档保留上次权益人 `issuer*` 不清空，再次发起调库时默认预选上次权益人且允许自由改选，新申请审批通过后覆盖回写 `issuer*`）。主体联动自动入池只生成 `audit_status=00` 的待确认调库日志，不写入 `ip_pool_status` 或主档五字段；研究员确认主体后才转为 `audit_status=20` 并正式入池。未选主体时财报留空，CRMW 通用主档字段按实际来源保留。
- ABS 和担保债的普通/CRMW 申请快照必须在 `guarantor / guarantor_id / inner_guarantor_rating` 保存本次实际选定的单一评级主体，不能以 `issuer_code` 代替，也不能复制主档多担保人候选列表。Demo 中 `108008901.IB` 和 `DBB002.IB` 选择 `C10008`，`DBB003.IB` 选择 `C10010`。`DBB001.IB` 在产品库选择 `C10010`，批量调入一级库时选择 `C10008`。
- 配套主档和 AIS 已按本版初始化时，可通过「按模块重置 → 证券调库演示数据」重新生成修正后的快照及两类池状态；该操作会重置调库运行数据，不处理需要保留的存量业务记录。
- `rrs_security_pool_adjust_demo_data.sql` 同时重置并灌入普通证券及 CRMW 申请快照；主体观察池样本同步旗下已确定主体的未到期证券。证券调库模块重置同时重置 CRMW 当前池，避免旧组合引用已清理的场景日志。
- 投资池 Demo 保留原债券产品库，并补充 `bond_product1_root`（ID 162）及两个子库（163/164）。`MTN001.IB / DBB001.IB` 与 `CRMW001.IB / CRMW004.IB` 分别提供标的、凭证来源，支持 CRMW 批量跨子库配对。
- 14 个场景使用当前主数据、流程节点和真实用户，按批次清理，日志使用自增 ID；已通过主体禁止库场景同时配套 15/17 和旗下证券，证券申请逐笔保存快照。场景生成整批提交，异常时回滚。
- 配套的 Demo 池流程：观察池16、重点观察名单23的一般入/出使用113/114，快速及批量保留原配置；CRMW池18的一般、快速、批量入/出分别使用103/104、105/106、107/108，确保待审批及快速通过场景均来自池配置。
- 更新到本版 Demo 时，已有测试环境应执行「全部」Tab 的 `INIT_ALL_DEMO`，同时对齐三库主数据和运行态；缺表时先执行 `INIT_ALL_SCHEMA`。这些任务会重置对应演示数据，不用于保留业务数据的存量修补。
- 沿用 POST `/api/v1/scriptTool/queryScriptTaskList`、`executeScriptTask`；后者入参为 `taskCode / confirmText / currentUserId / currentUserName`，仍需任务专属确认文本，保留禁用开关、执行互斥、结果和审计。
- 验证：`ScriptToolServiceTest` / `ScriptToolApiTest`，前端 `tests/script_tool.test.js`；`DemoRuntimeConsistencyTest` 在独立 H2 库执行全库脚本和全部场景，实际运行分级提醒扫描，并验证重复初始化、单一评级主体快照、池状态、ABS 在库锁定与全部出库解锁及首次失败不绑定，不连接业务 MySQL。

## 调库业务全链路索引

调库是本平台的核心业务，涉及申请、批量、审核、查询多条链路，文档间相互引用：

- **单笔调入/调出申请**：[04](04-security-pool-adjust.md) — 检索证券 → 选目标池 → `checkAdjust` 校验 → `addAdjustLog` 提交（含直通流程即时入池）。
- **批量调入/调出申请**：[12](12-batch-security-pool-adjust.md) — 选目标池 → 批量勾选证券 → 编排层逐券 `checkBatchAdjust` / 分组 `submitAdjustLog`。配置了批量流程时追加并推荐该流程，整批共用批次号、附件和事务。
- **存量证券批量调整**：[27](27-stock-security-batch-adjust.md) — 目标限债券产品库（`bond_product_root` 子树启用叶子）。调入必选来源池，CRMW 库按 `ip_pool_status_crmw.security_code` 筛选标的证券。调出按目标池当前在池证券筛选。校验与提交复用证券池批量规则。
- **证券池 Excel 导入**：[28](28-security-pool-excel-import.md) — 下载模板 → 上传写 `sys_imp_tmp`/`sys_imp_tmp_detl` → 页面预览 → 校验 → 提交（`adjust_type=Excel导入`）；公共模板下载 `/api/v1/commonFile/downloadTemplate`。
- **审核/审批流转**：[05](05-security-pool-adjust-approve.md) — `submitAdjustAudit` 推进节点（抢占/会签/发起人），最终通过才落地 `ip_pool_status`。
- **查询入口**：[07](07-security-pool-query.md) 证券池当前状态查询、[10](10-adjust-history.md) 调库历史追溯、[06](06-my-matters.md) 我的待办/已办 + 分级规则提醒（第三页签，独立 `gradeRuleAlert` 接口）。
- **详情查看**：[11](11-security-pool-adjust-detail.md) 单只证券及批次完整业务上下文（只读 / 首次调库提交；修改节点重新提交在 [05]）。
- **禁投池查询视角**：[08](08-forbidden-pool-query.md) 当前在禁投池的证券、[13](13-forbidden-pool-history.md) 禁投池调库流水（`pool_type='forbidden'` 过滤）。
- **禁投池调整链路（主体级，独立于证券级调库）**：[15](15-forbidden-pool-adjust.md) 主体检索 → 选目标池（仅债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23)）→ `checkAdjust` 校验 → `addAdjustLogWithFiles` 提交；[16](16-forbidden-pool-adjust-approve.md) `submitAdjustAudit` 审批流转，通过后落地 `ip_pool_status`；主体在任意目标池出入生效时，`syncCompanyBonds` 同步旗下未退市、未到期（含当天）的 bond 大类债券（含普通债、ABS、crmw）；15/23 状态变化后按三个条件重新判定17；[17](17-forbidden-pool-adjust-detail.md) 主体调库只读 / 首次提交（修改节点重提在 [16]）。
- **禁投池调整 · ABS债（债级，独立接口）**：[26](26-forbidden-abs-pool-adjust.md) 与 [15] 同页 Tab「ABS债」→ 仅 `abs_flag=1` → 目标池仅债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23) → `/api/v1/forbiddenAbsPoolAdjust/*` 校验提交；**不**同步主体下其他债；非直通审批复用证券池审核页（`securityAdjust`）。**该模块源自证券池调整的 ABS 分支，业务逻辑基本同源；后续修改证券池调整的表单字段、预填、快照、主档回写或校验/落池规则时，须同步评估并一并修改本模块**。
- **主体池视角**：[09](09-company-pool-query.md) 当前在池的主体、[14](14-company-pool-adjust-history.md) 主体调库流水（`category_type='company'` 过滤，主体作为伪证券入池/调库）。
- **CRMW 池链路（凭证级，独立状态表 `ip_pool_status_crmw`）**：[18](18-crmw-pool-query.md) 当前在 CRMW 池的凭证（`audit_status='20'`）、[19](19-crmw-pool-adjust.md) 选 CRMW 凭证 + 标的证券 → 校验 → `addCrmwAdjustLogWithFiles` 提交（批次号 `CRMW` 前缀）、[31](31-batch-crmw-pool-adjust.md) 选 CRMW 叶子池 → 批量勾选凭证+标的组合 → 编排层逐组合 `checkCrmwAdjust` / `submitAdjustLog`（不注入 batch 流程）、[32](32-crmw-pool-excel-import.md) Excel 导入凭证+标的组合（目标池在页面选择，模板仅 CRMW代码/证券代码）→ 逐组合 `checkCrmwAdjust` / `submitAdjustLog`（`adjust_type=Excel导入`，不注入 batch 流程）、[20](20-crmw-pool-adjust-approve.md) `submitAdjustAudit` 审批流转落地 `ip_pool_status_crmw`、[21](21-crmw-pool-adjust-detail.md) 凭证调库只读 / 首次提交（修改节点重提在 [20]）、[22](22-crmw-pool-adjust-history.md) CRMW 组合调库流水（`pool_type='crmw'` 且 `crmw_scode` 非空，所有状态）。
- **基金池申请链路（基金级，独立运行表）**：[33](33-fund-pool-adjust.md) 基金检索 → 只读基础信息 → 选基金池 → 通用基金规则校验 → 一般流程提交；写 `ip_adjust_log_fund` / `ip_adjust_step_fund`，批次号使用 `FUND` 前缀。审核、详情和最终落池见 [36](36-fund-pool-adjust-approve-detail.md)。
- **基金池批量调整**：[40](40-batch-fund-pool-adjust.md) 选基金叶子池 → 跨页勾选基金与共享材料 → 逐基金复用单笔完整校验 → 整批统一填写评分、基金类型、分管领导审批并选择一般流程提交；每只基金的主项及关系项共用独立 `FUND` 批次号，提交失败整批回滚，继续基金专属审批链路。
- **基金池查询（基金级当前状态）**：[34](34-fund-pool-query.md) 查询 `ip_pool_status_fund` 中审批通过的记录，关联基金基础信息并回填投资池全路径；支持按池、基金、类型、入池时间和调整人筛选及 Excel 导出。
- **基金池调整历史（基金级全状态流水）**：[35](35-fund-pool-adjust-history.md) 查询 `ip_adjust_log_fund` 中未删除的全部审核状态记录，支持按池、基金、类型、提交时间、人员、方向和状态筛选及 Excel 导出。
- **基金净值导出**：[37](37-fund-nav-export.md) 按 `rrs_fundinfo` 查询基金基础信息，勾选基金并选择日期范围后，从 `rrs_fund_nav` 导出逐日单位净值；每只基金单独一个工作表。
- **基金池 Excel 导入**：[38](38-fund-pool-excel-import.md) 七列模板 → 通用临时表预览 → 基金完整校验和清空差集 → 独立来源整批提交；按服务器快照选择目标池的一般或批量流程，批量流程按配置直通或进入审批。
- **基金临时代码管理**：[39](39-temp-fund-code.md) 四项人工录入 → 可申请的 `L` 占位主档 → 从已有正式基金转正，分别处理在途引用与已在池成员；临时基金 O32 默认创建人工待办，开启 [开关](39-temp-fund-code.md#6-o32-节点) 后自动通过。取消允许引用并置 `D`；删除无未删除核心引用时只软删登记，保留主档。
- **基础配置**：[01](01-flow-definition.md) 审批流程定义（设计器/节点/版本）、[02](02-investment-pool.md) 投资池树/关系/流程/权限维护、[03](03-rule-manager.md) QLExpress 风控规则与测试用例、[23](23-credit-bond-grade-rule.md) 信用债期限×主体内评分档→投资池准入矩阵、[24](24-temp-security-code.md) 临时代码录入/更新正式证券/取消发行、[25](25-pool-open-day.md) 投资池开放日区间维护（`ip_pool_open_day`，配合池级 `open_day_adjust`）、[29](29-scheduled-task.md) 定时任务可视化管理（`sys_scheduled_task` 启停/cron/手动执行/执行历史；**新增任务须评估执行顺序**，见该文档 4.1 / 4.2）。

> **三类调库同构说明**：证券池调库（[04]/[05]/[11]）、禁投池调整（[15]/[16]/[17]，主体级）、CRMW 池调库（[19]/[20]/[21]，凭证级）在校验规则、流程快照、审批流转、`audit_status` 状态枚举上完全同构。差异：①操作对象分别为证券 / 主体 / CRMW 凭证+标的证券；②落地表分别为 `ip_pool_status`（`pool_type` 区分）/ `ip_pool_status`（主体级；债券禁止库15与黑名单质押库17另由 `syncCompanyBonds` 同步旗下 `security_status!='D'` 且符合摘牌日入池条件的 bond 大类债券，含普通债、ABS、crmw；17按主体三个条件统一判定）/ `ip_pool_status_crmw`（独立表，`pool_type='crmw'`）；③批次号前缀 `BOND` / `COMP` / `CRMW`。另：创建 `ip_adjust_step` 人工 pending 时须排除本批次在其他节点（`flow_node_id != 目标节点`）已提交或审批通过（submit/approve）的处理人（同一人不能跨环节；发起人/修改节点回退除外；reject/pending/skipped/auto_process 及目标节点自身历史不排除，保证驳回重提后原驳回人与同节点会签人可再次处理；剔光报错）；O32/系统自动步骤同样按此排除，剔光则写空处理人 `auto_process`。

核心状态枚举（`ip_adjust_log.audit_status`，三类调库通用）：`-1`无效 / `00`流程中（待审批/审批中） / `11`驳回待修改 / `20`审批通过 / `21`审批驳回 / `32`O32自动审批 / `99`发起人已撤回。仅 `20` 落地池状态。

## 股票业务链路

| 页面 | 需求 | 核心模块 | 测试 |
|---|---|---|---|
| 股票池调整 | [41](41-stock-pool-adjust.md) | StockPoolAdjust | StockPoolIntegrationTest / StockPoolApiTest |
| 股票池批量调整 | [45](45-batch-stock-pool-adjust.md) | BatchStockPoolAdjust / StockPoolAdjust | BatchStockPoolAdjustApiTest / BatchStockPoolAdjustServiceTest / BatchStockPoolAdjustMapperTest / StockPoolIntegrationTest |
| 股票池 Excel 导入 | [46](46-stock-pool-excel-import.md) | StockPoolExcelImport / StockPoolAdjust | StockPoolExcelImportServiceTest / StockPoolExcelImportApiTest / StockPoolExcelImportPersistenceTest / StockPoolAdjustExcelSubmitServiceTest |
| 股票池查询 | [42](42-stock-pool-query.md) | StockPoolQuery | StockPoolIntegrationTest / StockPoolApiTest |
| 股票池调整历史 | [43](43-stock-pool-adjust-history.md) | StockPoolAdjustHistory | StockPoolIntegrationTest / StockPoolApiTest |
| 股票审核/详情 | [44](44-stock-pool-adjust-approve-detail.md) | StockPoolAdjustFlow / StockMyMatters | StockPoolIntegrationTest / MyMattersMapperSqlTest |

股票独立运行表、STOCK 批次及整组落池；单笔提供一般/快速流程，批量仅一般流程、每只股票独立批次且提交失败整批回滚。SQL 和工具任务见 [股票脚本说明](../sql/stock/README.md)。股票Excel导入见 [46](46-stock-pool-excel-import.md)，四列模板，支持按目标池配置选择一般或批量流程，按来源整批事务写入。前端 Node 测试见 tests/stock_pool_excel_import.test.js / tests/stock_pool.test.js / tests/batch_stock_pool_adjust.test.js / tests/my_matters.test.js。

## 通用业务约束

- 所有分页查询均支持 `pageIndex`、`pageSize`，空筛选条件表示查询全部可见数据。
- 前端负责字典 code 到中文名称的映射，后端返回原始 code。
- 删除优先遵循各模块既有逻辑删除或级联规则，不允许产生悬空业务引用。
- 流程、规则、投资池、证券、用户和角色之间的关联必须引用有效数据。
- 涉及审批的操作必须保留调整日志和步骤记录，最终池状态只由已生效结果产生。
- **研究管理跨页跳转**（查询/历史/事宜 → 审核或详情）：当前工作台内走 `RrsWorkbench.openDetailTab`（`znty-rrs-ui/js/api.js`），按对象+批次新开页签、同键复用；列表 iframe 不 `location.href`。审核/详情「返回」先 `closeActiveTab()`（仅动态页签返回 true），禁止 `history.back()`。带代码进入申请页须走 `applyUrlSecurityOrList` / `applyUrlCompanyOrList` / `applyUrlCrmwOrList`，不能只 `loadList()`。主体点代码进禁投主体详情，不要套证券详情。CRMW 页签键须含 `crmwScode`。完整约定见前端 `AGENTS.md` 工作台节。
- **跳转层可回退**：新开 Tab 仅前端导航。公司工作台不兼容时，跨页跳转应还原为 iframe 内 `location.href` + 详情 `history.back()`，后端接口不用改。`applyUrl*`、主体进禁投详情、事宜第三页签可保留。对照见前端 `docs/version-changelog-20260815-workbench-nav.html` 第 0 节。

## 测试分层

- 当前 `controller` 目录下的 MockMvc 测试覆盖页面实际路由、请求体反序列化和统一响应结构。
- Service 现有单元测试覆盖调库步骤推进、人员权限和流程处理逻辑。
- 财报四期与批量保存测试：`SecurityPoolAdjustFinancialPersistenceTest` 使用 H2 和实际 Mapper/事务代理覆盖缺失报告、新增、整期指标覆盖、非页面字段保留与批量回滚。H2 2.3.232 需要 Java 11 以上运行时，JDK 8 下该集成测试明确跳过；建议使用本机 JDK 17 执行 `mvn "-Dtest=SecurityPoolAdjustFinancial*Test,SecurityPoolAdjustApiTest" test`，工程源码目标仍为 Java 8。
- 数据库集成测试应使用 Demo SQL 初始化后执行，重点验证跨表引用、事务回滚和状态一致性。

### 我的事宜业务入口维护

债券、基金、股票事宜按业务隔离，用户/角色入口名单固定在 `BusinessPermissionMapper.xml/queryBusinessDomainList` 的 SQL 中，修改后重新部署。入口仅在新页面 mounted 时查询一次启用的直接所属角色，不继承父子角色；角色变化在下次真正加载页面时更新显示，返回页签只刷新数据。各业务后端不校验入口名单，事项范围和审批接管沿用 `AdminUserIdUtil` 的旧管理员 ID 规则。固定名单、维护方式与股票扩展说明见 [06 我的事宜](06-my-matters.md)。当前演示身份需在正式环境替换为可信后端登录上下文。


## 主档差异提示覆盖范围（2026-10-14）

本功能只附加只读提示，保留原取数、编辑、调库判断及提交行为。以下核对基于当前页面入口、Service 和 Mapper，不把流程模板快照、导入预览快照或手工评分/意见当成证券基础信息快照。

| 业务范围 | 当前基础信息来源及入口 | 处理结论 |
|---|---|---|
| 证券池申请/详情/审核（[04]、[05]、[11]） | 主档 + 最新证券快照，或指定申请快照 | 已覆盖 |
| 主体禁投池 ABS 债申请（[26]） | 独立申请直接读取主档，用户可编辑；历史详情/审核复用证券池页面 | 已覆盖申请及共用详情/审核 |
| CRMW 申请/详情/审核（[19]、[20]、[21]） | 标的证券使用主档 + CRMW 最新快照，或指定申请快照 | 已补齐三个页面的标的证券提示 |
| CRMW 凭证基本信息 | `CrmwPoolAdjustService.queryCrmwDetail` 直接读取主档 | 沿用原逻辑，不重复增加对比 |
| 证券池/CRMW 查询与调整历史、禁投池债券查询 | 详情入口复用上述已覆盖的证券池/CRMW 详情页 | 无需在列表重复接入 |
| 禁投池主体申请/详情/审核（[15]、[16]、[17]） | `ForbiddenPoolAdjustService.queryCompanyDetail` 直接读取主体当前数据 | 未发现历史证券快照混用，保持原样 |
| 基金申请/详情/审核（[33]、[36]） | `FundPoolAdjustService.queryFundDetail` 读取基金主档，基础信息只读 | 未发现同类混用，手工基金评分不是主档字段 |
| 股票申请/详情/审核（[41]、[44]） | `StockPoolAdjustService.queryStockDetail` 读取股票主档，基础信息只读 | 未发现同类混用，手工股票评分不是主档字段 |
| 批量调库、Excel 导入预览、临时代码维护 | 没有复用单笔历史证券信息表单；导入快照用于独立提交校验，临时代码维护是主档登记/转换 | 不新增本次差异装饰，保留各自校验与维护行为 |

统一开关位于前端 `js/security_master_diff.js` 的 `window.RrsSecurityMasterDiff.enabled`，设为 `false` 后刷新页面即可关闭额外请求和提示。共享后端接口为只读 `securityPoolAdjust/querySecurityMasterDetail`。当前比较覆盖有主档对应项的基本信息字段，排除市场关联、ABS 权益人/自选权益人名称、财务数据、池状态、附件及审批意见。
