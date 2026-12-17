# 禁投池调整 · ABS债 Tab（申请）需求说明

> 前端页面：`forbidden_pool_adjust.html`（列表 Tab「ABS债」+ `absDetail` 视图）  
> 后端前缀：`/api/v1/forbiddenAbsPoolAdjust`  
> 角色定位：对 **ABS 债**（`rrs_securityinfo.abs_flag=1`）发起债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23)入/出池申请。ABS 跟随主体由独立对账处理，此入口用于单券人工调整。


### 证券市场与历史展示

证券主档仅保留当前 `wind_code`，主档保留独立外部 `sec_id`，末尾追加 `market VARCHAR(10) DEFAULT NULL`，与 Wind `EXCHMARKET` 原值一致。市场经统一服务直接读取 `rrs_securityinfo.market`（银行间使用 NIB），临时代码使用登记市场。详情返回 `marketCode`、只读 `relatedMarketCodes: [{ windCode, marketCode }]`，按 Wind ISIN 关联同券代码，同市场多个代码完整展示。同券关联市场与投资池投资市场共用 `MarketCode` 集合（`SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`），不另设白名单。先按 Wind `EXCHMARKET` 筛选主代码和关联代码，再查询本地主档；范围外代码不参与关联展示、关联校验和关联出入库，缺少主档不阻断，范围内缺少主档或市场仍报错。不按代码后缀或 `S_INFO_EXCHMARKET` 推断；目标池勾选的市场仍是逐券入池限制，不用于裁剪同券集合。证券池、ABS、CRMW、批量、Excel 及临时转正复用同一查询。旧市场字段不再提交、写主档或写证券/CRMW 快照。历史详情和审批在读快照后补查当前关联关系，其他业务信息保留原快照。每条实际代码按自身市场独立校验。


“是否特征”追加“是否标准信用债”（`bondYesFlags` 选项 `stdCredit`），勾选仅筛选证券主档 `std_credit_flag=1`，与其他特征按 AND 组合；不勾选时不限制该字段。对应列表追加 `stdCreditFlag` 列：1=是，其他值（含 NULL）按现有是否类标识显示否，接口保留原始数值，沿用是=`success`、否=`info` 的 Tag。仅使用上游维护的原始标志，不按其他特征或 `std_clause_flag` 推断；CRMW 按标的证券筛选及展示。

## 同券跨市场整组校验

同一 ISIN 的债券按各市场实际代码读取证券主档状态及在池情况。调入和调出结果均保留主券及每个关联市场的独立记录。证券状态为 `D`（债券视为到期）或调出时已不在目标池的关联码保留在结果中，仅该行标记为不可调整并展示原因。其余有效码继续按组校验。有效码中任一项命中在途等阻断规则时，按 `adjustGroupKey` 拦截整个可提交组。明确选中的主券到期时，仍展示各市场结果，本组不可提交。其他独立调库组不受影响。

“放开规则”由主券传递给所有关联券，仅跳过既有主体债入库矩阵规则；在途流程、市场、品种、到期、容量及其他硬限制仍按每个实际代码校验。

ABS 债人工单笔调入由后端按当前同券关系重新核对各目标池应提交的代码，提交及终审逐码复核调入，实际提交的代码到期时要求重新校验整组。逐券活动流程检查继续执行。

---

## 1. 背景

| 链路 | 对象 | 池范围 | 说明 |
|------|------|--------|------|
| 禁投池调整 · 主体 | 发行主体 | 债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23) | 主体生效后由独立任务同步旗下债券 |
| **禁投池调整 · ABS债** | 单只 ABS 债 | **债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23)** | 本期新增；债级，不同步主体下其他债 |
| 证券池调库 | 普通债等 | 权限内全量 | 交互参考对象；后端**不共用**接口 |

老系统对应：`querybondabs.jsp`（`abs_limit=1` + `LIMITPOOLID_XYJJ` + ABS 板块过滤）。新系统用 `abs_flag=1` 标识 ABS。

---

## 2. 页面概览

仅含权债（`inrightFlag=1`）展示只读的下一个行权日（`dateNext`），证券期限提示同样按含权标志展示。转债类可手填转换价值(元)（`convertValue`），单笔手工调库审批通过或直通生效时从快照回写证券主档，规则同 [证券池调整](04-security-pool-adjust.md)。

同一 Vue 实例 `#forbidden_pool_adjust`：

| 状态 | 含义 |
|------|------|
| `listTab` | `company` / `abs`（仅列表页展示 Tab） |
| `currentPage` | `list` / `detail`（主体）/ `absDetail`（ABS） |
| `absAdjustStep` | `1` 选池 / `2` 校验提交 |

- **列表 · 主体**：既有主体检索与调库入口，逻辑不变。  
- **列表 · ABS债**：筛选证券代码（前缀匹配） / 简称 / 发行人，以及是否特征多选 `bondYesFlags`（担保/含权/回售/赎回/永续/私募/ABS/次级/标准信用债，勾选即「是」、多选 AND，口径对齐证券池调库）；表格列对齐证券池调库列表（含是否类字段，见下）。
- **ABS 详情**：证券基本信息的字段及顺序与证券池调库完全一致（步骤1可编辑、步骤2只读），其下方财务区在步骤 1 四列可编辑、各列独立切换同年报告类型，允许补录缺失报告期；步骤 2 只读。页面查询 `115004000=担保人`、`115203000=差额支付承诺人`、`115200000=债务主体`、`115201000=原始权益人` 四类关系主体；同一主体兼多类关系时按类型分别返回，仅对同证券、同主体、同类型去重；按映射排序号 `1/2/3/4` 升序、同类型内评时间倒序，并默认选中第一条。ABS 展示权益人和自选权益人，担保 ABS 同时展示担保人及担保人主体内评分。担保人独立初始化，已有有效选择时优先回显，否则选择首个担保人。评分随担保人选择更新。主体内评分优先取自选权益人，后端直接使用页面已查询的名称及评级；未绑定时两者均可留空，主体内评分为空。后续为当前所在池 → 可调入/可调出（仅 15/16/17/23）→ 校验 → 流程选择 → multipart 提交；固定底栏始终为内容区预留安全间距。
- **URL 入口**：同页 `applyUrlCompanyOrList()`。带 `companyCode` 进主体详情；带 `securityCode`（无主体码）切 ABS Tab 并进入该券。ABS 详情「返回」先 `closeActiveTab()`。

审批：**不**新建 ABS 审核页。非直通流程进入「我的事宜」，`businessScene` 为 `securityAdjust`，打开 `security_pool_adjust_approve.html`。

### 财报展示与独立保存

按中国标准时间的当前自然年确定四期：默认前三列为前三年年报，第四列为数据库最新一期；最新一期恰好为上一年年报，或主体完全没有财报时，显示前四年年报。缺失期保留报告日期，指标为空，不以季报或其他年份替代。

右上角“保存”和“下一步”均保存本次编辑过的全部报告期及城投债/产业债指标，包含切换后未显示的修改。下一步先完成页面必填检查，再保存财报、执行调库校验、进入步骤二；保存失败保留编辑并停留原页，调库校验失败不撤销已保存财报。最终提交不再携带或回写财报。

复用证券池的四期查询、指定报告期查询和 `saveIssuerFinancialList` 接口，入参与整期指标覆盖规则见 [04] 第 2.7 节。财报主体由 ABS 证券代码确定。

### 2.1 ABS债列表表格列

对齐 [04-security-pool-adjust.md](04-security-pool-adjust.md) 主列表。后端 `querySecurityPage` 为 `SELECT si.*`，原始 flag / 文案原样返回，**不做** code→中文映射；是否类字段由前端判定并展示「是/否」Tag（是=`success`，否=`info`）。**仅主列表展示**，ABS 详情「证券基本信息」不增加这些字段。

| 列 | prop / 判定 | 渲染 |
|---|---|---|
| 序号 | — | `(pageIndex-1)*pageSize + $index + 1` |
| 证券代码 | `windCode` | 可点击 → `absHandleAdjust` |
| 证券简称 | `shortName` | 可点击 |
| 证券全称 | `fullName` | tooltip |
| 发行人 | `issuer` | tooltip |
| 证券类型 | `securityTypeName` | `el-tag type=info` |
| 发行总额(亿) | `issueAmountplan` | 等宽字体 |
| 当期利率(%) | `couponRate` | 等宽字体 |
| 起息日期 | `carryDate` | 居中 |
| 到期日 | `maturityDate` | 居中 |
| 剩余期限(年) | `dateExists` | 天÷365，四位小数 |
| 证券评级 | `ratingBond` | `el-tag type=success` |
| 主体评级 | `ratingBondissuer` | 空值空白 |
| 主体内评分 | `innerIssuerRating` | `el-tag` |
| 是否担保 | `guarantFlag` | `===1` 为是 |
| 是否含权 | `inrightFlag` | `===1` 为是 |
| 是否标准信用债 | `stdCreditFlag` | 1=是，其他值（含 NULL）为否；是/否 Tag |
| 是否永续 | `yxFlag` | `===1` 为是 |
| 是否私募 | `issueType` / `innerClass` | 对齐 `isPrivateBond`：发行方式或内部分类含「私募」 |
| 是否ABS | `absFlag` | 对齐 `isAbs`：仅按 `absFlag=1` 判定（本列表强制 `abs_flag=1`，通常均为「是」） |
| 是否次级 | `cjFlag` | `===1` 为是 |
| 操作 | — | 「调库」→ `absHandleAdjust` |

---

## 3. 接口清单

前缀 `/api/v1/forbiddenAbsPoolAdjust`，全部 POST。

| 路径 | 用途 |
|------|------|
| `querySecurityPage` | ABS 债分页（强制 `abs_flag=1`） |
| `querySecurityDetail` | 详情头部；非 ABS 抛错 |
| `queryAdjustPoolList` | 可调池，**硬编码仅债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23)** |
| `querySecurityPoolStatus` | 当前券所在池 + 主体所在池 |
| `checkAdjust` | 可行性校验 + 联动/互斥 + 流程候选 |
| `addAdjustLog` / `addAdjustLogWithFiles` | 提交（前端主入口 multipart） |
| `queryAdjustLogList` | 调库记录 |
| `queryAdjustStepList` | 步骤 |
| `queryLastCreditReport` | 近 6 个月信评回填（当前券优先，再查同主体；包含手工信评附件） |

公共：`/api/v1/attachments/*`、`/api/v1/reports/*`。

信评回填只查询近 6 个月审批通过的调入日志，附件分类限定 `credit_report_in` / `credit_report_out` / `credit_report_hand`。同一日志内按手工信评附件、内部库、外部库的顺序选择，分别赋值 3/2/1 并使用 `CASE ... END DESC`，同类附件按 `id DESC` 取 ID 最大的一份；手工信评附件通过相同 `file_name` 反查 `rrs_report_in` 的 `report_in` 库附件，返回报告库附件 ID 供再次提交。选定历史记录后，若查不到有效报告或库附件则不回填，不再尝试更早记录；其他材料的手工上传不回填。报告库分类仍为 `report_in`，原有/新增报告由 `data_source` 区分。

ABS 同主体证券统一按 `rrs_securityinfo.issuer_code` 关联，涵盖主体所在池、近半年报告豁免和同主体信评回填，以及保留的简易流程最大剩余期限、指定天数非简易入池查询。名称不同但代码相同仍关联，名称相同但代码不同不关联；`issuer` 保留名称展示和筛选用途。

### 请求/响应实体（独立包）

`com.znty.rrs.entity.forbiddenabspooladjust`：

- `ForbiddenAbsPoolAdjustReq`
- `ForbiddenAbsPoolAdjustCheckReq`
- `ForbiddenAbsPoolAdjustSubmitReq` / `ForbiddenAbsPoolAdjustSubmitDto`

列表/详情展示 DTO 可复用 `securitypooladjust` 包内 `SecurityInfoDto` 等结构（Controller 返回类型）。

---

## 4. 核心业务规则

1. **ABS 识别**：`COALESCE(abs_flag,0)=1`；详情/校验/提交均 `validateAbsSecurity`，否则「非 ABS 债不允许在此调整」。  
2. **目标池**：选池查询按权限返回 15、16、17、23。校验和提交要求填写 `targetPoolId`，并按实际目标池执行原有规则。
3. **落表**：`ip_adjust_log` / `ip_adjust_step` / `ip_pool_status`（`audit_status` 状态机与同构链路一致）；批次号前缀 `BOND`。  
4. **禁止**：调用 `syncCompanyBonds*`；调用 `SecurityPoolAdjustService` / `ForbiddenPoolAdjustService` 调库业务入口；内部报告生成复用 `ReportService.addInternalReportsOnFinish` 公共方法。
5. **直通**：即时写/软删池状态，落池成功后按正常审批口径将手工信评附件生成内部报告；**非直通**：`00` 进审批。每条有 `credit_report_hand` 的调库记录生成一份 `rrs_report_in`（`data_source=uploaded`），全部手工信评附件绑定为 `report_in`；其他材料和库引用附件不生成新报告，与落池同事务，失败整体回滚。
6. **黑名单质押库17**：单只 ABS 调入时发行主体须命中三个条件之一；调出时须三个条件全部不满足。该条件为必要条件，不替代原有池锁定、容量、限制和互斥校验。

---

## 5. 后端类索引

| 层 | 类 |
|----|-----|
| Controller | `ForbiddenAbsPoolAdjustController` |
| Service | `ForbiddenAbsPoolAdjustService` |
| Mapper | `ForbiddenAbsPoolAdjustMapper` + XML |
| 测试 | `ForbiddenAbsPoolAdjustApiTest` |

---

## 6. 验收

- [ ] 列表 Tab「主体」「ABS债」；主体行为与改前一致  
- [ ] ABS 列表仅 `abs_flag=1`  
- [ ] ABS 主列表在操作列前展示是否担保/含权/回售/赎回/永续/私募/ABS/次级/标准信用债（是/否 Tag，口径对齐证券池调库）
- [ ] 页面选池仅提供债券禁止库(15)/观察池(16)/黑名单质押库(17)/重点观察名单(23)，按权限过滤
- [ ] 非 ABS 详情/校验失败  
- [ ] 直通只动该 ABS 的 `ip_pool_status`，不同步同主体其他债  
- [ ] ABS 独立调入17须主体命中三条件之一，独立调出17须三个条件全部不满足
- [ ] 非直通可在我的事宜进入证券池审核页  
- [ ] ApiTest 通过  


## 证券主档差异提示

ABS 申请视图 `absDetail` 的基本信息区复用 `js/security_master_diff.js` 与 `css/security_master_diff.css`，独立调用 `POST /api/v1/securityPoolAdjust/querySecurityMasterDetail`（`{ securityCode }` → `SecurityInfoDetailDto`）只读查询当前证券主档。仅用于显示差异，不调用证券池调库业务入口，不改变 ABS 原有详情取数、编辑权限、校验、提交及审批。编辑后的页面值也参与对比。ABS 新申请直接显示主档 `date_exists_str`。历史详情和审核复用证券池页面，期限规则见 [11](11-security-pool-adjust-detail.md)。

与主档不同的字段标签以橙色突出，悬停或键盘聚焦显示页面值、主档值和本次读取时间；空值显示“（空）”，日期格式与数字小数位差异按相同内容处理，零值与空值不同。担保人主体内评分按 `innerGuarantorRating` 比较；普通/自选权益人名称与市场关联代码不参与比较。提示不覆盖表单，不进入提交参数，不改变规则依据。

只在 ABS 视图请求主档，主体详情及列表不请求；换券、返回列表、切回主体和销毁时取消旧结果。读取失败显示“主档对比数据暂不可用”，原操作继续。主档值为本次读取结果，不保证上游实时同步。公共开关 `window.RrsSecurityMasterDiff.enabled` 的定义设为 `false` 并刷新页面，可统一关闭所有接入页面的请求与提示；打印/PDF 保持原有外观。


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
