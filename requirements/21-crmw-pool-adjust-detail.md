# CRMW池调库详情需求说明

> 前端页面：`crmw_pool_adjust_detail.html`
> 后端前缀：`/api/v1/crmwPoolAdjust`（详情查询 + adjust 模式首次提交，复用 [19] 接口）
> 角色定位：只读查看 CRMW 凭证与标的证券当前所在池、调库记录与流程状态；或在 `adjust` 模式下发起首次调库提交。**修改节点重新提交不在本页**（在 [20] approve.html）。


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

单 Vue 实例（`el: '#crmw_pool_adjust_detail'`），`currentPage='detail'`（默认详情页）。

**入口模式 `entryMode`**：`view`（默认，只读）/ `adjust`（调库调整）。

**初始化**（`created`）：`this.initStandaloneDetailPage()`。从 URL 取 `securityCode`/`windCode`、`crmwScode`、`targetPoolId`、`adjustLogId`/`adjust_log_id`、`adjustBatchNo`/`adjust_batch_no`、`entryMode`（`'adjust'` 或默认 `'view'`）；`adjustStep=1`；`loadDetailData(securityCode)`。

> URL 必带 `crmwScode`：`initStandaloneDetailPage` 校验 `securityCode && crmwScode`。`baseURL` 由 `js/api.js` 注入（`http://localhost:18090`）。

---

### 财报四期规则

按中国标准时间的当前自然年确定四期：默认前三列为前三年年报，第四列为数据库最新一期；最新一期恰好为上一年年报，或主体完全没有财报时，显示前四年年报。缺失期保留报告日期，指标为空，不以季报或其他年份替代。复用证券池四期查询结果，保持返回顺序并整体只读，不重复拼接最新一期。

## 2. 筛选与查询逻辑

可绑定证券列表按标的证券代码前缀筛选。

无独立筛选；`loadDetailData` 用 `Promise.all` 并发 **6 个接口**（与 [20] 审批页相同）：`querySecurityDetail`、`queryCrmwDetail`、`queryCrmwAdjustPoolList`(in)、`queryCrmwAdjustPoolList`(out)、`queryCrmwPoolStatus`、`queryCrmwAdjustLogList`。随后 `loadLogAttachments` + `loadFlowSteps`。

---

## 3. 业务逻辑

### 3.1 view 只读模式（默认）

- `isViewMode=true`、`isSecurityInfoReadonly=true`（所有证券字段 `el-input :disabled`）。
- 展示：证券基本信息（`el-descriptions` 3 列，字段及顺序同 [11]；仅 ABS 展示快照中的权益人和自选权益人。仅担保债展示快照中的担保人和担保人主体内评分。ABS 担保债同时展示两组字段，「主体内评分」取当笔生效的权益人内评。 赎回/含权债剩余期限为**年**，剩余期限为**天**且旁同步展示年）、发行主体最近三年及一期财务数据（只读，可切换城投债/产业债指标口径）、CRMW 基本信息（只读）、当前所在池、调库记录表（`showAdjustLogSection=true`）、当前流程状态表（`showFlowStatusSection=true`）。
- `showLogUploadActions=false`（信评报告/其他材料的「选择报告」「上传附件」按钮均隐藏）。
- 终态记录（`20/21/99/-1`）同样只读展示。

### 3.2 adjust 可调整模式（首次调库提交）

仅含权债（`inrightFlag=1`）展示只读的下一个行权日（`dateNext`），证券期限提示同样按含权标志展示。转债类的转换价值(元)在申请时手工填写，历史详情按本次申请快照只读展示。

- `entryMode='adjust'`：隐藏调库记录区与流程状态区，显示调库操作区（步骤1选池）。
- 仅 ABS 展示权益人和自选权益人，首次可编辑时预选上次权益人或首个候选。ABS 在普通池或 CRMW 池有效在库且已绑定权益人，或在途申请（00/11）已选权益人时，调入和调出都必须沿用该主体及其评分。页面锁定权益人和自选权益人，后端拒绝清空或换选。仅在库但未绑定、也没有在途已选主体时，两项可选可清空。两项都为空时主体内评分为空。仅担保债展示担保人和担保人主体内评分。可编辑时从该券关系主体候选中选择一名担保人，内评分随选择更新。ABS 担保债分别选择担保人与权益人。担保人优先回显已保存且仍有效的选择，否则默认选中首项，可手动改选。ABS 担保债同时展示两组字段，权益人内评展示在「主体内评分」。CRMW 详情调整提供与申请页一致的自选权益人弹窗，统一调用 `securityPoolAdjust/querySelfSelectedRightsHolderList`（不分页，最多返回 100 条）。
- 步骤1：左右双栏「可调入库」（绿）+「可调出库」（红），树形 `el-table`，叶子节点可勾选；可调入库默认仅展开「信用债大库(new)」，其他根节点默认收起（CRMW 池树不含该节点时即默认全部收起），可调出库默认全部展开；互斥校验（`handleInPoolSelect`/`handleOutPoolSelect`）。
- 步骤2（`goToStep2`）：携带所选 `guarantorCode` 调 `checkCrmwAdjust` → 展示校验结果表 + 原因建议。
- 提交（`handleSubmit`→`confirmFlowSelection`→`submitAdjustLog`）：调 `addCrmwAdjustLogWithFiles`（multipart），成功后 `backToList`（先 `closeActiveTab()`，失败再回页内列表）。顶部「返回」同样先关动态页签，禁止 `history.back()`。

### 3.3 详情页不实现修改节点重新提交

- 详情页 `view`/`adjust` 两模式；URL `entryMode='process'` 会被归一化为 `view`。
- **没有** `audit_status='11'` 识别逻辑、**没有调用** `submitAdjustAudit`。
- `adjust` 模式的提交走 `addCrmwAdjustLog`（创建全新记录，初始 `00`/`20`），是首次调库申请本身。
- 真正的「修改节点重新提交」（`audit_status='11'`）发生在 `crmw_pool_adjust_approve.html`，通过 `submitAdjustAudit` 完成。

---

## 4. 接口清单

详情页复用 `CrmwPoolAdjustController` 的查询/校验/提交接口（见 [19] 接口清单），**不调用** `CrmwPoolAdjustFlowController`。主要接口：

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `crmwPoolAdjust/querySecurityDetail` | securityCode，可选 adjustLogId、newAdjustment | `SecurityInfoDetailDto` | adjust 模式无日志 ID 时传 newAdjustment=true，从标的主档初始化；只读详情优先回显本笔快照 |
| `crmwPoolAdjust/queryCrmwDetail` | securityCode | `SecurityInfoDetailDto` | CRMW 凭证详情 |
| `crmwPoolAdjust/queryCrmwAdjustPoolList` | securityCode, adjustDirection, currentUserId | `List<PoolDto>` | 可调入/调出池 |
| `crmwPoolAdjust/queryCrmwPoolStatus` | securityCode | `SecurityPoolStatusDto` | 当前证券/主体所在池 |
| `crmwPoolAdjust/queryCrmwAdjustLogList` | securityCode, adjustBatchNo? | `List<AdjustLogDto>` | 组合全部历史及同批关联项 |
| `crmwPoolAdjust/queryCrmwAdjustStepList` | adjustLogId, adjustBatchNo | `List<IpAdjustStepDto>` | 流程步骤列表 |
| `crmwPoolAdjust/checkCrmwAdjust` | `AdjustCheckReq`（含 guarantorCode） | `AdjustCheckDto` | adjust 模式校验确认，后端复核所选担保人 |
| `crmwPoolAdjust/addCrmwAdjustLog`（JSON）/ `addCrmwAdjustLogWithFiles`（multipart） | `CrmwPoolAdjustSubmitReq`（含 guarantorCode） | `AdjustSubmitDto` | adjust 模式首次提交，快照保存所选担保人及最新内评分 |
| `attachments/queryAttachmentList` | adjustLogIds[]（兼容 adjustLogId） | 附件列表（含 mainId） | 批量加载调库记录附件，单页一次请求 |
| `attachments/downloadAttachment` | id | `ApiResponse<String>`（Base64） | 下载附件 |
| `reports/queryInReportPage` / `queryOutReportPage` | 分页+筛选 | PageResult | 信评报告弹窗 |

> 路径均带前缀 `/api/v1/`。

---

## 5. 关键数据库表

view 模式纯读：`ip_pool_status_crmw`（查询当前池）、`ip_adjust_log`（调库记录）、`ip_adjust_step`（流程步骤）、`ip_investment_pool`、`rrs_securityinfo`（表结构见 `rrs_external_import_schema.sql`）、`wf_flow_definition`。adjust 模式提交时写 `ip_adjust_log`/`ip_pool_status_crmw`/`ip_adjust_step`/`sys_attachment`，与 [19] 完全一致。

---

## 6. 状态流转

详情页 view 模式只读展示各状态记录；adjust 模式提交时状态变迁同 [19]（直通→`20`，非直通→`00`）。`audit_status` 枚举与全站一致（`-1/00/11/20/21/32/99`）。`queryCrmwAdjustLogList` 返回组合全部历史及同批关联项，包含终态记录。

---

## 7. 与其他池模块的差异

- **CRMW 基本信息**只读展示凭证主档中的全称、名称、代码、证券类型、发行人名称和主体内评分，缺值留空。
- **URL 必带 `crmwScode`**：`initStandaloneDetailPage` 校验 `securityCode && crmwScode`。
- **6 接口并发**（比证券池详情多 `queryCrmwDetail`）。
- 其余模式逻辑（view/adjust 归一化、流程步骤定位/去重/合并、附件展示下载）与证券池详情页一致。

---

## 8. 验收标准

- view 模式纯只读，无任何提交/审批入口；终态与进行中记录均能展示。
- adjust 模式提交走 `addCrmwAdjustLogWithFiles`，新建记录初始 `00`/`20`，不更新已有 `11` 记录。
- `queryCrmwAdjustLogList` 返回当前组合全部历史及同批关联项，包含终态，不按传入批次过滤。
- CRMW 基本信息区块正确展示。

## 9. 关键源码索引

- 前端：`znty-rrs-ui/crmw_pool_adjust_detail.html`（`initStandaloneDetailPage`、`loadDetailData`、`entryMode` 归一化、`loadFlowSteps`、`uniqueAdjustLogsByFlow`、`flowStepSpanMethod`、首次提交 `submitAdjustLog`）
- Controller：复用 `CrmwPoolAdjustController.java`
- Service：复用 `CrmwPoolAdjustService.java`
- Mapper：复用 `mapper/CrmwPoolAdjustMapper.xml`
- 实体：复用 `entity/crmwpooladjust/*`
- SQL：`sql/rrs_crmw_pool_status_schema.sql`


## 标的证券主档差异提示

CRMW 申请、详情、审核的证券基本信息区复用 `js/security_master_diff.js` 和 `css/security_master_diff.css`。独立调用 `POST /api/v1/securityPoolAdjust/querySecurityMasterDetail`（入参 `{ securityCode: 标的证券代码 }`，返回 `SecurityInfoDetailDto`）只读查询当前主档，不传凭证代码或申请 ID，不合并快照、不写数据库。

与主档不同的字段标签以橙色轻度突出，悬停或键盘聚焦显示页面值、主档值和本次读取时间；空值提示“（空）”。日期格式及数字小数位按业务值比较，零值与空值不同。编辑即时更新标记，不重新请求。申请/详情调整模式的担保人名称、内评分取当前选择控件；详情只读模式及审核取原页面快照值。ABS 权益人/自选权益人名称和市场关联代码不参与比较。

CRMW 凭证基本信息由 `queryCrmwDetail` 直接读取主档，保持原逻辑，不重复增加对比请求。对比失败显示“主档对比数据暂不可用”，不阻断原操作；换券、同券重载、返回列表和销毁时旧响应不得回写。公共开关 `window.RrsSecurityMasterDiff.enabled` 的定义设为 `false` 并刷新页面，即可关闭所有接入页面的附加请求、样式和提示；打印/PDF 保持原有外观。主档值是本次查询结果，不保证上游实时同步，也不改变规则实际使用的数据。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。

## 批量及 Excel 流程展示

流程类型支持批量调入/批量调出，保留申请时实际选择。Excel 主项与同组配套项终审采用业务提示放行口径，数据存在性和 ABS 身份仍强制检查；普通单笔和批量保持原阻断规则。
