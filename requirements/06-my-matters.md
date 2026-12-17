# 我的事宜：业务隔离与入口显示

## 1. 入口与范围

页面 `pages/my_matters.html`，接口前缀 `/api/v1/myMatters`。页面先查询可显示的业务入口，事项查询按所选业务调用独立查询模块。

| 业务 | 查询服务 / Mapper | 运行表 | 场景 |
|---|---|---|---|
| `bond` 债券 | `BondMyMattersService` / `BondMyMattersMapper.xml` | `ip_adjust_log`、`ip_adjust_step` | `securityAdjust`、`forbiddenCompanyAdjust`、`crmwAdjust` |
| `fund` 基金 | `FundMyMattersService` / `FundMyMattersMapper.xml` | `ip_adjust_log_fund`、`ip_adjust_step_fund` | `fundAdjust` |
| `stock` 股票 | `StockMyMattersService` / `StockMyMattersMapper.xml` | `ip_adjust_log_stock`、`ip_adjust_step_stock` | `stockAdjust` |

页面通过用户和角色名单决定显示哪些业务入口，当前所选业务决定查询模块。投资池查看、调整或导入权限独立。

## 2. 业务入口显示

`MyMattersService` 直接调用 `BusinessPermissionMapper.queryBusinessDomainList(Long)`，参考 `queryBusinessDomainByRole` 按用户启用角色的直属上级部门名称返回 `BusinessDomainDto`（仅含 `businessDomain`），并保留管理员用户 `1` 的全入口。

| 匹配规则 | 显示业务 |
|---|---|
| 用户 `1`（管理员） | `bond` / `fund` / `stock` |
| 启用直属角色的上级部门 `p.name = '固定收益研究部'` | `bond` |
| 启用直属角色的上级部门 `p.name = '基金研究'` | `fund` |
| 启用直属角色的上级部门 `p.name = '权益研究部'` | `stock` |

- 管理员直授与直接所属启用角色对应的部门业务取并集并去重。角色来自 `ais_inv_analysis.t_sys_user_role` 与 `t_sys_role.enable=1`，通过 `p.id = r.parent_id` 仅匹配直属上级部门名称，不递归更深层级。
- 入口仅在新页面 `mounted` 时查询一次；返回工作台页签、切换业务、查询和分页只刷新数据，不重新查询入口。
- 入口查询不会为保留管理员 ID 自动添加入口；无匹配部门角色的 `10000–10100` 用户不显示业务入口。
- 后端事项分页、流程下拉、详情、步骤、附件、审批和提醒不校验入口名单。业务缺失或未知业务仍返回明确业务错误。
- 事项范围与审批接管沿用 `AdminUserIdUtil`：用户 ID `1` 或整数闭区间 `10000–10100` 为管理员；普通用户仅处理本人待办，不能处理他人或无处理人的步骤。管理员同时有自己的待办时优先处理本人待办，沿用现有代办意见标识。
- 原会签、抢占、审批状态、驳回修改、发起人回避和事务校验保留。

首版仍使用纯前端演示登录和请求中的 `currentUserId` / `handlerId`，用于演示验证。正式环境必须改为可信的后端登录上下文，不能信任客户端提交的用户身份。

## 3. 各状态范围

| 页签 | 普通用户 | 管理员 |
|---|---|---|
| 待处理 pending | 当前步骤处理人是本人，取该申请最新本人 pending 步骤 | 该业务全部待处理事项 |
| 已完成 completed | 本人参与且整个批次不存在 pending，取最新步骤 | 该业务全部已结束事项 |
| 我发起的 initiated | `adjuster_id=currentUserId`，含进行中及结束 | 同样只查本人发起 |

流程下拉只取该业务可见的本人发起/参与事项涉及的有效流程；管理员可取该业务全部事项的流程。不同业务独立 SQL、筛选和分页。

## 4. 接口

以下均为 POST，路径带 `/api/v1/`。

| 路径 | 必传字段 | 返回 |
|---|---|---|
| `myMatters/queryBusinessDomainList` | currentUserId | `[{businessDomain}]`，固定 bond→fund→stock 顺序，只返回已接入且符合显示名单的业务 |
| `myMatters/queryMyMattersPage` | businessDomain,currentUserId,stepStatus(pending/completed) | `PageResult<MyMattersDto>` |
| `myMatters/queryMyMattersPageByRole` | currentUserId,stepStatus(pending/completed) | `PageResult<MyMattersDto>`，按角色确定业务 |
| `myMatters/queryMyInitiatedMattersPage` | businessDomain,currentUserId | `PageResult<MyMattersDto>` |
| `myMatters/queryFlowOptionList` | businessDomain,currentUserId | `List<FlowOptionDto>` |

`queryMyMattersPageByRole` 根据用户启用角色的直属上级名称，依次匹配固定收益研究部（`bond`）、权益研究部（`stock`）、基金研究（`fund`），用首个匹配值作为 `businessDomain` 调用现有分页查询。未匹配时使用 `other`，由现有分页校验返回业务未接入错误。

分页与我发起的支持 `flowIds`、`securityCode`、`securityShortName`、`startDateStart/End`、`processDescription`、`auditStatus`、`pageIndex/pageSize`；待处理/已完成还支持 `initiatorName`。债券事项、规则提醒和 CRMW 规则提醒的证券代码按前缀匹配。基金/股票 Mapper 将代码/名称筛选映射为各自主档列。

列表摘要包含 `businessDomain`、`businessScene`、`objectCode/objectName`、`adjustLogId`、`adjustBatchNo`、`stepId`、目标池、流程名称、步骤名称、步骤/审核状态、流程描述、发起人及开始时间；保留各业务定位字段 `securityCode` / `crmwScode` / `fundCode` / `stockCode` 等。

债券、基金和股票的调库日志均有 `adjust_batch_no`，列表按同一批次号匹配待办步骤。列表同时返回布尔字段 `canProcess`，供操作按钮和流程描述链接统一决定入口。审核状态为 `00` 或 `11` 且在审核页查询的批次范围内存在实际可处理的 `pending` 步骤时为 true：普通用户须为步骤处理人；若同时为发起人，还须是 `approval_strategy=initiator` 且审批节点存在 `submit/resubmit` 出边的发起提交/修改语义节点（基金、股票同时校验节点审批配置）。管理员沿用既有代办规则。会签时不依赖列表最新步骤是否属于本人；没有本人待办、仅曾参与或申请终态时为 false。

各业务审批由原业务审批服务执行；不新增通用审批 SQL。附件查询必须带业务编码，后端只选择固定的债券/基金/股票日志表；附件读取与下载保留记录、文件和路径校验，不增加独立业务授权检查。

## 5. 页面与导航

- 仅有一个业务入口时自动使用该业务，隐藏顶部业务 Tabs 且不留占位；有多个入口时显示债券/基金/股票业务 Tabs，默认选择第一个并允许切换；无入口时保留空状态。下方保留待处理、已完成、我发起的；只有债券显示分级规则提醒。
- 新页面 mounted 时查询一次业务选项，默认选第一个显示业务；无业务入口时显示空状态。返回事项页只刷新当前业务的列表、流程选项和角标。
- 切换业务清空筛选、流程选项、列表及角标，重置分页并加载新业务。代码/名称标签随业务切换。
- 异步请求使用业务、视图版本及列表请求序号判定归属。旧响应、旧错误和债券→基金→债券的旧请求不能更新新视图。
- 进入页面或切换业务时：当前状态加载完整列表，其他状态以 pageSize=1 取 total；查询与状态切换只刷新当前状态及角标。基金和股票不请求债券提醒。
- 场景路由映射打开原有审核/详情页；基金进入 `fund_pool_adjust_approve.html` / `fund_pool_adjust_detail.html`，独立携带 fundCode 参数；股票进入 stock_pool_adjust_approve.html / stock_pool_adjust_detail.html，独立携带 stockCode 参数。
- 审核/详情页不查询业务入口。审核页优先展示本人待办，无本人待办时管理员（ID 为 1 或整数 10000～10100）展示首个待办，其他人返回 null 并禁用审批操作。后端提交沿用相同管理员口径和数据库实际步骤的处理资格校验。
- 所有事项 Tab 的操作按钮与流程描述链接统一按 `canProcess` 判断：true 显示「处理」并打开审核页（entryMode=process），false 显示「查看」并打开只读详情（entryMode=view）。「我发起的」处于流程中并不自动获得处理资格；轮到本人提交/修改或管理员可代办时才显示「处理」。最终提交仍由原审批服务重查资格。工作台页签键包含业务代码和场景、记录/批次，防止不同表相同 ID 混用；无工作台时回退 location.href。
- 债券保留证券、禁投主体、CRMW 路由；禁投 ABS 债仍走证券路由。
- 默认第 1 页，每页 10 条，page-sizes=[10,20,50,100]，保持原有日期、状态 Tag、池全路径和表格布局。
- 「主体下ABS债券自动入库（区分已确认发行人和未确认发行人）（仅债券）」在 `enableIn` 和 `enableUnconfirmedIssuerIn` 均开启时，才为未确认发行人的 ABS 生成 `absCompanySync` 入池提醒和 `absIdentityPending` 待确认日志。主体审批只处理主体调整项。

### 分级规则提醒

继续使用 `gradeRuleAlert/queryAlertPage` 与 `editAlertProcessed`，不检查业务入口名单。提醒保持共享口径，不按事项处理人过滤，不混进审批 SQL。列表支持按证券代码、规则类型（`grade` 分级规则 / `absCompanySync` ABS 主体联动）和状态查询；规则类型为空的历史记录按分级规则兼容展示。排序先按扫描批次时间，再按规则类型、证券代码、主体身份上下文、当前投资池和主键，保证同一批次下相同证券代码相邻且分页稳定。普通提醒「去调库」新开证券池调整页，标记处理只更新提醒；ABS 主体联动提醒改为选择权益人后「确认主体」或「忽略入池」，发行主体下拉与证券池调整页权益人一致，选项展示主体全称、关系类型标签（担保人/差额支付承诺人/债务主体/原始权益人）和最新内评，选中后显示“全称（类型）”。自选权益人弹窗与证券池调整页保持一致，统一调用 `securityPoolAdjust/querySelfSelectedRightsHolderList`（不分页，最多返回 100 条），提供主体编码/全称查询、重置、单选高亮和确认选择。确认主体会把本条提醒对应的 absIdentityPending 待确认日志转为 audit_status=20 并写入在池状态；忽略入池会将待确认日志置为 audit_status=-1，不写入池状态，提醒本身保留为已处理，避免定时任务重复补回。改造前已经直接落池的旧记录仍兼容软删除；人工调库记录、流程步骤和快照不受影响。旧 `grade_rule_alert.html` 仍重定向本页 `?tab=gradeRuleAlert`。

## 6. SQL 名单维护

- 业务入口规则在 `BusinessPermissionMapper.xml/queryBusinessDomainList` 中维护，按启用角色的直属上级部门名称（`固定收益研究部`→债券、`基金研究`→基金、`权益研究部`→股票）匹配，管理员用户 `1` 保留全部入口；修改 XML 后重新部署生效。
- 每次真正加载我的事宜页面时重新查询 AIS 的直接所属启用角色及其直属上级部门。角色停用或移除用户的角色关联后，下次真正加载页面更新入口显示；管理员用户 `1` 直授不随角色移除消失，其他有效部门角色来源同样保留。
- 股票已接入独立查询模块、stockAdjust 场景和审核/详情路由；入口按直属上级部门 `权益研究部`（及管理员用户 `1`）返回，不将股票查询合入债券/基金 Mapper。

首版不新增权限维护页面。

## 7. 验证

- `MyMattersMapperSqlTest`：真实 MyBatis + H2 执行业务入口与事项 SQL，覆盖固定用户/多角色并集、禁用角色、入口不隐式扩展管理员 ID、普通用户与旧管理员范围、独立待办/已办/我发起、同批次结束、业务筛选和流程选项。
- `MyMattersServiceTest`：入口直接查询、业务必传、独立业务分派，事项分页/我发起/流程下拉不再次读取入口名单。
- 各业务 FlowService 原有回归用例保留会签、抢占、旧管理员代办及驳回修改验证。
- 前端 `node --test tests/my_matters.test.js`：脚本语法、业务重置、快速切换、旧响应与旧错误、角标、路由页签键、入口每页面一次查询、返回页签只刷新数据、附件业务透传、详情不读取入口和待办步骤定位。

## CRMW规则提醒独立页签

债券业务新增“CRMW规则提醒”页签，URL `?tab=crmwRuleAlert`。列表与现有主体债/ABS提醒分别查询、分页和计数，展示凭证、标的、创设方、最新内评、当前池、风险原因及处理人和时间。去CRMW调库携带凭证和标的；主体禁投调整携带创设方代码；标记已处理只更新提醒。规则、接口、独立表和审计详见[47 CRMW规则提醒](47-crmw-rule-alert.md)。
