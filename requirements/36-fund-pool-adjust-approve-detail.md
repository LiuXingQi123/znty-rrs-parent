# 36 基金池调库审核与详情

## 功能范围

基金池审核和详情页面沿用证券池调库审核、详情的交互结构，基金数据始终使用基金专属运行表。审核页支持读取基金基础信息、当前基金池状态、批次调库记录和流程步骤，并提交当前待办的通过或驳回意见；详情页只读展示上述业务上下文。

## 页面

- `fund_pool_adjust_approve.html`：基金池调库审核。
- `fund_pool_adjust_detail.html`：基金池调库详情。
- 两页使用独立 CSS，沿用工作台详情页签返回方式和 `pool-adjust-workflow-page` 底部布局约定。
- URL 参数：`fundCode` 与 `adjustLogId` 或 `adjustBatchNo`。
- 详情包括基金基础信息、当前所在基金池、批次调库记录、原因建议和流程步骤。
- 审核页和详情页的调库记录字段顺序统一为：基金代码、投资池名称、调整类型、调整方向、调整原因、基金报告、其他材料、提交时间、审批流程、审核状态。
- 审核页和详情页的当前流程状态表格沿用证券池调库详情的字段顺序：步骤名称、步骤结果、开始时间、处理人、处理结果、处理时间、处理意见；包含节点合并、当前处理人强调和行状态样式。
- 「审核审批」标题右侧同行显示「当前步骤：步骤名称」，复用「流程名称」的 `el-tag size="mini" type="info"` 标签样式（仅存在 `currentPendingStep` 时）；内容区全宽展示处理意见，去掉处理结果/审核结果单选项。固定底栏正向主按钮调用 `submitAudit('approve')`，负向危险描边按钮调用 `submitAudit('reject')`：修改阶段显示「提交/终止流程」，普通审核阶段显示「通过/驳回」。
- `isModifyAuditStage` 根据当前申请 `auditStatus='11'` 或当前待办名称含「修改」识别修改阶段，与证券池审核页一致。驳回/终止流程须填写处理意见且二次确认，取消确认不提交；处理期间两个操作按钮均禁用，仅本次点击按钮显示 loading。

## 接口

统一使用 POST，接口前缀 `/api/v1/fundPoolAdjust`：

| 接口 | 用途 |
|---|---|
| `queryFundDetail` | 查询基金基础信息 |
| `queryFundPoolStatus` | 查询审批通过的基金池状态 |
| `queryAdjustLogList` | 查询指定基金的批次调库记录；未指定批次时仅查进行中记录 |
| `queryAdjustStepList` | 查询批次流程步骤 |
| `submitAdjustAudit` | 提交审批动作并推进流程 |

审核请求字段：`adjustLogId`、`adjustBatchNo`、`stepId`、`processAction`（`approve` / `reject`）、`processComment`、`handlerId`、`handlerName`。

审核请求还支持可选的 `adjustReason` / `adjustAdvice`：仅驳回待修改（`11`）且当前用户有 `pending` 的 `initiator` 待办时可编辑，重新提交 `approve` 时发送，终止流程不发送。后端根据流程的 `resubmit` 路由确认修改节点，校验同批全部日志为 `11`、当前用户为原发起人或管理员（由 `AdminUserIdUtil` 识别），仅更新当前待办所属批次的 `ip_adjust_log_fund`。未传字段保持原值，空字符串允许清空，每项最多 1000 字，核对条件更新数量；文本保存与步骤流转处于同一事务，失败整体回滚。

## 状态与落库

- 审核步骤写入 `ip_adjust_step_fund`，日志状态写入 `ip_adjust_log_fund`。
- 通过流程最终节点时将批次日志更新为 `20`，调入写入 `ip_pool_status_fund`，调出逻辑删除目标池有效状态。
- 驳回待修改、审批驳回和撤回分别使用 `11`、`21`、`99`；非 `20` 状态不落池。
- 基金池数据与证券池、CRMW 状态表隔离。

## 临时基金与 O32

- 正式基金自动通过 O32。有效临时登记 `status=temporary/is_deleted=0` 的基金默认创建人工待办，处理人可提交通过或驳回。开启 [O32 开关](39-temp-fund-code.md#6-o32-节点) 后，临时基金也自动通过。
- 转正更新在途基金日志的代码、名称和类型，不改已有步骤或自动代审；后续 O32 读取最新代码，正式基金使用现有自动处理规则。
- 正式代码在同池已有在途申请仍允许临时引用转正，最终审批重新检查当前准入和其他在途流程，排除当前批次。
- 取消发行不撤销旧步骤或在池状态，不新增自动拒绝、自动恢复；临时主档置 `D`，最终落池前的既有基金状态校验仍生效。
- 普通 `auto` 节点行为保留，已终态历史日志不改码。完整规则见 [39 基金临时代码管理](39-temp-fund-code.md)。

## 业务入口与处理范围

我的事宜的用户/角色名单仅控制新页面初次加载时的业务入口显示；本业务查询、详情、步骤、附件和审批不校验该名单。后端通过 `AdminUserIdUtil` 统一识别管理员（用户 ID 为 1 或整数 10000～10100）：普通用户仅处理本人待办，不能处理他人或无处理人的步骤；管理员可接管待办，优先处理本人步骤。原状态、会签、驳回修改及池查看、调整、导入权限保留。详见 [我的事宜](06-my-matters.md)。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。
