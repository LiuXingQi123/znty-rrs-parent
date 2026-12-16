# 存量证券批量调整（批量调入 / 批量调出）需求说明

> 前端页面：`stock_security_batch_adjust.html`（自包含两步式工作台）  
> 后端前缀：`/api/v1/stockSecurityBatchAdjust`  
> 角色定位：业务人员在**债券产品库**叶子池上，对存量证券做批量调入/调出；仅调入按指定来源池筛选。

与 [12-batch-security-pool-adjust.md](12-batch-security-pool-adjust.md) **同构**（校验/提交/附件/现有数量分项/在途和在池复核/直通复核），差异如下。


## 列表查询字段

- 证券代码、主体编码 `issuerCode` 按前缀匹配，证券全称 `securityFullName` 按包含匹配；留空不限制，与既有条件按 AND 组合
- 列表展示主体编码 `issuerCode`、证券全称 `fullName`，已有证券全称列直接保留；值为空时留白
- 原“发行人”“发行主体全称”查询条件及对应列表列统一显示为“主体全称”，继续使用 `issuer` 字段及原有匹配规则
- 新增条件支持回车查询，查询回到第一页，重置时清空；证券基础信息等非查询、非列表区域保持原样
- 批量页仅修改工作台内“可选证券”区域，初始投资池列表保持原样；重新进入调入/调出时清空新增条件

“是否特征”追加“是否标准信用债”（`bondYesFlags` 选项 `stdCredit`），勾选仅筛选证券主档 `std_credit_flag=1`，与其他特征按 AND 组合；不勾选时不限制该字段。对应列表追加 `stdCreditFlag` 列：1=是，其他值（含 NULL）按现有是否类标识显示否，接口保留原始数值，沿用是=`success`、否=`info` 的 Tag。仅使用上游维护的原始标志，不按其他特征或 `std_clause_flag` 推断；CRMW 按标的证券筛选及展示。

## 同券跨市场整组校验

证券池批量和存量证券批量在「下一步」复用已查到的同券关系。对同一目标池、同一调整方向下同时勾选的同券代码，按请求顺序保留首个勾选代码作为主券，其余市场由主券展开。同一实际代码在这一组同池同向结果中只显示一次。已勾选的同券代码选择了不同担保人、权益人或自选权益人时，该组不可调整，提示统一选择后重新校验。

证券状态、在池和在途情况逐码校验。证券状态为 `D`（视为到期）或调出时已不在目标池的关联码保留失败行，其余有效券继续按组校验。有效券命中在途等阻断规则时，有效组不可提交。其他独立调库组不受影响。

“放开规则”由主券传递给所有关联券，仅跳过既有主体债入库矩阵规则；在途流程、市场、品种、到期、容量及其他硬限制仍按每个实际代码校验。

**强担保豁免开关**：统一使用 `common/constants/BusinessSwitches.java` 中的代码常量 `BusinessSwitches.STRONG_GUARANTEE_ENABLED`，当前为 `false`。改为 `true` 可恢复豁免，修改后需重新编译并重启服务生效。关闭时，非 ABS 担保人内评 1 档也执行重点观察名单限制；开启时恢复原有重点观察名单准入及池间 `in_restrict` 豁免。普通担保债内评取较优值及矩阵规则不变，ABS、禁止池及其他限制池不享受该豁免。

单笔提交携带基本信息已查询的 `relatedMarketCodes: [{ windCode, marketCode }]`；后端直接使用传入集合核对各目标池的调入明细是否带齐主券及关联券，提交阶段不再查询同券关系。批量及 Excel 入口复用本次校验结果中的实际代码集合。逐券活动流程检查继续执行。

---

## 1. 与证券池批量调整的差异

| 项 | 证券池批量 | 存量证券批量 |
|----|------------|--------------|
| 目标池列表 | 包含 CRMW 池的启用叶子 | **`bond_product_root` 子树的启用叶子**（不含「债券产品库1」） |
| 可选证券筛选 | 代码 / 简称 / 市场 / 是否特征 | 另加**发行主体**；调入另加来源池；是否特征含 ABS/担保/永续/次级/私募/含权/回售/赎回/标准信用债，多选 AND |
| 来源池 | 无 | 调入固定白名单 6 项，调出不设来源池查询条件 |

**校验 / 提交与证券池批量一致**（编排细节见 [12](12-batch-security-pool-adjust.md) §3.2～§3.5）：`checkAdjust` 调用 `BatchSecurityCheckService` 一次，集中读取证券、池关系、容量、在途状态、主体名单等数据，再逐券执行共用规则，返回完整单笔候选及推荐。`addAdjustLog` 分组后委托 `submitAdjustLogBatch`（共享附件、批次号、池配置和流程快照，普通债独立直通调入从数据库按批读取证券、评级主体、在途、在池和容量），直通用 `isDirectAdjustFlow` + `recheckBeforeFinalApproval`；手工项 `adjustType=手动批量调整`。ABS 默认主体使用本次从数据库集中读取的候选。本类只编排产品库与调入来源池差异，不新建业务表。

批量提交时，担保债按每条调库日志的实际证券代码保存快照，记录提交时复核的担保人和内评。ABS 另按主体身份规则保存权益人快照。上述快照中的证券分析（`analysis`）字段统一置空，不计入快速入库 180 天证券分析资格；普通非担保债不生成快照。

---

## 2. 来源池与候选证券范围

- 调入：`querySecurityPage` 须传 `sourcePoolIds`（至少一个且 ∈ 白名单），任一所选来源有效在池即可。选 CRMW 库时按 `ip_pool_status_crmw.security_code` 匹配标的，要求池 ID 对应 `crmw_root`、`audit_status='20'` 且 `is_deleted=0`；多个有效组合的同一标的只列一次。其他所选来源按 `ip_pool_status` 查询。
- 调出：前端不展示也不传 `sourcePoolIds`，后端不应用来源池过滤；查询范围不是默认来源池的并集，而是不受来源池限制的全部候选证券。
- 方向：`in` = 不在目标产品池；`out` = 已在目标产品池。
- 候选排除主体和退市证券。勾选 CRMW 库时，组合记录对应的候选是标的债券。CRMW 凭证符合其他来源池调入条件或目标池调出条件时，可按单券办理。
- 发行主体：`issuer` 按包含匹配，`issuer_code` 按前缀匹配。

---

## 3. 接口清单

| 接口 | 说明 |
|------|------|
| `POST .../queryPoolPage` | 债券产品库根树叶子 + 权限 + 现有数量分项 |
| `POST .../querySourcePoolList` | 调入来源池白名单下拉 |
| `POST .../querySecurityPage` | 候选证券（调入按来源池过滤，调出不限制） |
| `POST .../checkAdjust` | 批量校验 |
| `POST .../addAdjustLog` / `addAdjustLogWithFiles` | 批量提交 |

---

## 4. 前端

- 菜单：债券研究 → 存量证券批量调整
- 「请选择投资池」默认收起。树请求 `includePoolTypes: ['bond_product']` 且 `includePoolCategories: ['bond']`，仅保留债券产品库分支。
- 可选证券区：调入展示来源池多选（必选），调出不展示来源池；市场筛选直接读取 `rrs_securityinfo.market`（与 Wind `EXCHMARKET` 一致，银行间使用 NIB），临时代码使用登记市场；均支持发行主体、代码、简称、市场、是否特征，默认 10 条/页；列表「剩余期限(年)」同 [12]（`dateExists` 库内为**天**，前端 ÷365 展示），并展示 ABS/担保/永续/次级/私募/含权/回售/赎回/标准信用债九列「是/否」Tag
- 仅 ABS 行展示权益人和自选权益人，默认选择首个权益人并优先恢复已确认、在库或在途主体。仅担保债行展示担保人和担保人主体内评分。担保债每行首次初始化时优先回显已保存且仍有效的担保人，否则默认选中首项。评分随选择更新。ABS 担保债独立保留担保人和权益人两项选择。自选候选列表统一使用 `securityPoolAdjust/querySelfSelectedRightsHolderList`（不分页，最多 100 条）。
- 工作台内容区为固定底部操作栏预留可滚动安全区，候选表格分页不得被“返回/下一步”遮挡

---

## 5. 主要代码

- Controller：`StockSecurityBatchAdjustController`  
- Service：`StockSecurityBatchAdjustService`  
- Mapper：`StockSecurityBatchAdjustMapper` + XML  
- 实体：`entity.stocksecuritybatchadjust.*`  
- 测试：`StockSecurityBatchAdjustServiceTest`  


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。

## 快速入库与本次材料豁免

适用证券池调整（包括详情页调库和审核页下一步模式）、证券池批量调整、存量证券批量调整及证券池 Excel 导入。证券池批量调整与存量证券批量调整均沿用单笔流程候选和推荐。证券池 Excel 导入会追加并推荐目标池已配置的批量流程。

- 信用债沿用 isSimpleInboundFlowMatched，资格在“下一步”计算，提交不重复查询矩阵、180 天入库经历或历史报告条件。资格中的历史报告要求仍保留，豁免的是本次提交材料。
- 产品库快速资格适用于 `bond_product_root` 子树启用叶子。信用债一至三级、转债核心/重点按 `ip_pool_status` 判断。CRMW 库默认认可 `ip_pool_status` 的有效在池记录和 `ip_pool_status_crmw.security_code` 的有效组合标的，任一命中即可。有效记录须审批通过且未删除。本次待申请调入来源池不计入资格。
- `BusinessSwitches.CRMW_USE_POOL_STATUS` 默认开启。改为 `false` 并重新编译、重启服务后，快速入库和材料豁免的 CRMW 来源仅认组合表。
- 材料豁免按主项快速资格决定，与选择快速、一般、特殊或批量流程无关。免材料不代表免审批，提交保留所选流程 ID、Key、类型，仍由该流程决定人工审批或直接生效。
- 行级 CheckResultItem.materialExemptionType 返回 creditBondSimple / productSource，无资格时为空；前端随主项透传，批量和 Excel 映射保持该字段。FlowOption.materialExemptionType 只记录快速候选的资格匹配信息，不再按当前选中候选决定材料规则。
- 同组联动、互斥和关联市场项跟随主项豁免；关联码逐码判断快速资格，任一不符则整组不获得快速材料豁免。独立调出及无资格主项沿用原材料规则，混合批次逐组处理，整批事务不变。
- 提交时按相同口径复核产品来源，主券复用已加载的普通在库集合，关联市场代码按自身在池记录复核。信用债简易资格沿用校验结果。材料豁免与本次所选流程无关。
- 六个相关页面统一提示“本次免提交材料（信评报告及其他附件）”，切换流程不撤去有资格主项的提示；详情和审核页补齐批量调入/调出标签。保留现有材料入口和内容，不显示合同投资范围确认提示，不增加勾选。
- 补充的报告引用仍检查有效性，材料绑定及完成后的报告生成沿用原逻辑；准入硬限制和落池复核保留，不改表，不改变其他调库链路。


## ABS 跨池唯一主体身份

- 仅 ABS 使用多主体逻辑。普通权益人查询限定 `s_info_typecode IN (115004000, 115203000, 115200000, 115201000)`；全市场自选主体保持现有来源。候选一次返回名称、代码、内评、认可机构最新外评及对应机构，选择后复用已查询数据；动态池状态不缓存。
- 同一 ABS 的所有有效在库和未结束申请（00/11）只能使用同一个主体代码。自选优先；同代码的不同关系角色或选择方式不算更换身份。该约束对单券、批量、Excel、禁投 ABS 和标的为 ABS 的 CRMW 申请均不可绕过。
- 在途身份保存在申请快照，提交不更新主档五字段。审核通过或直通生效时，在同一事务内更新 `issuer/issuer_code/rating_bondissuer/rating_bondissuer_agency/inner_issuer_rating` 并落池；驳回、撤回不改主档。
- 上游新导入 ABS 时，证券主档 `issuer / issuer_code / inner_issuer_rating / rating_bondissuer / rating_bondissuer_agency` 五字段默认为空（上游不填且不覆盖），ABS 实际发行人（计划管理人/信托/SPV）单独存放在 `abs_issuer / abs_issuer_code` 仅作展示（非 ABS 为空）。人工申请审核通过或直通成功入库后回写主档五字段并在库期间锁定主体代码；**当该 ABS 在普通池（`ip_pool_status`）和 CRMW 池（`ip_pool_status_crmw`）均已全部出库且无在途申请（00/11）时自动解锁，允许更换新权益人**。全部出库后主档保留上次权益人 `issuer*` 不清空，再次发起调库默认预选上次权益人（未锁定可改选），新申请审批通过或直通生效后覆盖回写 `issuer*` 五字段。主体联动自动入池只生成 `audit_status=00` 的待确认调库日志，暂不写入 `ip_pool_status` 和主档五字段；研究员确认主体后才转为 `audit_status=20` 并正式入池。此前仅有驳回或撤回且从未成功确认的申请不形成绑定；未结束申请仍占用本次主体。历史详情保留原申请快照。
- 主体选择和只读查询不因身份占用提前报错；已有在库/在途主体冲突，以及同一批内同一 ABS 选择不同主体，都在下一步以 `canAdjust=false`、`failReasons` 返回，展示于“调整说明”。冲突组的联动、互斥和关联市场项同时不可调整，其他独立证券继续校验。Excel 提示放行、放开规则均不可绕过；正式提交及最终审批继续强制校验主体。提交和审批通过前查询当前在库及在途身份并校验一致性，不增加数据行锁。
- ABS 申请阶段财报查询和独立保存通过 `selectedRatingCompany` 使用本次选择；未选择时返回空财报，不回查证券代码或历史主档，无主体不允许保存。切换主体前保存原主体尚未保存的财报修改。
- ABS 使用适用的一般或特殊入库流程，简易入库及产品库快速入库资格判为不匹配。
