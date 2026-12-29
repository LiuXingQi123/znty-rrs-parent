# CRMW池调库申请（调入/调出）需求说明

> 前端页面：`crmw_pool_adjust.html`（列表 + 详情两视图）
> 后端前缀：`/api/v1/crmwPoolAdjust`
> 角色定位：业务人员先选择一个 CRMW 凭证，再选择可绑定的债券类标的证券（`category_type='bond'` 且不能是 CRMW 凭证），在权限范围内发起 CRMW 池的调入或调出申请。逻辑与证券池调库（[04]）同构，差异见第 7 节。


### 证券市场与历史展示

证券主档仅保留当前 `wind_code`，主档保留独立外部 `sec_id`，末尾追加 `market VARCHAR(10) DEFAULT NULL`，与 Wind `EXCHMARKET` 原值一致。市场经统一服务直接读取 `rrs_securityinfo.market`（银行间使用 NIB），临时代码使用登记市场。详情返回 `marketCode`、只读 `relatedMarketCodes: [{ windCode, marketCode }]`，按 Wind ISIN 关联同券代码，同市场多个代码完整展示。同券关联市场与投资池投资市场共用 `MarketCode` 集合（`SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`），不另设白名单。先按 Wind `EXCHMARKET` 筛选主代码和关联代码，再查询本地主档；范围外代码不参与关联展示、关联校验和关联出入库，缺少主档不阻断，范围内缺少主档或市场仍报错。不按代码后缀或 `S_INFO_EXCHMARKET` 推断；目标池勾选的市场仍是逐券入池限制，不用于裁剪同券集合。证券池、ABS、CRMW、批量、Excel 及临时转正复用同一查询。旧市场字段不再提交、写主档或写证券/CRMW 快照。历史详情和审批在读快照后补查当前关联关系，其他业务信息保留原快照。每条实际代码按自身市场独立校验。


“是否特征”追加“是否标准信用债”（`bondYesFlags` 选项 `stdCredit`），勾选仅筛选证券主档 `std_credit_flag=1`，与其他特征按 AND 组合；不勾选时不限制该字段。对应列表追加 `stdCreditFlag` 列：1=是，其他值（含 NULL）按现有是否类标识显示否，接口保留原始数值，沿用是=`success`、否=`info` 的 Tag。仅使用上游维护的原始标志，不按其他特征或 `std_clause_flag` 推断；CRMW 按标的证券筛选及展示。

---

## 标的债券一券多码调库

- CRMW 凭证本身为单一代码，不存在多市场扩批；仅将其绑定标的债券按 Wind `S_INFO_ISINCODE` 展开同券代码，排除自身、去重、不递归。临时代码不参与同券展开。
- `checkCrmwAdjust` 在手工、联动、互斥项生成后追加 `itemTag=related` 的关联调整项。每个实际代码独立校验市场、凭证+标的组合在池状态、活动池组、冻结期和原调库规则；同池调入累计主项及已通过关联项的容量。同一 ISIN 的债券按各市场实际代码读取证券主档状态及在池情况。调入和调出结果均保留主券及每个关联市场的独立记录。证券状态为 `D`（债券视为到期）或调出时已不在目标池的关联码保留在结果中，仅该行标记为不可调整并展示原因。其余有效码继续按组校验。有效码中任一项命中在途等阻断规则时，按 `adjustGroupKey` 拦截整个可提交组。明确选中的主标的到期时，仍展示各市场结果，本组不可提交。其他独立调库组不受影响。
- 人工单笔调入由后端按当前同券关系重新核对各目标池应提交的代码。普通批量和 Excel 复用本次校验结果中的实际代码集合。普通调库提交及终审逐码复核调入，实际提交的代码到期时要求重新校验整组。Excel 提交及终审沿用到期作为调整提示的口径。逐券活动流程检查继续执行。
- 关联项保持同一个 `crmwScode/crmwStype`，`sourceSecurityCode` 为触发主组合键 `crmwScode|securityCode`，共用原主项的 `adjustGroupKey`、流程与 CRMW 批次号，仅手工项创建流程步骤；关联项的报告要求由同组手工项承担。
- 提交 `items[]` 新增 `securityCode/securityShortName/securityType`，记录、快照与最终落池使用实际标的身份。未传明细代码的旧单组合请求继续使用请求级主券代码。直通即时生效，人工审批仅最终 `20` 同批落池；出池精确匹配原凭证、实际标的和目标池，保留其他凭证的组合。
- 批量及 Excel 导入透传实际代码；同批显式选择多个同券代码时按凭证+标的+目标池+方向去重，手工主项优先。Excel 关联项的全称、市场、类型来自自身主档。
- 活动流程通过同批任一组合定位，关联码审批中不能在相同池组重复申请。`queryCrmwAdjustLogList` 返回当前组合全部历史及同批关联项，不按请求批次或终态过滤；返回项增加 `securityCode/securityShortName`，申请校验表和审核/详情记录表展示实际标的代码与名称。
- 临时代码转正（人工更新及债券临时代码替换任务）保留原凭证，将标的扩展为正式同券全部市场代码；流程中原主项换码并补关联项及 CRMW 快照，沿用原发起人、批次和审批步骤；已在池临时标的退出，正式组未在池则整组进入，已有完整正式组不重复进入。调入互斥按目标池自身配置，在同凭证下逐市场补配套调出，不反向推断关系；流程中沿用原批次等待审批，已在池转换随本次即时生效，已有同批调出不重复追加。组合去重使用原凭证、实际标的及池；新生成的即时生效调库日志和池状态调整人为系统（0/系统），历史终态记录不改写。
- 自动到期调出继续逐条扫描实际在池组合，不再二次按 ISIN 扩批；本次不调整定时任务规则，不迁移历史数据，不变更表结构。

## 1. 页面概览

单 Vue 实例（`el: '#crmw_pool_adjust'`），`currentPage` 在 `'list'`/`'detail'` 两视图间切换：

- **list 页**：CRMW 凭证 section（单选 radio + 分页表格）+ 可绑定证券搜索区 + 可绑定证券分页表格。
- **detail 页**：返回按钮 + 证券基本信息（字段与顺序同 [04]/[11]；仅 ABS 展示权益人和自选权益人，首次可编辑时默认选择首个权益人，已确认或在途主体优先回显。仅担保债展示担保人和担保人主体内评分。可编辑时从该券关系主体候选中选择一名担保人，内评分随选择更新。ABS 担保债分别选择担保人与权益人。担保人优先回显已保存且仍有效的选择，否则默认选中首项，可手动改选。ABS 担保债同时展示两组字段，权益人内评展示在「主体内评分」。 `115200000` 展示为“债务主体”；「剩余期限(天)」`date_exists` 隐藏保留，只读「证券期限」展示 `date_exists_str`；含权/赎回行权/回购剩余期限 **年**）+ 发行主体最近三年及一期财务数据（步骤 1 四列可编辑、各列独立切换同年报告类型，步骤 2 只读）+ CRMW 基本信息（只读）+ 当前所在池 + 调库操作卡（步骤 1 选池 / 步骤 2 校验确认）+ 流程选择弹窗 + 信评报告选择弹窗。

**初始化**（`created`）：`this.applyUrlCrmwOrList()`。URL 带 `crmwScode`/`securityCode` 时选中凭证并进入该标的调库（查询/历史/事宜入口）；无参数则并发 `loadCrmwList()` + `loadList()`。`baseURL` 由 `js/api.js` 注入（`http://localhost:18090`）。默认用户取 `RrsAuth`。详情「返回」先 `closeActiveTab()`，失败再回页内列表。

---

### 1.1 发行主体财报

按中国标准时间的当前自然年确定四期：默认前三列为前三年年报，第四列为数据库最新一期；最新一期恰好为上一年年报，或主体完全没有财报时，显示前四年年报。缺失期保留报告日期，指标为空，不以季报或其他年份替代。

右上角“保存”和“下一步”均保存本次编辑过的全部报告期及城投债/产业债指标，包含切换后未显示的修改。下一步先完成页面必填检查，再保存财报、执行调库校验、进入步骤二；保存失败保留编辑并停留原页，调库校验失败不撤销已保存财报。最终提交不再携带或回写财报。

复用证券池的四期查询、指定报告期查询和 `saveIssuerFinancialList` 接口，入参与整期指标覆盖规则见 [04] 第 2.7 节。财报主体使用标的证券代码确定。

## 2. 筛选与查询逻辑

### 2.1 CRMW 凭证列表（`crmwSearchForm`）

| 字段 | 控件 | 匹配 |
|---|---|---|
| `securityCode` | el-input | 模糊（`wind_code`） |
| `securityShortName` | el-input | 模糊（`short_name`） |
| `issuer` | el-input | 模糊 |

- 接口：`POST /api/v1/crmwPoolAdjust/queryCrmwPage`，请求体 `{ securityCode, securityShortName, issuer, pageIndex, pageSize }`，返回 `PageResult<SecurityInfoDto>`。
- SQL（`queryCrmwPage`）：`FROM rrs_securityinfo si LEFT JOIN dict_security_type dst ... WHERE si.security_type='crmw'`，按 `wind_code`/`short_name`/`issuer` 模糊，`ORDER BY si.ts DESC, si.wind_code DESC`。
- 凭证列表展示凭证主档的发行人（`issuer`）和主体内评分（`innerIssuerRating`），缺值留空。
- 分页：`crmwPagination: {pageIndex:1, pageSize:5, total:0}`，`page-sizes=[5,10,20,50]`。

### 2.2 可绑定证券列表（`searchForm`）

字段：`securityCode`/`securityShortName`/`issuer`，以及是否特征多选 `bondYesFlags`（顺序与证券池调整一致：ABS / 担保 / 永续 / 次级 / 私募 / 含权 / 回售 / 赎回 / 标准信用债；勾选即筛「是」，多选 AND）。

- 接口：`POST /api/v1/crmwPoolAdjust/queryBindableSecurityPage`，返回 `PageResult<SecurityInfoDto>`。标的证券代码按前缀匹配。
- SQL（`queryBindableSecurityPage`）：`INNER JOIN dict_security_type dst ... AND dst.category_type='bond'` 限定债券大类，再通过 `WHERE si.security_type != 'crmw'` 排除 CRMW 凭证；未维护有效债券类型字典的证券不会进入候选。`bondYesFlags` 条件口径同 [04]（`abs` 为 `abs_flag=1`，`private` 为 `private_flag=1`）。
- 表格在操作列前展示是否 ABS/担保/永续/次级/私募/含权/回售/赎回/标准信用债（是/否 Tag）。
- 分页：`pagination: {pageIndex:1, pageSize:5, total:0}`，`page-sizes=[5,10,20,50,100]`。

### 2.3 CRMW 凭证选择（`handleCrmwSelect`）

单选 radio 选中 CRMW 凭证后调 `POST /api/v1/crmwPoolAdjust/queryCrmwDetail { securityCode }` → `crmwDetail`。后端 `queryCrmwDetail`：查 `querySecurityDetail(securityCode)`，null → `BizException(404,"CRMW凭证不存在")`，`securityType != 'crmw'` → `BizException("所选证券不是 CRMW 凭证")`。

### 2.4 进入详情页（`handleAdjust`）

校验 `selectedCrmw.windCode` 非空，否则 `$message.warning('请先选择一个CRMW凭证')`；读 URL 参数 `targetPoolId/adjustLogId/adjustBatchNo`；`currentPage='detail'`，调 `loadDetailData(securityCode)`。

### 2.5 详情页初始化（`loadDetailData`，`Promise.all` 并发 5 接口）

仅含权债（`inrightFlag=1`）展示只读的下一个行权日（`dateNext`），证券期限提示同样按含权标志展示。转债类可手填转换价值(元)（`convertValue`），单笔手工调库审批通过或直通生效时从快照回写证券主档，规则同 [证券池调整](04-security-pool-adjust.md)。

| 接口 | 请求体 | 用途 |
|---|---|---|
| `querySecurityDetail` | `{ securityCode }`，新申请传 `newAdjustment: true`，有申请日志时传 `adjustLogId` | 标的证券基本信息 → `bondDetail` |
| `queryCrmwAdjustPoolList` | `{ securityCode, adjustDirection:'in', currentUserId }` | 可调入池 |
| `queryCrmwAdjustPoolList` | `{ securityCode, adjustDirection:'out', currentUserId }` | 可调出池 |
| `queryCrmwPoolStatus` | `{ securityCode }` | 当前证券所在池 + 主体所在池 |
| `queryCrmwAdjustLogList` | `{ securityCode, crmwScode, crmwStype, adjustBatchNo }` | 当前组合全部历史及同批关联项（含终态） |

随后串行：构建 `currentSecurityPoolIds`、过滤调出池（仅保留证券已在其中的池及父节点）、过滤调入池（排除证券已在其中的叶子节点）、`buildPoolTree`、构建 `inMutexMap`/`outMutexMap`、`loadLogAttachments`、`loadFlowSteps`。

---

同主体证券按标的证券的 `rrs_securityinfo.issuer_code` 关联，适用于主体所在 CRMW 池汇总和近半年报告豁免；保留的简易流程最大剩余期限查询也按该代码关联。批量 CRMW 调库与 Excel 导入复用此口径。名称不同但代码相同仍关联，名称相同但代码不同不关联，`issuer` 仍用于展示和名称筛选。

## 3. 调入 / 调出 申请逻辑

### 3.1 用户操作步骤

**步骤 1（选池）**：左右双栏树表格（`row-key="id"`，仅叶子可勾选）：左「可调入库」（绿），右「可调出库」（红）。可调入库默认仅展开「信用债大库(new)」，其他根节点默认收起（CRMW 池树不含该节点时即默认全部收起）；可调出库默认全部展开。每叶子行展示投资池名称、现有数量（`currentCount`）、信评报告列、其他材料列。

步骤 1 的「取消」「下一步」与步骤 2 的「返回列表」「上一步」「提交」均使用页面专属固定底栏，滚动凭证、标的证券或校验内容时保持在可视区底部；内容区预留底部空间。

**前端互斥校验**：`handleInPoolSelect`/`handleOutPoolSelect` 检查 `inMutexMap`/`outMutexMap`，冲突弹 warning 并取消勾选。

**信评报告 / 其他材料**：`openReportDialog(poolId,'credit'|'material')` 打开弹窗，含内部报告 Tab（`/api/v1/reports/queryInReportPage`）与外部报告 Tab（`/api/v1/reports/queryOutReportPage`），支持筛选 + 分页；`el-upload auto-upload=false` 暂存 File。**打开弹窗时默认将当前标的证券编码（`bondDetail.windCode`）写入筛选条件 `securityCode` 并自动查询**。

**步骤 2（校验确认）**：显示「调库校验结果」表格（`adjustReviewList`）与「原因和建议」区。

### 3.2 接口调用顺序

1. **`goToStep2()`**：`syncSelectedPoolsFromTables()` 规范化；有担保人候选但尚未选择时提示并阻断；组装 `items`（调入 `adjustMode:'调入'`，调出 `adjustMode:'调出'`）；调 `POST /api/v1/crmwPoolAdjust/checkCrmwAdjust`，请求体 `AdjustCheckReq`：`{ securityCode, securityShortName, securityType, guarantorCode, items:[{targetPoolId,targetPoolName,poolType,adjustMode}] }`；用 `adjustCheckSeq` 防旧请求覆盖；返回 `AdjustCheckDto` 映射为 `adjustReviewList`，`adjustStep=2`。

2. **`handleSubmit()`**：校验 `validCount>0` 且 `allValidRowsHaveFlow`；打开流程选择弹窗，为每条 `validManualAdjustReviewList` 选流程，`confirmFlowSelection()` → `submitAdjustLog()`。

3. **`submitAdjustLog()`**：`collectSubmitFiles` 收集 File；`collectReportAttachmentIds` 收集已选报告库附件 ID；调 `submitAdjustMultipart('/api/v1/crmwPoolAdjust/addCrmwAdjustLogWithFiles', payload, submitFiles)`（multipart 入口；JSON 无附件入口为 `addCrmwAdjustLog`），`FormData`：`request` 为 JSON Blob，`files` 为 multipart 数组。成功后 `$message.success` + `backToList()`（先 `closeActiveTab()`，失败再回页内列表）。

### 3.3 后端 checkCrmwAdjust 完整逻辑

入口 `CrmwPoolAdjustService.checkCrmwAdjust(AdjustCheckReq)`，五阶段：

1. **前置校验** `validateCheckAdjustReq`：`securityCode` 非空、`items` 非空、每项 `poolType` 必须 `PoolType.CRMW.getCode()`（`'crmw'`），否则 `BizException("CRMW池调整仅支持选择 CRMW库")`。
2. **参数初始化** `loadSharedData`：校验 `guarantorCode` 属于当前证券允许的 Wind 担保关系，并以 AIS 最新评分覆盖本次业务对象的担保人名称、代码和内评分；未选择时不参与担保人评级下调判断。
   - `querySecurityBoByCode(securityCode)`：null → `"证券不存在"`；`securityType=='crmw'` → `"调库对象不能是 CRMW 凭证"`。
   - 全量 `investmentPoolMapper.queryPoolList()` → `poolMap`；`validateCheckTargetPools` 校验目标池均为 CRMW 池。
   - `querySecurityCurrentPoolIdList`（`ip_pool_status_crmw` 中 `audit_status='20' AND pool_type='crmw'`）→ `currentPoolIds`。
   - `queryAllPoolRelationList`（`ip_pool_relation`）→ 三层嵌套 `poolRelationMap`。
   - 证券级标志：`querySecurityHasPendingProcess`、`querySecurityPendingProcessNodeLabel`、`querySecurityInObservePool`、`queryIssuerInObservePool`。
3. **调入校验** `executeInAdjustCheck`，每项跑 `checkInConditions`：先 `checkCommonIn`（通用：池锁定/品种/市场/pending/重复入池/容量/来源/限制/互斥/弹性/禁投池/行业/开放日），再按 `categoryType` 路由类型特有校验（债券 `inCheckBondMaturity`，股票 `inCheckStockDelist`/股票入池评级限制，基金 `inCheckFundRate`）。规则明细与 [04](04-security-pool-adjust.md) 3.6 节③同构。自动追加 `in_linked` 联动调入项（`itemTag='linkage'`）、`in_mutex` 配套调出项（`itemTag='mutex'`），`inheritManualItemFailure` 手工项失败则阻断自动项。

4. **调出校验** `executeOutAdjustCheck`，每项跑 `checkOutConditions`：`checkCommonOut`（8 条通用：池锁定/pending/不在池/冻结期/限制/互斥/弹性）+ 类型特有（债券 `outCheckBondMaturity`/股票 `outCheckStockDelist`）。规则明细与 [04](04-security-pool-adjust.md) 3.6 节④同构。自动追加 `out_linked` 联动调出项。
5. **流程类型判断** `resolveAdjustFlowOptions`（仅 `canAdjust && itemTag='manual'`）：
   - 调出：`normalOutbound`，用目标池 `outFlowId/outFlowKey`。
   - 调入·命中特殊审批：若标的证券当前已在目标池 `in_mutex` 互斥池中，优先走 `specialInbound`（`bond:special-inbound`）；**信用债大库目标池默认排除**。
   - 调入·非信用债大库（`poolType != 'credit_bond'`）：`normalInbound`。
   - 调入·已在信用债大库：`resolveCreditBondAdjustFlowType` 按 `innerSort` 判断上调（`upgradeInbound`）/下调（`downgradeInbound`）。
   - 调入·不在信用债大库：白名单（默认关闭）→ 简易（`simpleInbound`）→ 默认调入，推荐优先级 白名单 > 简易 > 默认。

### 3.4 后端 addCrmwAdjustLog 完整逻辑

入口 `addCrmwAdjustLog(req, files)`，`@Transactional(rollbackFor=Exception.class)`，五阶段：

1. **前置校验** `validateSubmitReq`：`securityCode/crmwScode/crmwName` 非空、`crmwStype` 必须 `'crmw'`（否则 `"CRMW证券类型必须为 crmw"`）、`items` 非空、每项 `adjustMode/targetPoolId` 非空、`poolType` 必须 CRMW（否则 `"CRMW池调整仅支持选择 CRMW库"`）。
2. **参数初始化** `loadSubmitSharedData`：取证券（null→"证券不存在"；`securityType=='crmw'`→"调库对象不能是 CRMW 凭证"）、全量池 Map、`validateSubmitTargetPools` 校验目标池均为 CRMW、`currentPoolIds`（`ip_pool_status_crmw` `audit_status='20'`）、`poolRelationMap`、证券级标志；为每个唯一 flowId `buildFlowSnapshot`；`BatchNoContext`。
3. **调入处理** `executeInboundSubmit`，对每个调入项：
   - **报告必填校验** `checkReportRequired`（按 `in_report_restriction` none/any/internal）+ **CRMW组合校验** `checkCrmwInboundCombination`：组合已在池（`queryCrmwComboInPool` 查 `ip_pool_status_crmw` 同凭证+标的+目标池 `audit_status='20'`；同一凭证绑定其它标的不算重复）/ 凭证审批中（`queryCrmwPendingWorkflow` 查 `ip_adjust_log`+`ip_adjust_step` 同凭证 pending 步骤），不通过抛 `BizException` 中断。对应老项目 7 参 `checkCrmwInPool` 组合键；「池必填凭证」已在 `validateSubmitReq` 强制（CRMW 提交必带 `crmwScode`）。
   - `resolveManualSubmitItem` 取同组手工项；`isDirect = noFlow || isDirectFlow(snapshot)`。
   - **直通**：`buildAdjustLog` → `auditStatus=APPROVED('20')` → `addAdjustLog`（写 `ip_adjust_log`）→ `bindSubmitAttachments` → 手工项 `createInitialSteps` → `addPoolStatus`（写 `ip_pool_status_crmw`，`audit_status='20'` 即时生效）。
   - **非直通**：`auditStatus=SUBMITTED('00')` → `addAdjustLog` → `bindSubmitAttachments` → `createInitialSteps`（返回 true 即流程已到 end，升 `'20'` + `addPoolStatus`）。
4. **调出处理** `executeOutboundSubmit`：对称，先跑报告必填校验（`out_report_restriction`）+ **CRMW组合校验** `checkCrmwOutboundCombination`（组合在池：`queryCrmwComboInPool` 查 `ip_pool_status_crmw` 同凭证+标的证券+目标池 `audit_status='20'`，组合不在池则抛 `BizException`，对应老项目 `checkOutPool` 的 `checkCrmwInPool` 组合维度），生效操作 `deletePoolStatusSoft`（`UPDATE ip_pool_status_crmw SET is_deleted=1 WHERE security_code AND crmw_scode AND crmw_stype AND target_pool_id AND audit_status='20' AND pool_type='crmw'`），避免误删同一标的证券在同一池的其他 CRMW 凭证记录。新系统 `crmwScode` 使用完整 Wind 代码且全局唯一，市场代码不参与业务键。
5. **后续处理** `postSubmitProcess`：若 `req.securityInfo` 非空，`buildMergedSecurityInfo` 后仅 `INSERT` `ip_adjust_security_snapshot_crmw`（**不** UPDATE `rrs_securityinfo`）。

**批次号规则** `buildAdjustBatchNo`：
- 无流程：`"CRMW" + batchTimeText + (3000 + ++noFlowBatchSeq)`
- 调入：`"CRMW" + batchTimeText + (1000 + ++inboundBatchSeq)`
- 调出：`"CRMW" + batchTimeText + (2000 + ++outboundBatchSeq)`
- 同 `adjustGroupKey` 复用同一批次号。

**直通流程判断** `isDirectFlow` / **createInitialSteps**（懒创建）：逻辑与 [04] 完全一致。

---

## 4. 接口清单

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `queryCrmwPage` | securityCode, securityShortName, issuer, pageIndex, pageSize | `PageResult<SecurityInfoDto>` | 分页查询 CRMW 凭证列表（`security_type='crmw'`） |
| `queryBindableSecurityPage` | securityCode, securityShortName, issuer, bondYesFlags?, pageIndex, pageSize | `PageResult<SecurityInfoDto>` | 分页查询可绑定债券（仅 bond，排除 crmw；可选是否特征多选） |
| `queryCrmwDetail` | securityCode | `SecurityInfoDetailDto` | CRMW 凭证详情（必须 `security_type='crmw'`） |
| `querySecurityDetail` | securityCode | `SecurityInfoDetailDto` | 标的证券详情（不能是 crmw） |
| `queryCrmwAdjustPoolList` | securityCode, adjustDirection, currentUserId, targetPoolId | `List<PoolDto>` | 可调入/调出 CRMW 投资池列表（含互斥关系） |
| `queryCrmwPoolStatus` | securityCode | `SecurityPoolStatusDto` | 证券/主体当前所在 CRMW 池 |
| `checkCrmwAdjust` | securityCode, securityShortName, securityType, guarantorCode, items[{targetPoolId,targetPoolName,poolType,adjustMode}] | `AdjustCheckDto` | 调库可行性预校验 + 流程候选；所选担保人后端复核 |
| `addCrmwAdjustLog`（application/json） | `CrmwPoolAdjustSubmitReq`（含 guarantorCode） | `AdjustSubmitDto` | 提交调库申请（无附件）；快照保存所选担保人及 AIS 最新内评分 |
| `addCrmwAdjustLogWithFiles`（multipart/form-data） | `request`(JSON Blob) + `files`(MultipartFile[]) | `AdjustSubmitDto` | 提交调库申请（带附件，**前端实际调用入口**） |
| `queryCrmwAdjustLogList` | securityCode, adjustBatchNo | `List<AdjustLogDto>` | 组合全部历史及同批关联项 |
| `queryCrmwAdjustStepList` | adjustLogId, adjustBatchNo | `List<IpAdjustStepDto>` | 同批次流程步骤列表 |
| `attachments/queryAttachmentList` | adjustLogIds[]（兼容 adjustLogId） | 附件列表（含 mainId） | 批量加载调库记录附件，单页一次请求 |
| `attachments/downloadAttachment` | id | `ApiResponse<String>`（Base64） | 下载附件 |
| `reports/queryInReportPage` / `queryOutReportPage` | 分页+筛选 | PageResult | 信评报告弹窗内/外报告查询 |

> 路径均带前缀 `/api/v1/`；`attachments`、`reports` 前缀独立。`CrmwPoolAdjustSubmitReq` 多 `crmwName/crmwScode/crmwStype` 字段，`crmwStype` 必须为 `'crmw'`。

---

## 5. 关键数据库表

### 5.1 `ip_pool_status_crmw`（CRMW 当前状态表，独立）

直通/审批通过时 INSERT（调入）或 UPDATE 软删（调出）。表结构保留 `crmw_mktcode` 兼容历史数据，新调库不再写入或按该字段查询；`audit_status='20'` 表示已生效；调出生效 = `is_deleted=1`。

### 5.2 `ip_adjust_log`（共享调库记录表）

写入时 `pool_type='crmw'`，写入 `crmw_name/crmw_scode/crmw_stype`；物理字段 `crmw_mktcode` 仅为历史兼容保留。`adjust_batch_no` 以 `CRMW` 前缀，`audit_status` 枚举见第 6 节。

### 5.3 `ip_adjust_step`（共享流程步骤表）

`createInitialSteps` 写入前 3 步；`step_status`：pending/approve/reject/submit/auto_process/canceled。

### 5.4 其他

`ip_investment_pool`（过滤 `pool_type='crmw'`）、`ip_pool_relation`、`rrs_securityinfo`、`dict_security_type`、`wf_flow_*`（流程定义，只读构建快照）、`sys_attachment`。

---

## 6. 状态流转

### 6.1 audit_status 枚举（与全站一致）

| code | 名称 | 含义 |
|---|---|---|
| -1 | 无效调整 | 批量校验不通过 |
| 00 | 流程中 | 非直通流程提交 |
| 11 | 驳回待修改 | 复核节点 reject |
| 20 | 审批通过 | 直通 / 审批通过，`ip_pool_status_crmw` 即时落地 |
| 21 | 审批驳回 | 审批节点 reject |
| 32 | O32自动审批 | 字典保留 |
| 99 | 发起人已撤回 | 修改节点 reject |

### 6.2 流转条件（申请阶段）

- 直通流程（无流程 或 `isDirectFlow`）→ `audit_status='20'`，直接写/删 `ip_pool_status_crmw`。
- **完成后的内部报告生成**：直通、无流程即时生效及初始步骤自动结束的记录，均在最终复核及落池成功后调用 `ReportService.addInternalReportsOnFinish`，与正常终审共用一套实现。每条有 `credit_report_hand` 的调库记录生成一份 `rrs_report_in`（`data_source=uploaded`），全部手工信评附件绑定为 `rrs_report_in + report_in`；其他材料及库引用附件不生成新报告。报告、附件与落池处于同一事务，失败整体回滚。 CRMW 报告继续使用日志中的标的证券 `securityCode`，`companyCode` 取标的证券发行主体代码。
- 非直通流程 → `audit_status='00'`，`createInitialSteps` 创建 pending 步骤（展开处理人时排除本批次已出现的 `handler_id`，与 [04]/[05] 同构）；若初始即到 end 则升级 `'20'` 并落地。

后续审批推进见 [20-crmw-pool-adjust-approve.md](20-crmw-pool-adjust-approve.md)。

---

## 7. 与其他池模块的差异

- **两步选择**：列表页先选 CRMW 凭证（radio），再选可绑定债券类标的证券；`queryBindableSecurityPage` 限定 `category_type='bond'` 并排除 `security_type='crmw'`。
- **1:N 主从池状态**：`ip_pool_status_crmw` 使用 `crmw_scode + security_code` 标识凭证与标的组合（`crmw_mktcode` 仅兼容历史数据）；同时在 `ip_pool_status` 维护标的券按 `(security_code, target_pool_id, pool_type='crmw')` 唯一的主记录——首次入池写入并保留首次 `crmw_*` 凭证信息，后续同标的同池再入新凭证不新增也不更新主记录；出库（含人工、批量、Excel、CRMW 到期自动出池、CRMW 禁投自动出库及临时代码/Wind 换码）仅当 `ip_pool_status_crmw` 中同标的同池剩余有效组合数为 `0` 时，才同步软删 `ip_pool_status` 主记录。
- **共用日志表**：CRMW 与普通证券调库统一使用 `ip_adjust_log`，通过 `pool_type='crmw'` 区分。ABS 在途主体校验和页面身份恢复按日志类型分别读取 `ip_adjust_security_snapshot_crmw` 或 `ip_adjust_security_snapshot`，避免跨链路错读快照。
- **批次号前缀**：`CRMW`（证券池用 `BOND`）。
- **校验强制 poolType**：`validateCheckAdjustReq`/`validateSubmitReq`/`validateSubmitTargetPools` 均强制 `PoolType.CRMW.getCode()='crmw'`。
- **提交参数**：`CrmwPoolAdjustSubmitReq` 多 CRMW 元数据字段，`crmwStype` 必须为 `'crmw'`。
- **CRMW 基本信息**只读展示凭证主档中的全称、名称、代码、证券类型、发行人名称和主体内评分，缺值留空。
- 审批流转、校验规则、流程快照、状态枚举与证券池调库**完全同构**。
- **证券信息快照**：提交成功后写入 `ip_adjust_security_snapshot_crmw`（标的证券字段 + `crmw_name/scode/stype`），**不修改**主档；`querySecurityDetail` 有日志 ID 时优先读本笔快照。新申请直接读取 `rrs_securityinfo.date_exists_str`，同样用于准入校验和快照；查看或审批时有本笔快照则严格显示本笔快照的 `date_exists_str`（空则留白），无本笔快照时直接取 `rrs_securityinfo.date_exists_str`。规则见 [11](11-security-pool-adjust-detail.md)；无本笔快照时其他可编辑字段仍可由最近快照补充。

---

## 8. 验收标准

- 提交成功后主记录、从属记录、批次号和初始步骤一致；批次号以 `CRMW` 前缀。
- 直通流程即时入池 `ip_pool_status_crmw` 并联动维护 `ip_pool_status` 主记录；非直通流程进入流程中。
- 目标池必须为 CRMW 池（`pool_type='crmw'`），否则校验拦截。
- 调库对象不能是 CRMW 凭证本身。
- 仅 `audit_status='20'` 落地 `ip_pool_status_crmw` 及对应 `ip_pool_status` 主记录。

## 9. 关键源码索引

- 前端：`znty-rrs-ui/pages/crmw_pool_adjust.html`（`applyUrlCrmwOrList`、`loadCrmwList`、`loadList`、`handleCrmwSelect`、`loadDetailData`、`goToStep2`、`submitAdjustLog`、`submitAdjustMultipart`、`backToList`）
- Controller：`CrmwPoolAdjustController.java`（`@RequestMapping("/api/v1/crmwPoolAdjust")`）
- Service：`CrmwPoolAdjustService.java`（`checkCrmwAdjust`、`addCrmwAdjustLog`、`checkInConditions`、`checkOutConditions`、`isDirectFlow`、`createInitialSteps`、`buildAdjustBatchNo`、`resolveAdjustFlowOptions`）
- Mapper：`CrmwPoolAdjustMapper.java` / `resources/mapper/CrmwPoolAdjustMapper.xml`
- 实体：`entity/crmwpooladjust/`（`CrmwPoolAdjustReq`、`CrmwPoolAdjustSubmitReq`、`AdjustCheckReq`、`AdjustCheckDto`、`AdjustSubmitDto`、`AdjustLogDto`、`PoolDto`、`SecurityInfoDto`、`SecurityInfoDetailDto`、`SecurityPoolStatusDto`、`IpAdjustStepDto` 等）
- SQL：`sql/rrs_external_import_schema.sql`（`rrs_securityinfo`）、`sql/rrs_crmw_pool_status_schema.sql`、`sql/rrs_security_pool_adjust_schema.sql`（`ip_adjust_log`）、`sql/rrs_pool_init_schema.sql`（`ip_pool_relation`）
- 测试：`CrmwPoolAdjustApiTest.java`、`CrmwRelatedMarketAdjustTest.java`、`CrmwRelatedEntryPointTest.java`、`CrmwRelatedMarketMapperTest.java`（H2 测试运行时需 Java 11 以上）


## 标的证券主档差异提示

CRMW 申请、详情、审核的证券基本信息区复用 `js/security_master_diff.js` 和 `css/security_master_diff.css`。独立调用 `POST /api/v1/securityPoolAdjust/querySecurityMasterDetail`（入参 `{ securityCode: 标的证券代码 }`，返回 `SecurityInfoDetailDto`）只读查询当前主档，不传凭证代码或申请 ID，不合并快照、不写数据库。

与主档不同的字段标签以橙色轻度突出，悬停或键盘聚焦显示页面值、主档值和本次读取时间；空值提示“（空）”。日期格式及数字小数位按业务值比较，零值与空值不同。编辑即时更新标记，不重新请求。申请/详情调整模式的担保人名称、内评分取当前选择控件；详情只读模式及审核取原页面快照值。ABS 权益人/自选权益人名称和市场关联代码不参与比较。

CRMW 凭证基本信息由 `queryCrmwDetail` 直接读取主档，保持原逻辑，不重复增加对比请求。对比失败显示“主档对比数据暂不可用”，不阻断原操作；换券、同券重载、返回列表和销毁时旧响应不得回写。公共开关 `window.RrsSecurityMasterDiff.enabled` 的定义设为 `false` 并刷新页面，即可关闭所有接入页面的附加请求、样式和提示；打印/PDF 保持原有外观。主档值是本次查询结果，不保证上游实时同步，也不改变规则实际使用的数据。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。


## ABS 跨池唯一主体身份

- 仅 ABS 使用多主体逻辑。普通权益人查询限定 `s_info_typecode IN (115004000, 115203000, 115200000, 115201000)`；全市场自选主体弹窗统一调用 `securityPoolAdjust/querySelfSelectedRightsHolderList`（不分页，最多返回 100 条，单表查 `ais_inv_ods.wind_compintroduction` 后两段式补全最新内外评）。候选一次返回名称、代码、内评、认可机构最新外评及对应机构，选择后复用已查询数据；动态池状态不缓存。
- 同一 ABS 的所有有效在库和未结束申请（00/11）只能使用同一个主体代码。自选优先；同代码的不同关系角色或选择方式不算更换身份。该约束对单券、批量、Excel、禁投 ABS 和标的为 ABS 的 CRMW 申请均不可绕过。
- 在途身份保存在申请快照，提交不更新主档五字段。审核通过或直通生效时，在同一事务内更新 `issuer/issuer_code/rating_bondissuer/rating_bondissuer_agency/inner_issuer_rating` 并落池；驳回、撤回不改主档。
- 上游新导入 ABS 时，证券主档 `issuer / issuer_code / inner_issuer_rating / rating_bondissuer / rating_bondissuer_agency` 五字段默认为空（上游不填且不覆盖），ABS 实际发行人（计划管理人/信托/SPV）单独存放在 `abs_issuer / abs_issuer_code` 仅作展示（非 ABS 为空）。人工调入选定权益人后，审批通过或直通生效时回写主档五字段并在库期间锁定主体代码；**当该 ABS 在普通池（`ip_pool_status`）和 CRMW 池（`ip_pool_status_crmw`）均已全部出库且无在途申请（00/11）时自动解锁，允许更换新权益人**。全部出库后主档保留上次权益人 `issuer*` 不清空，再次发起调库默认预选上次权益人（未锁定可改选），新申请审批通过或直通生效后覆盖回写 `issuer*` 五字段。主体联动自动入池只生成 `audit_status=00` 的待确认调库日志，暂不写入 `ip_pool_status` 和主档五字段；研究员确认主体后才转为 `audit_status=20` 并正式入池。此前仅有驳回或撤回且从未成功确认的申请不形成绑定；未结束申请只占用实际选择的主体。历史详情保留原申请快照。
- ABS 在普通池或 CRMW 池有效在库且已绑定权益人，或在途申请（00/11）已选权益人时，调入和调出都必须沿用该主体及其评分。页面锁定权益人和自选权益人，后端拒绝清空或换选。仅在库但未绑定、也没有在途已选主体时，两项可选可清空。解锁后空选重新入库，生效时清空主档保留的上次主体和评级。
- 只读查询不因身份占用提前报错；已有在库/在途主体冲突，以及同一批内同一 ABS 选择不同主体，都在下一步以 `canAdjust=false`、`failReasons` 返回，展示于“调整说明”。冲突组的联动、互斥和关联市场项同时不可调整，其他独立证券继续校验。Excel 提示放行、放开规则均不可绕过；正式提交和终审保留身份冲突校验。人工空选快照有效，主体和评级留空，不触发联动待确认提醒。提交和审批通过前查询当前在库及在途身份并校验一致性，不增加数据行锁。
- ABS 申请阶段财报查询和独立保存通过 `selectedRatingCompany` 使用本次选择；未选择时返回空财报，不回查证券代码或历史主档，无主体不允许保存。切换主体前保存原主体尚未保存的财报修改。
- 保留现有快速流程和材料规则，不因本次改造禁用 ABS 快速资格。

## 已查询数据复用

- 权益人、担保人或自选权益人候选已带回主体代码、名称、内评、认可机构最新外评及机构；选池、校验、提交通过 `selectedRatingCompany` 传递所选主体及普通/自选名称，后端直接使用，不重复查询候选或评级
- 单券页面传递已加载的 `securityInfo`，校验、提交及快照共用；批量仍读取实际需要的完整证券信息，同批主体比较直接使用页面传入类型和主体代码，不逐项复查主档
- 财报查询/保存直接使用已知主体代码，保存后返回本次记录，不逐期回查；当前在库、在途及同一 ABS 主体一致性仍按业务时点查询

## 空主体预览与财报

清空权益人/自选权益人只清空本次页面的五字段及财报编辑缓存，并使旧响应失效，不在选池预览阶段检查主体名称。两种选择都为空时，四期财报值留白且不可编辑、不可保存；清除自选后仍有普通权益人时使用普通权益人的财报。未绑定时下一步和正式提交均允许不选权益人，身份冲突继续放在调整说明中显示不可调整。财报查询和保存复用 `selectedRatingCompany`；审核及历史只读页面沿用原展示口径。


## 批量流程与 Excel 提示放行

- 普通单笔继续使用原业务规则；普通批量追加已配置的批量流程，业务失败仍阻断
- Excel 通过 `checkExcelAdjust` 执行完整规则，再将锁池、容量、在途、限制池、到期、已在池或不在池等业务失败保留为 `failReasons` 提示，允许可识别的组合及同组配套项提交
- 凭证、标的、关联证券或目标池无法识别、类型错误、权限不足、主体选择不合法及 ABS 身份冲突仍阻断；关联主档缺失阻断整个来源组
- Excel 主项保留完整单笔候选，再追加目标池已配置的 batchIn/batchOut 并推荐；未配置时保留单笔推荐，不生成额外的批量无需审批候选
- Excel 提交不再因近期重复业务申请、在途、配套互斥调出可行性、报告必填或组合在池状态重新阻断；导入批次仍禁止重复提交，已提供的报告引用仍须有效
- 直通预检和人工终审通过同组 Excel 主项批次识别配套项，采用相同提示放行口径；标的、CRMW 凭证及目标池必须存在，ABS 身份仍强制检查
- Excel 重复调入先软删除同凭证、实际标的、目标池的旧有效状态再写新状态；调出已不在池时按完成处理，不影响其他凭证组合
- 提交保留实际选择的流程 ID、Key、类型；只有审批通过或直通成功才落池，整批数据库异常仍回滚
- 保留原候选来源、模板和页面操作，不新增表结构
