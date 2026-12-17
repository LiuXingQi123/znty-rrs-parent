# 证券池调库详情需求说明

> 前端页面：`security_pool_adjust_detail.html`（列表 + 详情两视图）
> 后端前缀：`/api/v1/securityPoolAdjust`（查询/校验/提交）、`/api/v1/securityPoolAdjustFlow`（修改节点重新提交）
> 角色定位：申请人、审批人和审计人员查看单只证券及其调库批次的完整业务上下文（池状态、历史记录、流程步骤），并可对未终结流程执行后续动作。


### 证券市场与历史展示

证券主档仅保留当前 `wind_code`，主档保留独立外部 `sec_id`，末尾追加 `market VARCHAR(10) DEFAULT NULL`，与 Wind `EXCHMARKET` 原值一致。市场经统一服务直接读取 `rrs_securityinfo.market`（银行间使用 NIB），临时代码使用登记市场。详情返回 `marketCode`、只读 `relatedMarketCodes: [{ windCode, marketCode }]`，按 Wind ISIN 关联同券代码，同市场多个代码完整展示。同券关联市场与投资池投资市场共用 `MarketCode` 集合（`SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`），不另设白名单。先按 Wind `EXCHMARKET` 筛选主代码和关联代码，再查询本地主档；范围外代码不参与关联展示、关联校验和关联出入库，缺少主档不阻断，范围内缺少主档或市场仍报错。不按代码后缀或 `S_INFO_EXCHMARKET` 推断；目标池勾选的市场仍是逐券入池限制，不用于裁剪同券集合。证券池、ABS、CRMW、批量、Excel 及临时转正复用同一查询。旧市场字段不再提交、写主档或写证券/CRMW 快照。历史详情和审批在读快照后补查当前关联关系，其他业务信息保留原快照。每条实际代码按自身市场独立校验。

---

## 0. 重要现状说明（与"修改节点重新提交"的真实归属）

经逐行读源码确认，详情页 `security_pool_adjust_detail.html` **只区分两种有效模式**：`view`（只读）与 `adjust`（首次调库提交）。URL 传入 `entryMode='process'` 会被归一化为 `view`。

- 详情页**没有** `audit_status='11'` 识别逻辑、**没有调用** `/api/v1/securityPoolAdjustFlow/submitAdjustAudit`。
- `adjust` 模式的提交走 `addAdjustLog`（创建全新记录，初始状态 `00`/`20`），是**首次调库申请本身**，不是修改节点重新提交。
- **真正的「修改节点重新提交」（audit_status='11'）发生在 `security_pool_adjust_approve.html`**，通过 `submitAdjustAudit` 完成（详见 [05-security-pool-adjust-approve.md](05-security-pool-adjust-approve.md)）。
- `addAdjustLog` 永远是创建新 `ip_adjust_log` 记录，不会更新已存在的 `11` 记录。

---

## 1. 页面概览

单文件 Vue2 + ElementUI 应用，根容器 `#security_pool_adjust_detail`，内部两个互斥页面由 `currentPage` 控制：
- **list 页**：证券搜索 + 分页表格，点「调库」按钮内嵌跳到 detail 页（`handleAdjust`）。
- **detail 页**：调库详情主体，含 7 个 `section-card` 区块，CSS `order` 控制顺序：

| order | 区块 | 标题 | 显示条件 |
|---|---|---|---|
| 1 | section-bond-info | 证券基本信息 | 始终 |
| 2 | section-current-pools | 当前所在池 | 始终 |
| 3 | section-adjust-log | 调库记录 | `isViewMode` |
| 4 | section-flow-status | 当前流程状态 | `isViewMode` |
| 5 | section-adjust-op | 调库操作（步骤1选池） | `isAdjustMode && adjustStep===1` |
| 6 | section-adjust-review | 调库校验结果（步骤2） | `adjustStep===2` |
| 7 | section-reason-advice | 原因和建议（步骤2） | `adjustStep===2` |

顶栏含返回按钮 + 标题（`pageTitle`：adjust 模式显示「证券池调库」，否则「证券详情」）+ 证券代码/简称徽标。

### 1.1 entryMode 模式区别

| 模式 | 来源 | 页面表现 |
|---|---|---|
| `view` | URL `entryMode=view/省略/process`，或从 `forbidden_pool_query.html`、`security_pool_adjust_history.html`、`security_pool_query.html` 跳入（均传 `entryMode=view`） | 只读：显示证券信息、当前池、调库记录、流程步骤；隐藏调库操作区 |
| `adjust` | URL `entryMode=adjust`，或 list 页「调库」按钮 `handleAdjust` | 可调整：隐藏调库记录/流程步骤区，显示调库操作区（步骤1选池→步骤2校验→提交） |
| `process` | URL `entryMode=process` | **在详情页中等同 view**（归一化）；真正的 process 处理在 `approve.html` |

### 1.2 初始化加载接口（并发）

`created` 设 baseURL，调 `initStandaloneDetailPage`：
1. 从 URL 取 `securityCode`/`windCode`、`targetPoolId`、`adjustLogId`/`adjust_log_id`、`adjustBatchNo`/`adjust_batch_no`、`entryMode`；`adjustStep=1`。
2. 调 `loadDetailData(securityCode)`，用 `Promise.all` **并发**5 个接口：
   - `querySecurityDetail` `{ securityCode }` → 证券基本信息。adjust 模式且无调库日志 ID 时传 `newAdjustment: true`，按主档初始化新申请
   - `queryAdjustPoolList` `{ securityCode, adjustDirection:'in', currentUserId }` → 可调入池
   - `queryAdjustPoolList` `{ securityCode, adjustDirection:'out', currentUserId }` → 可调出池
   - `querySecurityPoolStatus` `{ securityCode }` → 当前所在池（证券+主体）
   - `queryAdjustLogList` `{ securityCode, adjustBatchNo }` → 调库记录
3. 并发完成后**串行**：组装调入/调出树（`buildPoolTree`）、过滤已在池、构建互斥映射、`loadLogAttachments`（加载每条记录附件）、`loadFlowSteps`（加载流程步骤）。

---

## 2. 各模式逻辑

### 2.1 view 只读模式

- `isViewMode=true`、`isSecurityInfoReadonly=true`（所有证券字段 `el-input :disabled`）。
- 展示：证券基本信息（`el-descriptions` 3 列；赎回/含权债剩余期限 **年**；「剩余期限(天)」隐藏保留，「证券期限」只读展示 `dateExistsStr`）、发行主体最近三年及一期财务数据（只读）、当前所在池、调库记录表、当前流程状态表。
- 按钮：仅顶部「返回」。`backToList()` 先 `RrsWorkbench.closeActiveTab()`（工作台动态页签关闭后回到来源页）；未关页签则回本页列表或跳 `security_pool_adjust.html`。禁止 `history.back()`（iframe 共用历史会回到错误页）。调库记录/流程区内**无**操作按钮（`showLogUploadActions=false`，信评报告/其他材料的「选择报告」「上传附件」按钮均隐藏）。
- 已结束记录（`audit_status` ∈ `20/21/99/-1`）同样以 view 模式只读展示，无任何提交入口。

### 2.2 adjust 可调整模式（首次调库提交）

- 入口：URL `entryMode=adjust`，或 list 页「调库」按钮。
- `isAdjustMode=true`，隐藏调库记录区与流程状态区，显示调库操作区（步骤1）。
- 步骤1：左右双栏——「可调入库」（绿）+「可调出库」（红），均为树形 `el-table`，叶子节点可勾选。可调入库默认仅展开「信用债大库(new)」，其他根节点默认收起；可调出库默认全部展开。选池接口与申请页相同，只保留投资品种包含债券的池及其上级。勾选时做互斥校验（`handleInPoolSelect`/`handleOutPoolSelect`，同面板+跨面板互斥）。每池可挂信评报告/其他材料附件。
- 点「下一步」（`goToStep2`）：调 `checkAdjust` 校验 → 进入步骤2，展示校验结果表 + 原因建议。
- 点「提交」（`handleSubmit`）：打开流程选择弹窗，为每个手工项选流程后 `confirmFlowSelection` → `submitAdjustLog` → `addAdjustLogWithFiles`（multipart）→ 成功后 `backToList`。

### 2.3 修改节点重新提交（实际在 approve.html，非详情页）

> 详情页**不实现**此流程。以下为 `approve.html` + `SecurityPoolAdjustFlowService` 的真实实现，供对照。

- 识别条件（`approve.html` `isModifyAuditStage`）：`activeLog.auditStatus === '11'` **或** 当前待处理步骤 `nodeLabel` 含「修改」。
- 提交（`approve.html` `submitAdjustAudit`）：`processAction='approve'`（修改节点语义为「提交」）；`reject` 语义为「终止流程」。当 `shouldSubmitAuditAttachments()` 为真（process 模式 + 修改阶段 + approve + 有待处理步骤）时，以 multipart 提交，`payload.attachmentChanges = buildAuditAttachmentChanges(submitFiles)`。调 `/api/v1/securityPoolAdjustFlow/submitAdjustAudit`。
- 后端：`validateAuditReq` → `queryAdjustStepById` → `resolveActualProcessStep`（管理员代办）→ `validatePendingStep`（必须 pending）→ `validateSubmitterCannotProcess`（发起人不可处理后续节点，修改/发起节点除外）；`applyAttachmentChangesForModifySubmit`（仅 approve + isModifyStep 时允许附件变更）；`processAdjustAudit`（修改节点+approve → `stepStatus='submit'`）→ 推进流程；`resolveProcessingNodeAuditStatus`（修改节点+approve → `audit_status='00'`，回到流程中）。

**与「checkAdjust + addAdjustLog」的差异**：修改节点重新提交**不重新校验、不新建记录**，而是更新现有 `ip_adjust_step` 并把同批次 `ip_adjust_log` 状态从 `11` 改回 `00`，附件变更走 `attachmentChanges`。

---

## 3. 页面显示内容逻辑

### 3.1 证券基本信息（section-bond-info）

仅含权债（`inrightFlag=1`）展示只读的下一个行权日（`dateNext`），证券期限提示同样按含权标志展示。转债类的转换价值(元)在申请时手工填写，历史详情按本次申请快照只读展示。

`el-descriptions :column="3" border`，字段及顺序与调库页一致：证券全称/简称/代码、发行人、银行间/沪/深/北交所代码、发行总额、当期利率、含权期限说明、起息日、到期日（maturityDate，yyyyMMdd）、质押比率、评级机构/证券评级/主体评级/展望评级；仅担保债展示担保人，只有 ABS 展示权益人和自选权益人；随后展示主承销商、主体内评分、证券类型、赎回行权剩余期限(年)、担保人主体内评分、含权债剩余期限(年)、**剩余期限(天)**（`dateExists`/`date_exists`，`v-if=false` 隐藏保留）、**证券期限**（只读 `dateExistsStr`/`date_exists_str`；列表列亦展示该字段）、募集资金用途/观察事项/证券分析（3 个 textarea，span=3，证券分析最大输入长度为 5000 字）。详情页和审核页均只读展示当笔提交快照：担保债回显本笔所选担保人，取 `guarantor`；ABS 的普通权益人取 `absOriginatorName`、自选权益人取 `companySelector`；「主体内评分」统一取 `innerIssuerRating`（ABS 的该项目即所选权益人内评）；「担保人主体内评分」取 `innerGuarantorRating`，仅担保债展示，ABS 担保债同时展示权益人字段。

普通调库和 CRMW 调库的详情快照分别在 `ip_adjust_security_snapshot`、`ip_adjust_security_snapshot_crmw` 保存 `maturity_date` 和 `date_exists_str`，用于回显申请时的到期日与证券期限。无本笔快照时，其他可编辑字段仍可用该券最近快照补充。「证券期限」有本笔快照时严格显示本笔快照的 `date_exists_str`（快照为空时留白，不再回退主档或按提交日补算）；无本笔快照时直接取 `rrs_securityinfo.date_exists_str`。证券池查询、调整历史、禁投池查询/历史、CRMW 池查询/历史、我的事宜查看及审批均使用该规则。


证券基本信息下方调用 `queryIssuerFinancialList` 只读展示发行主体财务数据。按中国标准时间的当前自然年确定四期：默认前三列为前三年年报，第四列为数据库最新一期；最新一期恰好为上一年年报，或主体完全没有财报时，显示前四年年报。缺失期保留报告日期，指标为空，不以季报或其他年份替代。城投债/产业债仅切换指标口径，数值按数据库原值显示。

### 3.2 当前所在池（section-current-pools）

两个子区块：
- **当前证券所在池**（`securityCurrentPools`，来自 `querySecurityPoolStatus`）：折叠态显示池名 chip + 数量；展开态表格列：序号/投资池名称/池类型（`poolTypeLabel`）/入池日期。后端取 `audit_status='20'` 且叶子节点（`NOT EXISTS child`），池名填全路径（`fillPoolStatusFullName`）。
- **当前证券主体所在池**（`issuerCurrentPools`，绿色 accent）：表格多一列「主体在该池证券数」（`bondCount`）和「最早入池日期」。SQL 按发行人关联、`GROUP BY` 池、`COUNT(DISTINCT security_code)`。

### 3.3 调库记录表（section-adjust-log，仅 view 模式）

`adjustLogList` 来自 `queryAdjustLogList`。列：序号/投资池名称（`poolPath` 全路径）/调整类型（`adjustType`）/调整方向（`adjustMode` 调入绿/调出红 tag）/审批流程（`flowType` tag + `flowName`）/信评报告/其他材料/调整说明（`adjustmentNote`）/审核状态（`auditStatus`，`getStatusStyle`+`auditStatusLabel`）。

- 信评报告/其他材料列：`row.attachmentFiles`/`materialFiles` 由 `loadLogAttachments` 按 category 拆分；公共组件将库引用按来源与报告 ID 聚合，点击标题打开报告详情页签，手工文件点击下载（`downloadAttachment`）。adjust 模式下额外显示「选择报告/上传附件」按钮。
- SQL：按 `securityCode`，若传 `adjustBatchNo` 则按批次过滤；否则**排除终态** `audit_status NOT IN ('-1','20','21','99')`，即只展示进行中的记录。`ORDER BY crte_time DESC`。

### 3.4 流程步骤表（section-flow-status，仅 view 模式）

`flowStepList` 来自 `queryAdjustStepList`（`loadFlowSteps`）。列：序号/步骤名称（`nodeLabel`）/步骤结果（`stepStatus`，`stepStatusLabel`：pending待处理/approve通过/reject驳回/submit提交/auto_process自动处理/canceled已撤回）/开始时间/处理人（`handlerName`，当前用户高亮 `isCurrentHandler`）/处理结果（`processAction`，`processActionLabel`）/处理时间/处理意见。

- **行合并逻辑**（`flowStepSpanMethod`）：仅前 3 列合并。列0 按 `nodeLabel`；列1 按 `nodeLabel|stepStatus`；列2 按 `nodeLabel|stepStatus|startTime`。连续相同 key 合并，首行 `rowspan=span`，后续 `rowspan=0`。
- **行样式**（`getFlowStepRowClass`）：按节点类型/关键字识别角色（terminal/auto/initiator/review/modify/approve/default），叠加状态类（pending-current/pending-other/auto/rejected/approved/ended），左侧 accent 边框着色。
- **定位主流程**：`loadFlowSteps` 优先用 `selectedAdjustLogId` 定位记录；`uniqueAdjustLogsByFlow` 按批次号去重（`batch:X`）或按记录（`log:id`），同批次只查一次步骤；优先选含 `pending` 步骤的记录为 `activeAdjustLog`，否则取首条 fallback。

### 3.5 附件展示与下载

- 调库记录附件：`loadLogAttachments` 收集并去重全部日志 ID，一次调用 `/api/v1/attachments/queryAttachmentList { adjustLogIds }`，按返回的 `mainId` 和 `attachmentCategory` 拆为信评报告（`credit_report_hand/in/out`）与其他材料（`material_hand/in/out`）。
- 下载：`downloadAttachment` `POST /api/v1/attachments/downloadAttachment { id }` 返回 `ApiResponse<String>`（Base64），前端解码为 Blob 后 `URL.createObjectURL` + `<a download>`。本地待提交文件用 `downloadLocalFile`。
- 信评报告选择弹窗：内/外报告 Tab，分页查询 `/api/v1/reports/queryInReportPage`、`/api/v1/reports/queryOutReportPage`，支持标题/证券编码/类型/撰写日期筛选，选中后回填到 `creditReportSelections`/`otherMaterialSelections`。打开弹窗时默认带上当前证券编码（`bondDetail.windCode`）作为 `securityCode` 查询条件。

---

## 4. 重新提交逻辑（核心）

### 4.1 详情页 adjust 模式的「提交」（首次申请，非重新提交）

详情页 `adjust` 模式是**首次调库申请**，不识别 `audit_status='11'`：

1. **允许提交的状态**：无显式状态判断；只要用户在步骤1选了池即可。后端 `checkAdjust` 会前置校验「证券是否已到期」和「是否存在进行中的调库流程」（`preCheckPendingProcess`，有 pending 步骤则拒绝），从而间接阻止对已有进行中流程的证券再次提交。
2. **调用顺序**：
   - 步骤1→步骤2：`goToStep2` 调 `checkAdjust`（`POST /api/v1/securityPoolAdjust/checkAdjust`），请求体 `{ securityCode, securityShortName, securityType, items:[{targetPoolId,targetPoolName,poolType,adjustMode}] }`。
   - 步骤2→提交：`handleSubmit`→`confirmFlowSelection`→`submitAdjustLog` 调 `addAdjustLogWithFiles`（`POST /api/v1/securityPoolAdjust/addAdjustLogWithFiles`，multipart）。请求体 `payload`：`securityCode/securityShortName/securityType/adjustType:'手工调整'/adjustReason/adjustAdvice/securityInfo(全量字段)/adjusterId/adjusterName/items:[{targetPoolId,targetPoolName,poolType,adjustMode,itemTag,adjustGroupKey,flowId,flowKey,flowType,adjustmentNote,creditReportFileIndexes,materialFileIndexes}]`，附件通过 `files` 字段追加，下标由 `collectSubmitFiles` 回填。
3. **与首次申请差异**：无——详情页 adjust 模式即首次申请本身。

### 4.2 真正的「修改节点重新提交」（approve.html，audit_status='11'）

1. **允许状态**：`audit_status='11'`（驳回待修改）且当前有待处理步骤落在「修改」节点。
2. **调用顺序**：`submitAdjustAudit`（approve.html）→ `POST /api/v1/securityPoolAdjustFlow/submitAdjustAudit`（无附件变更）或 `POST /api/v1/securityPoolAdjustFlow/submitAdjustAuditWithFiles`（有附件变更，multipart）。请求体：`{ adjustLogId, adjustBatchNo, stepId, processAction:'approve', processComment, handlerId, handlerName, attachmentChanges? }`。有附件变更时走 multipart，`attachmentChanges` 每项含 `{ adjustLogId, creditReportFileIndexes, materialFileIndexes, creditReportSourceAttachmentIds, materialSourceAttachmentIds, deleteAttachmentIds }`。
3. **与首次申请差异**：
   - 不调 `checkAdjust`（不重新校验池可行性）；
   - 不调 `addAdjustLog`（不新建 `ip_adjust_log`），而是更新现有 `ip_adjust_step`（`editAdjustStepProcess`）并把同批次 `ip_adjust_log.audit_status` 从 `11` 改回 `00`；
   - 附件通过 `attachmentChanges` 增量变更（删除/绑定本地上传/复制报告库），而非随新建记录一起写入；
   - 后端 `applyAttachmentChangesForModifySubmit` 严格校验：仅 `approve` + `isModifyStep` 允许，且 `attachmentChanges.adjustLogId` 必须属于当前批次。

---

## 5. 接口清单

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `securityPoolAdjust/querySecurityPage` | securityCode, securityShortName, securityType, issuer, pageIndex, pageSize | `PageResult<SecurityInfoDto>` | 列表页分页查询证券，证券代码按前缀匹配 |
| `securityPoolAdjust/querySecurityTypeList` | `{}` | `List<{securityType, securityTypeName}>` | 列表页证券类型下拉 |
| `securityPoolAdjust/querySecurityDetail` | securityCode，可选 adjustLogId、newAdjustment | `SecurityInfoDetailDto`（29+证券字段） | 详情页顶部证券基本信息 |
| `securityPoolAdjust/queryAdjustPoolList` | securityCode, adjustDirection(in/out), currentUserId | `List<PoolDto>`（含互斥关系，树由前端组装） | 可调入/调出投资池 |
| `securityPoolAdjust/querySecurityPoolStatus` | securityCode | `SecurityPoolStatusDto`（securityCurrentPools + issuerCurrentPools） | 当前证券所在池 + 主体所在池 |
| `securityPoolAdjust/queryAdjustLogList` | securityCode, adjustBatchNo? | `List<AdjustLogDto>` | 调库记录（无批次时排除终态） |
| `securityPoolAdjust/checkAdjust` | securityCode, securityShortName, securityType, items[{targetPoolId,targetPoolName,poolType,adjustMode}] | `AdjustCheckDto` | 调库可行性预校验 + 流程候选 |
| `securityPoolAdjust/addAdjustLog`（application/json） | `SecurityPoolAdjustSubmitReq` | `AdjustSubmitDto` | 提交调库申请（无附件，新建记录，状态 00/20） |
| `securityPoolAdjust/addAdjustLogWithFiles`（multipart/form-data） | `request`(JSON Blob) + `files`(MultipartFile[]) | `AdjustSubmitDto` | 提交调库申请（带附件，新建记录，状态 00/20） |
| `securityPoolAdjust/queryAdjustStepList` | adjustLogId, adjustBatchNo | `List<IpAdjustStepDto>` | 流程步骤列表（批次号优先） |
| `securityPoolAdjustFlow/submitAdjustAudit`（application/json） | adjustLogId, adjustBatchNo, stepId, processAction(approve/reject), processComment, handlerId, handlerName, attachmentChanges? | `SecurityPoolAdjustAuditDto` | 审批/修改节点重新提交（无附件变更） |
| `securityPoolAdjustFlow/submitAdjustAuditWithFiles`（multipart/form-data） | `request`(JSON Blob) + `files`(MultipartFile[]) | `SecurityPoolAdjustAuditDto` | 审批/修改节点重新提交（带附件变更，approve.html 用） |
| `attachments/queryAttachmentList` | adjustLogIds[]（兼容 adjustLogId） | 附件列表（含 mainId） | 批量加载调库记录附件，单页一次请求 |
| `attachments/downloadAttachment` | id | `ApiResponse<String>`（Base64） | 下载附件 |
| `reports/queryInReportPage` / `queryOutReportPage` | pageIndex, pageSize, reportTitle, securityCode, reportType, crteTimeStart/End | PageResult | 信评报告弹窗内/外报告查询 |

> 路径均带前缀 `/api/v1/`。

---

## 6. 关键校验

1. **adjustLogId 或批次号定位有效主流程**：
   - 前端 `loadFlowSteps` 优先用 URL `adjustLogId` 精确定位，否则用全量 `adjustLogList`；`uniqueAdjustLogsByFlow` 按 `batch:批次号` 或 `log:记录ID` 去重。
   - 后端 `queryAdjustStepByBatchList`：`adjustBatchNo` 非空时按批次查（覆盖整批步骤），否则按 `adjustLogId` 查。
   - 后端 `queryAdjustLogListForAudit`：审批时按 `(adjustLogId, adjustBatchNo)` 查同批次全部记录，确保附件变更/状态更新作用于整批。

2. **从属记录通过批次共享主流程步骤，不重复展示**：
   - 同一批次（`adjustBatchNo`）多条 `ip_adjust_log`（手工项 + 联动/互斥自动项）共用一组 `ip_adjust_step`（步骤按 `adjust_batch_no` 关联）。
   - 前端 `uniqueAdjustLogsByFlow` 保证同批次只调一次 `queryAdjustStepList`，流程步骤表只渲染一份。
   - 提交时 `adjustGroupKey` 让同组手工+联动+互斥项共用一个批次号。

3. **终态只读，重新提交须重新校验**：
   - 详情页 view 模式（含 process 归一化）对终态（`20/21/99/-1`）记录无任何操作入口，`showLogUploadActions=false`。
   - `queryAdjustLogList` 无批次参数时排除终态，列表只显示进行中记录。
   - 首次申请 `checkAdjust` 的 `preCheckPendingProcess` 阻止对存在 pending 流程的证券再次发起；`preCheckSecurityExpired` 阻止已到期证券调库。
   - 修改节点重新提交（approve.html）虽不调 `checkAdjust`，但后端 `validatePendingStep` 强制步骤必须 pending，`validateSubmitterCannotProcess` 强制发起人只能在「发起/修改」语义节点操作，管理员例外。

## 7. 与 approve.html 的区别

| 维度 | security_pool_adjust_detail.html | security_pool_adjust_approve.html |
|---|---|---|
| 默认 entryMode | `view`，URL `adjust` 切换 | `process`，URL `next` 切换 |
| 有效模式 | view（只读）/ adjust（首次调库提交） | process（审批处理）/ next（校验确认） |
| `process` 处理 | 归一化为 view，**无处理能力** | 真正的审批处理入口 |
| 调库操作区 | 有（adjust 模式步骤1选池） | 有（next 模式步骤2校验） |
| 调库记录/流程步骤区 | 仅 view 模式显示 | 始终显示（含审批区 order 7） |
| 审批区 | **无** | 有（auditAction approve/reject、auditComment、提交按钮） |
| 识别 `audit_status='11'` | 否 | 是（`isModifyAuditStage`，改按钮文案为「提交」/「终止流程」） |
| 提交接口 | `addAdjustLog`（新建记录） | `submitAdjustAudit`（更新步骤/状态） |
| 附件变更 | 随新建记录一次性上传 | `attachmentChanges` 增量，仅修改阶段+approve |
| 管理员代办 | 不涉及 | `resolveActualProcessStep` + `buildProcessComment` 追加「（由管理员操作）」 |
| 流程推进 | 不涉及（由 `addAdjustLog` 内 `createInitialSteps` 创建前 3 步） | `processAdjustAudit` 推进：会签/抢占、自动节点直通、终止分支、`finishAdjustBatch` 落地池状态 |

## 8. 验收标准

- 详情中的日志状态、步骤状态和最终池状态相互一致。
- 待处理节点高亮，终态只读，异常数据给出明确提示。
- adjust 模式首次提交流程闭环；view 模式附件可下载。
- `SecurityPoolAdjustDetailApiTest` 覆盖详情加载与首次提交业务线。

## 9. 关键源码索引

- 前端：`znty-rrs-ui/security_pool_adjust_detail.html`（entryMode 归一化、模式计算属性、并发加载、流程步骤定位/去重/合并、首次提交 `submitAdjustLog`）
- dict.js：`DICT_AUDIT_STATUS`、`DICT_ADJUST_MODE`、`DICT_ADJUST_TYPE`、`DICT_POOL_TYPE`
- Controller：`SecurityPoolAdjustController.java`、`SecurityPoolAdjustFlowController.java`
- Service：`SecurityPoolAdjustService.java`（查询/校验/提交/`createInitialSteps`）、`SecurityPoolAdjustFlowService.java`（修改节点重新提交/`resolveProcessingNodeAuditStatus`/`applyAttachmentChangesForModifySubmit`）
- Mapper：`SecurityPoolAdjustMapper.xml`
- SQL：`sql/rrs_external_import_schema.sql`（`rrs_securityinfo`）、`sql/rrs_security_pool_adjust_schema.sql`（调库运行态表）


## 证券主档差异提示

证券池调库申请、详情、审核保留既有取数、快照、编辑权限、选池、校验与提交行为，仅附加当前主档对比。独立调用 `POST /api/v1/securityPoolAdjust/querySecurityMasterDetail`，入参 `{ securityCode }`，返回 `SecurityInfoDetailDto`，直接读取 `rrs_securityinfo` 及证券类型字典，不合并快照、不写数据库。

主档维护且基本信息区展示的字段与页面当前值不同时，标签以橙色轻度突出，悬停或键盘聚焦显示页面值、主档值和本次数据读取时间；空值提示“（空）”。数字 `1`/`1.00`、日期 `yyyyMMdd`/`yyyy-MM-dd` 按同值处理，零值与空值不同。普通编辑实时更新标记，不额外请求主档。市场关联代码、ABS 普通/自选权益人名称不参与比较；调库页担保人和内评分按现有控件实际显示值比较。

读取失败或主档缺失时显示“主档对比数据暂不可用”，不影响原操作，不将其视为无差异。换券、同券重新加载、返回列表及销毁时，旧对比响应不得回写。主档值为本次查询结果，不代表上游已实时同步；提示不改变规则实际使用的数据。

公共实现为 `js/security_master_diff.js` 与 `css/security_master_diff.css`。将 `window.RrsSecurityMasterDiff.enabled` 的定义设为 `false` 并刷新页面，可统一停止所有接入页面的额外请求、样式和提示。打印及导出 PDF 保持原有外观。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。


## ABS 跨池唯一主体身份

- 仅 ABS 使用多主体逻辑。普通权益人查询限定 `s_info_typecode IN (115004000, 115203000, 115200000, 115201000)`；全市场自选主体保持现有来源。候选一次返回名称、代码、内评、认可机构最新外评及对应机构，选择后复用已查询数据；动态池状态不缓存。
- 同一 ABS 的所有有效在库和未结束申请（00/11）只能使用同一个主体代码。自选优先；同代码的不同关系角色或选择方式不算更换身份。该约束对单券、批量、Excel、禁投 ABS 和标的为 ABS 的 CRMW 申请均不可绕过。
- 在途身份保存在申请快照，提交不更新主档五字段。审核通过或直通生效时，在同一事务内更新 `issuer/issuer_code/rating_bondissuer/rating_bondissuer_agency/inner_issuer_rating` 并落池；驳回、撤回不改主档。
- 上游新导入 ABS 时，证券主档 `issuer / issuer_code / inner_issuer_rating / rating_bondissuer / rating_bondissuer_agency` 五字段默认为空（上游不填且不覆盖），ABS 实际发行人（计划管理人/信托/SPV）单独存放在 `abs_issuer / abs_issuer_code` 仅作展示（非 ABS 为空）。人工调入选定权益人后，审批通过或直通生效时回写主档五字段并在库期间锁定主体代码；**当该 ABS 在普通池（`ip_pool_status`）和 CRMW 池（`ip_pool_status_crmw`）均已全部出库且无在途申请（00/11）时自动解锁，允许更换新权益人**。全部出库后主档保留上次权益人 `issuer*` 不清空，再次发起调库默认预选上次权益人（未锁定可改选），新申请审批通过或直通生效后覆盖回写 `issuer*` 五字段。主体联动自动入池只生成 `audit_status=00` 的待确认调库日志，暂不写入 `ip_pool_status` 和主档五字段；研究员确认主体后才转为 `audit_status=20` 并正式入池。此前仅有驳回或撤回且从未成功确认的申请不形成绑定；未结束申请只占用实际选择的主体。历史详情保留原申请快照。
- ABS 在普通池或 CRMW 池有效在库且已绑定权益人，或在途申请（00/11）已选权益人时，调入和调出都必须沿用该主体及其评分。页面锁定权益人和自选权益人，后端拒绝清空或换选。仅在库但未绑定、也没有在途已选主体时，两项可选可清空。解锁后空选重新入库，生效时清空主档保留的上次主体和评级。
- 只读查询不因身份占用提前报错；已有在库/在途主体冲突，以及同一批内同一 ABS 选择不同主体，都在下一步以 `canAdjust=false`、`failReasons` 返回，展示于“调整说明”。冲突组的联动、互斥和关联市场项同时不可调整，其他独立证券继续校验。Excel 提示放行、放开规则均不可绕过；正式提交和终审保留身份冲突校验。人工空选快照有效，主体和评级留空，不触发联动待确认提醒。提交和审批通过前查询当前在库及在途身份并校验一致性，不增加数据行锁。
- ABS 申请阶段财报查询和独立保存通过 `selectedRatingCompany` 使用本次选择；未选择时返回空财报，不回查证券代码或历史主档，无主体不允许保存。切换主体前保存原主体尚未保存的财报修改。
- 保留现有快速流程和材料规则，不因本次改造禁用 ABS 快速资格。
