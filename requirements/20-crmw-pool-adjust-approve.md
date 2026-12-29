# CRMW池调库审核（审批流转）需求说明

> 前端页面：`crmw_pool_adjust_approve.html`
> 后端前缀：`/api/v1/crmwPoolAdjustFlow`（审批处理）+ `/api/v1/crmwPoolAdjust`（详情/校验，复用 [19] 接口）
> 角色定位：审核 / 审批人对 CRMW 池调库申请进行复核、驳回、修改重提、审批通过或驳回，最终通过才落地 `ip_pool_status_crmw`。流转逻辑与证券池调库审批（[05]）同构。


### 证券市场与历史展示

证券主档仅保留当前 `wind_code`，主档保留独立外部 `sec_id`，末尾追加 `market VARCHAR(10) DEFAULT NULL`，与 Wind `EXCHMARKET` 原值一致。市场经统一服务直接读取 `rrs_securityinfo.market`（银行间使用 NIB），临时代码使用登记市场。详情返回 `marketCode`、只读 `relatedMarketCodes: [{ windCode, marketCode }]`，按 Wind ISIN 关联同券代码，同市场多个代码完整展示。同券关联市场与投资池投资市场共用 `MarketCode` 集合（`SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`），不另设白名单。先按 Wind `EXCHMARKET` 筛选主代码和关联代码，再查询本地主档；范围外代码不参与关联展示、关联校验和关联出入库，缺少主档不阻断，范围内缺少主档或市场仍报错。不按代码后缀或 `S_INFO_EXCHMARKET` 推断；目标池勾选的市场仍是逐券入池限制，不用于裁剪同券集合。证券池、ABS、CRMW、批量、Excel 及临时转正复用同一查询。旧市场字段不再提交、写主档或写证券/CRMW 快照。历史详情和审批在读快照后补查当前关联关系，其他业务信息保留原快照。每条实际代码按自身市场独立校验。

---

## 标的债券一券多码调库

- CRMW 凭证本身为单一代码，不存在多市场扩批；仅将其绑定标的债券按 Wind `S_INFO_ISINCODE` 展开同券代码，排除自身、去重、不递归。临时代码不参与同券展开。
- `checkCrmwAdjust` 在手工、联动、互斥项生成后追加 `itemTag=related` 的关联调整项。每个实际代码独立校验市场、凭证+标的组合在池状态、活动池组、冻结期和原调库规则；同池调入累计主项及已通过关联项的容量。同一 ISIN 的债券按各市场实际代码读取证券主档状态及在池情况。调入和调出结果均保留主券及每个关联市场的独立记录。证券状态为 `D`（债券视为到期）或调出时已不在目标池的关联码保留在结果中，仅该行标记为不可调整并展示原因。其余有效码继续按组校验。有效码中任一项命中在途等阻断规则时，按 `adjustGroupKey` 拦截整个可提交组。明确选中的主标的到期时，仍展示各市场结果，本组不可提交。其他独立调库组不受影响。
- 关联项保持同一个 `crmwScode/crmwStype`，`sourceSecurityCode` 为触发主组合键 `crmwScode|securityCode`，共用原主项的 `adjustGroupKey`、流程与 CRMW 批次号，仅手工项创建流程步骤；关联项的报告要求由同组手工项承担。
- 提交 `items[]` 新增 `securityCode/securityShortName/securityType`，记录、快照与最终落池使用实际标的身份。未传明细代码的旧单组合请求继续使用请求级主券代码。直通即时生效，人工审批仅最终 `20` 同批落池；出池精确匹配原凭证、实际标的和目标池，保留其他凭证的组合。
- 批量及 Excel 导入透传实际代码；同批显式选择多个同券代码时按凭证+标的+目标池+方向去重，手工主项优先。Excel 关联项的全称、市场、类型来自自身主档。
- 活动流程通过同批任一组合定位，关联码审批中不能在相同池组重复申请。`queryCrmwAdjustLogList` 返回当前组合全部历史及同批关联项，不按请求批次或终态过滤；返回项增加 `securityCode/securityShortName`，申请校验表和审核/详情记录表展示实际标的代码与名称。
- 临时代码转正（人工更新及债券临时代码替换任务）保留原凭证，将标的扩展为正式同券全部市场代码；流程中原主项换码并补关联项及 CRMW 快照，沿用原发起人、批次和审批步骤；已在池临时标的退出，正式组未在池则整组进入，已有完整正式组不重复进入。调入互斥按目标池自身配置，在同凭证下逐市场补配套调出，不反向推断关系；流程中沿用原批次等待审批，已在池转换随本次即时生效，已有同批调出不重复追加。组合去重使用原凭证、实际标的及池；新生成的即时生效调库日志和池状态调整人为系统（0/系统），历史终态记录不改写。
- 自动到期调出继续逐条扫描实际在池组合，不再二次按 ISIN 扩批；本次不调整定时任务规则，不迁移历史数据，不变更表结构。

## 1. 页面概览

单 Vue 实例（`el: '#crmw_pool_adjust_approve'`），`currentPage='detail'`（默认直接进详情页）。证券基本信息字段与调库页保持一致：仅 ABS 展示快照中的权益人和自选权益人。仅担保债展示快照中的担保人和担保人主体内评分。ABS 担保债同时展示两组字段，「主体内评分」取当笔生效的权益人内评。重新校验时按快照的主体编码和自选权益人字段定位 ABS 的评级主体。

证券基本信息下方独立查询并只读展示发行主体最近三年及一期财务数据，字段顺序、四列规则及城投债/产业债切换样式与证券池调库页一致，不参与审批修改与提交。

「CRMW基本信息」只读展示凭证发行人名称和主体内评分。评分取 `queryCrmwDetail` 返回的凭证主档字段 `innerIssuerRating`，缺值留空。

**入口模式 `entryMode`**：`process`（我的事宜处理，默认）/ `next`（下一步校验确认）。

**初始化**（`created`）：`this.initStandaloneReviewPage()`。从 URL 取 `securityCode`/`windCode`、`crmwScode`、`targetPoolId`、`adjustLogId`/`adjust_log_id`、`adjustBatchNo`/`adjust_batch_no`、`entryMode`（`'next'` 或默认 `'process'`）；`adjustStep=2`；`loadDetailData(securityCode)` + `restoreStandaloneAdjustDraft`（从 sessionStorage 恢复草稿）。默认登录用户取 `RrsAuth`。顶部「返回」先 `closeActiveTab()`，失败再回页内列表；禁止 `history.back()`。

> 审批页 URL 必带 `crmwScode`：`initStandaloneReviewPage` 校验 `securityCode && crmwScode`，否则提示「缺少证券或CRMW信息」。

---

### 财报四期规则

按中国标准时间的当前自然年确定四期：默认前三列为前三年年报，第四列为数据库最新一期；最新一期恰好为上一年年报，或主体完全没有财报时，显示前四年年报。缺失期保留报告日期，指标为空，不以季报或其他年份替代。复用证券池四期查询结果，保持返回顺序并整体只读，不重复拼接最新一期。

## 2. 筛选与查询逻辑

可绑定证券列表按标的证券代码前缀筛选。

审核页无独立筛选；`loadDetailData` 用 `Promise.all` 并发 **6 个接口**：

| 接口 | 请求体 | 用途 |
|---|---|---|
| `querySecurityDetail` | `{ securityCode }` | 标的证券详情 → `bondDetail` |
| `queryCrmwDetail` | `{ securityCode: selectedCrmwCode }` | CRMW 凭证详情 → `crmwDetail` |
| `queryCrmwAdjustPoolList` | `{ securityCode, adjustDirection:'in', currentUserId }` | 可调入池 |
| `queryCrmwAdjustPoolList` | `{ securityCode, adjustDirection:'out', currentUserId }` | 可调出池 |
| `queryCrmwPoolStatus` | `{ securityCode }` | 当前证券/主体所在池 |
| `queryCrmwAdjustLogList` | `{ securityCode, adjustBatchNo }` | 组合全部历史及同批关联项 |

随后串行：构建调入/调出树、互斥映射、`loadLogAttachments`（收集并去重全部日志 ID，一次调用 `/api/v1/attachments/queryAttachmentList`，按 `mainId` 回填）、`loadFlowSteps`（逐个调 `queryCrmwAdjustStepList`，找含 `stepStatus==='pending'` 的记录作为 `activeAdjustLog`）。

可调入池树默认仅展开「信用债大库(new)」，其他根节点默认收起（CRMW 池树不含该节点时即默认全部收起）；可调出池树仍默认全部展开。

---

## 3. 审批处理逻辑

仅含权债（`inrightFlag=1`）展示只读的下一个行权日（`dateNext`），证券期限提示同样按含权标志展示。转债类的转换价值(元)（`convertValue`）按申请快照回显，驳回待修改时允许重新填写或清空。单笔手工申请通过后回写证券主档。

### 3.1 `submitAdjustAudit` 后端逻辑（`@Transactional(rollbackFor=Exception.class)`）

入口 `CrmwPoolAdjustFlowService.submitAdjustAudit(req, files)`：

**阶段1 参数与步骤校验**
1. `validateAuditReq`：`stepId` 非空；`processAction` 必须是 `ProcessAction.APPROVE`/`REJECT`；`reject` 时 `processComment` 必填。
2. `queryAdjustStepById(stepId)` 查询组合的当前步骤，关联日志须满足 `pool_type=crmw` 且 `crmw_scode` 非空。专用在途查询和审批日志查询、更新沿用同一范围。
3. `resolveActualProcessStep`：管理员（由 `AdminUserIdUtil` 识别）且 step 不属于自己时，用 `queryPendingStepByHandler` 找管理员自己的 pending 步骤优先处理。
4. `validatePendingStep`：step 不存在→`"流程步骤不存在"`；`stepStatus` 必须 `pending`→否则`"当前流程步骤已处理，请刷新后重试"`；非管理员且（`handlerId` 为空或不等于 req.handlerId）→`"当前用户不是该步骤处理人"`；反查回填 `adjustBatchNo`/`adjustLogId`。
5. `validateSubmitterCannotProcess`：管理员、发起/修改语义节点跳过；否则查同批次所有调库记录，若 `handlerId` 等于任一记录 `adjusterId`→`"发起人不能参与后续流程操作"`。

**阶段2 修改节点附件变更**（`applyAttachmentChangesForModifySubmit`）
附件处理前执行 `applyReasonAdviceChangesForModifySubmit` 保存可选的 `adjustReason` / `adjustAdvice`：校验 `approve`、修改节点路由、当前待办所属批次全部日志为 `11`、当前用户为原发起人或管理员（由 `AdminUserIdUtil` 识别）；只更新待办所属批次的 `ip_adjust_log`，未传字段保持原值，空字符串允许清空，每项最多 1000 字，并核对更新数量。文本、附件与步骤流转同一事务，失败整体回滚，不修改 CRMW 当前池状态。

- 仅 `processAction==='approve'` 且 `isModifyStep(step)` 才允许（否则`"仅驳回待修改提交时允许修改附件"`）。
- 校验每条 `AttachmentChange.adjustLogId` 属于当前批次。
- `deleteAdjustLogAttachments` / `bindAttachments`（credit_report_hand/material_hand）/ `copyReportAttachments`。

**阶段3 处理当前步骤并推进**（`processAdjustAudit`）
1. `buildProcessComment`：管理员代办他人步骤时意见追加「（由管理员操作）」。
2. `resolveStepStatusForProcess`：发起/修改节点 approve → `stepStatus='submit'`；其他 → `stepStatus=processAction`。
3. `editAdjustStepProcess`（乐观锁 `WHERE id=? AND step_status='pending'`，影响 0 行→`"当前流程步骤已处理，请刷新后重试"`）。
4. `completeCurrentApprovalNodeIfNeeded`：
   - `approvalStrategy='all'`（会签）+ approve：`queryPendingStepCountByNode`，pendingCount===0 才完成。
   - 抢占/未配置：`editOtherPendingStepSkipped` 将同节点其他 pending 置 `processAction='skipped'`。

**阶段4 推进下一节点**
5. `buildFlowSnapshot(flowNodeId)` 加载流程版本全量数据。
6. `resolveProcessingNodeAuditStatus` 按**本次处理节点**+processAction 计算 `audit_status`：

| 节点语义 | approve | reject |
|---|---|---|
| 复核节点 | `10` | `11` |
| 修改节点 | `00` | `99` |
| 审批节点 | `20` | `21` |
| 自动审批节点 | `20` | — |

7. `editAdjustLogAuditStatus` 按 `adjustBatchNo` 批量更新同批次 `ip_adjust_log.audit_status` + `audit_time`。

**阶段5 终止分支**（`isTerminalByCurrentNode`：reject 且修改/审批节点）
8. `createTerminalEndStep`：沿 reject 路径插入 auto_process 步骤直到 end。

**阶段6 推进下一可处理节点**（`advanceToNextAvailableStep`）
9. 自动审批节点→`createAutoProcessSteps` 写 auto_process 继续（排除本批次在其他节点已提交或审批通过的人员，剔光则空处理人）。有效临时代码进入 O32 时默认创建人工待办，开启 [O32 开关](05-security-pool-adjust-approve.md#阶段-6推进下一可处理节点) 后自动通过；approval 节点→`createPendingSteps` 创建 pending（展开后排除本批次在其他节点已提交或通过的 `handler_id`；reject/pending/skipped/auto_process 及目标节点自身历史不排除；发起人/修改节点回退不排除；剔光抛「下一节点无可用审批人（已排除本流程已参与人员）」）；end→auto_process + `finished=true`。
10. `finished=true` 时调 `finishAdjustBatch(step)`：
    - `editAdjustLogAuditStatus(..., '20')` 整批置审批通过。
    - 逐条：调入→`addPoolStatus`（写 `ip_pool_status_crmw`）；调出→`deletePoolStatusSoft`，按 CRMW 凭证代码、标的证券及目标池精确软删除，市场代码不参与业务键。
    - `ReportService.addInternalReportsOnFinish`：手工信评报告附件沉淀为 `rrs_report_in` 内部报告。

### 3.2 前端提交逻辑

- 「审核审批」标题右侧同行显示「当前步骤：步骤名称」，复用「流程名称」的 `el-tag size="mini" type="info"` 标签样式（仅存在 `currentPendingStep` 时）；内容区全宽展示处理意见，去掉处理结果/审核结果单选项。底部正向主按钮调用 `submitAdjustAudit('approve')`，负向危险描边按钮调用 `submitAdjustAudit('reject')`；修改阶段为「提交/终止流程」，普通审核阶段为「通过/驳回」。
- `submitAdjustAudit(processAction)` 接收并校验按钮传入的动作；驳回/终止流程须填写处理意见且二次确认，取消确认不提交。处理期间两个操作按钮禁用，仅本次点击按钮显示 loading；`finally` 结束 loading 并重置 `auditAction='approve'`。
- 原因和建议优先从当前活跃流程记录回填；仅 process 模式、记录为 `11` 且当前用户有 `pending` 的 `initiator` 待办时可编辑。重新提交 `approve` 时 payload 携带 `adjustReason` / `adjustAdvice`，终止流程不携带；JSON 与 multipart 的 `request` 都支持这两个可选字段。
- `isModifyAuditStage`：`activeLog.auditStatus === '11'` 或 当前 pending 步骤 `nodeLabel` 含「修改」。
- `approveActionLabel`：修改节点显示「提交」，其他显示「通过」。
- `rejectActionLabel`：修改节点显示「终止流程」，其他显示「驳回」。
- `submitAdjustAudit` 方法：构造 payload `{adjustLogId, adjustBatchNo, stepId, processAction, processComment, handlerId, handlerName}`；`shouldSubmitAuditAttachments()`（process + 修改阶段 + approve + 有 pending 步骤）为 true 时组装 `attachmentChanges` 走 multipart `submitAdjustAuditWithFiles`，否则走 JSON `submitAdjustAudit`。

---

## 4. 接口清单

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `crmwPoolAdjustFlow/submitAdjustAudit`（application/json） | `CrmwPoolAdjustAuditReq`：stepId, adjustLogId, adjustBatchNo, processAction(approve\|reject), processComment, handlerId, handlerName, adjustReason?, adjustAdvice?, attachmentChanges? | `CrmwPoolAdjustAuditDto` | 提交审批处理意见（无附件变更） |
| `crmwPoolAdjustFlow/submitAdjustAuditWithFiles`（multipart/form-data） | `request`(JSON Blob) + `files`(MultipartFile[]) | `CrmwPoolAdjustAuditDto` | 修改节点提交时同时上传附件变更 |

> 上下文查询接口（`querySecurityDetail`/`queryCrmwDetail`/`queryCrmwAdjustPoolList`/`queryCrmwPoolStatus`/`queryCrmwAdjustLogList`/`queryCrmwAdjustStepList`）复用 `CrmwPoolAdjustController`，见 [19] 接口清单。
> `CrmwPoolAdjustAuditDto` 返回：`{adjustLogId, adjustBatchNo, stepId, auditStatus, finished, nextStepCreated, message}`。路径均带前缀 `/api/v1/`。

---

## 5. 关键数据库表

| 表 | 操作 | 关键字段 |
|---|---|---|
| `ip_adjust_step`（步骤表） | `editAdjustStepProcess`（乐观锁更新）、`addAdjustStep`（创建 pending）、`editOtherPendingStepSkipped`（抢占跳过）、`queryPendingStepCountByNode`（会签计数） | id, step_status, process_action, process_comment, process_time |
| `ip_adjust_log`（调库记录表） | `editAdjustLogAuditStatus` 按 `adjust_batch_no` 批量更新 `audit_status` | adjust_batch_no, audit_status |
| `ip_pool_status_crmw`（落地组合明细） | `addPoolStatus`（调入生效）/`deletePoolStatusSoft`（调出软删） | security_code, crmw_scode, target_pool_id, pool_type='crmw', audit_status='20', is_deleted |
| `ip_pool_status`（联动主记录） | `addMainPoolStatus`（首次调入无有效主记录时新增，保留首次凭证）/`deleteMainPoolStatusSoft`（最后一条有效组合出池时软删） | security_code, target_pool_id, pool_type='crmw', audit_status='20', is_deleted |
| `wf_flow_*`（流程定义，构建 FlowSnapshot） | 只读 | — |
| `rrs_report_in` | INSERT（`ReportService.addInternalReportsOnFinish` 审批通过后沉淀手工信评报告） | report_title, report_type, security_code, data_source='uploaded' |

---

## 6. 状态流转

`audit_status` 枚举（与证券池完全一致，复用 `-1/00/11/20/21/32/99`）：

| code | 含义 | 触发场景 |
|---|---|---|
| `-1` | 无效调整 | 批量校验不通过 |
| `00` | 流程中 | 提交调库 / 修改节点重新提交 |
| `11` | 驳回待修改 | 复核节点 reject |
| `20` | 审批通过 | 审批/自动审批节点 approve，或直通，或 `finishAdjustBatch` |
| `21` | 审批驳回 | 审批节点 reject |
| `32` | O32自动审批 | 字典保留 |
| `99` | 发起人已撤回 | 修改节点 reject（前端「终止流程」） |

`step_status`：`pending`/`approve`/`reject`/`submit`/`auto_process`/`canceled`/`skipped`。并发与防重：`editAdjustStepProcess` 乐观锁；会签 `queryPendingStepCountByNode`；抢占首位即跳过其余；同批次统一 `editAdjustLogAuditStatus`；整个 `submitAdjustAudit` 单一 `@Transactional`。

---

## 7. 与其他池模块的差异

- **无独立 FlowMapper**：`CrmwPoolAdjustFlowService` 复用 `CrmwPoolAdjustMapper` 的所有步骤/日志/池状态操作（方法名与证券池 `SecurityPoolAdjustMapper` 一致）。
- **finishAdjustBatch 联动落池**：写入/软删 `ip_pool_status_crmw` 明细的同时，按 1:N 主从规则维护 `ip_pool_status`（`pool_type='crmw'`）标的券主记录；`deletePoolStatusSoft` SQL 带 `AND pool_type='crmw'`。
- **审批页 URL 必带 `crmwScode`**：`initStandaloneReviewPage` 校验 `securityCode && crmwScode`。
- 其余流转逻辑（会签/抢占/发起人/自动审批/终止分支/管理员代办/内部报告生成）与证券池审批完全一致。

---

## 8. 验收标准

- 复核 approve → `10`，复核 reject → `11` 并在修改节点创建发起人 pending。
- 修改节点 approve（前端「提交」）→ `00` 回复核；修改节点 reject（前端「终止流程」）→ `99` 终止。
- 审批 approve → `20`，`finishAdjustBatch` 落地 `ip_pool_status_crmw` + 生成内部报告；审批 reject → `21` 终止。
- 会签节点需全部 approve 才推进；抢占节点首位处理即跳过其余。
- 发起人不得参与后续流程节点处理。
- 仅 `audit_status='20'` 落地 `ip_pool_status_crmw`。

## 9. 关键源码索引

- 前端：`znty-rrs-ui/crmw_pool_adjust_approve.html`（`initStandaloneReviewPage`、`loadDetailData`、`currentPendingStep`、`isModifyAuditStage`、`submitAdjustAudit`、`buildAuditAttachmentChanges`）
- Controller：`CrmwPoolAdjustFlowController.java`（`@RequestMapping("/api/v1/crmwPoolAdjustFlow")`，2 端点）
- Service：`CrmwPoolAdjustFlowService.java`（`submitAdjustAudit`、`resolveProcessingNodeAuditStatus`、`finishAdjustBatch`、`applyAttachmentChangesForModifySubmit`、`advanceToNextAvailableStep`、`createTerminalEndStep`）
- 内部报告生成统一委托 `ReportService.addInternalReportsOnFinish`；正常终审、简易直通及初始步骤自动结束的记录均在落池成功后调用，与落池处于同一事务。每条有 `credit_report_hand` 的记录生成一份 `rrs_report_in`（`data_source=uploaded`），全部手工信评附件绑定为 `report_in`；其他材料及库引用附件不生成新报告。
- Mapper：复用 `mapper/CrmwPoolAdjustMapper.java` / `CrmwPoolAdjustMapper.xml`（**无独立 FlowMapper**）
- 实体：`entity/crmwpooladjustflow/CrmwPoolAdjustAuditReq.java`（含 `AttachmentChange` 内部类）、`CrmwPoolAdjustAuditDto.java`
- SQL：`sql/rrs_crmw_pool_status_schema.sql`、`sql/rrs_flow_definition_schema.sql`
- 测试：`CrmwPoolAdjustFlowApiTest.java`、`CrmwPoolAdjustFlowServiceTest.java`

## 业务入口与处理范围

我的事宜的用户/角色名单仅控制新页面初次加载时的业务入口显示；本业务查询、详情、步骤、附件和审批不校验该名单。后端通过 `AdminUserIdUtil` 统一识别管理员（用户 ID 为 1 或整数 10000～10100）：普通用户仅处理本人待办，不能处理他人或无处理人的步骤；管理员可接管待办，优先处理本人步骤。原状态、会签、驳回修改及池查看、调整、导入权限保留。详见 [我的事宜](06-my-matters.md)。


## 标的证券主档差异提示

CRMW 申请、详情、审核的证券基本信息区保留既有快照回显、编辑权限、选池、校验与提交行为，复用 `js/security_master_diff.js` 和 `css/security_master_diff.css`。独立调用 `POST /api/v1/securityPoolAdjust/querySecurityMasterDetail`（入参 `{ securityCode: 标的证券代码 }`，返回 `SecurityInfoDetailDto`）只读查询当前主档，不传凭证代码或申请 ID，不合并快照、不写数据库。

与主档不同的字段标签以橙色轻度突出，悬停或键盘聚焦显示页面值、主档值和本次读取时间；空值提示“（空）”。日期格式及数字小数位按业务值比较，零值与空值不同。编辑即时更新标记，不重新请求。申请/详情调整模式的担保人名称、内评分取当前选择控件；详情只读模式及审核取原页面快照值。ABS 权益人/自选权益人名称和市场关联代码不参与比较。

CRMW 凭证基本信息由 `queryCrmwDetail` 直接读取主档，保持原逻辑，不重复增加对比请求。对比失败显示“主档对比数据暂不可用”，不阻断原操作；换券、同券重载、返回列表和销毁时旧响应不得回写。公共开关 `window.RrsSecurityMasterDiff.enabled` 的定义设为 `false` 并刷新页面，即可关闭所有接入页面的附加请求、样式和提示；打印/PDF 保持原有外观。主档值是本次查询结果，不保证上游实时同步，也不改变规则实际使用的数据。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。

## 批量及 Excel 流程展示

流程类型支持批量调入/批量调出，保留申请时实际选择。Excel 主项与同组配套项终审采用业务提示放行口径，数据存在性和 ABS 身份仍强制检查，普通单笔和批量保持原阻断规则。

ABS 在普通池或 CRMW 池有效在库且已绑定权益人，或在途申请（00/11）已选权益人时，调入和调出都必须沿用该主体及其评分。页面锁定权益人和自选权益人，后端拒绝清空或换选。仅在库但未绑定、也没有在途已选主体时，两项可选可清空。人工申请可保留空主体和空内评，整条快照缺失仍报错。
