# 临时代码管理需求说明

> 前端页面：`temp_security_code.html`
> 后端前缀：`/api/v1/tempSecurityCode`
> 角色定位：为尚未取得正式 Wind 代码的信用债维护临时证券代码，待正式证券信息明确后「更新为正式证券」并同步写入 `rrs_securityinfo`，或「取消发行」终止流程。提供查询、新增、更新、取消发行和删除能力。

---

## 1. 页面概览

单页结构（`el: '#temp_security_code'`），顶栏（SVG 图标 +「临时代码管理」+ 系统名 + `currentDateText`）+ `list-body`（`search-panel` 筛选行 + `table-card` 表格+分页）。

**3 个弹窗**：
1. **新增临时代码** `addDialogVisible`（50%）：`form-tip`「新增后状态默认为临时，并同步写入临时代码占位证券，可用于后续调库，不代表正式发行。」+ 临时证券信息区（名称/代码/市场/类型/缓释凭证代码/发行主体/发行日期/到期日期）。名称、代码输入框有 placeholder；代码提示需带市场后缀。
2. **更新正式证券** `updateDialogVisible`（50%）：`form-tip`「更新后状态变为已更新，临时证券与正式证券信息将一并保存。」+ 临时证券信息区（可编辑）+ 正式证券信息区（证券名称/代码/市场/类型）。
3. **选择发行主体** `issuerDialogVisible`：从新增表单的「发行主体」打开，表格按单选、序号、主体代码、主体全称、社会统一信用代码展示；确认选择回填主体名称和代码，取消保留表单原值。

**初始化**（`created`）：并行调用 `loadOptions()`（`/queryTempSecurityCodeOptions`）与 `loadList()`（`/queryTempSecurityCodePage`）；`mounted()` 注册 `resize` 监听，`beforeDestroy()` 清理。`baseURL` 由 `js/api.js` 注入（`http://localhost:18090`）。

---

## 2. 筛选与查询逻辑

### 2.1 筛选项（`queryParam`）

| 字段 | 控件 | 匹配 |
|---|---|---|
| `tempSecurityCode` | el-input（`v-model.trim`，回车查询） | LIKE `xxx%` |
| `tempSecurityFullName` | el-input（`v-model.trim`，回车查询） | LIKE `%xxx%` |
| `tempSecurityShortName` | el-input（`v-model.trim`，回车查询） | LIKE `%xxx%` |
| `statusList` | el-select 多选（`collapse-tags`，可清空） | `status IN (...)` |
| `oprtSourceList` | el-select 多选（`collapse-tags`，可清空）；**默认 `['manual']`** | `oprt_source IN (...)`；取值 `manual=人工 / job=定时任务 / other=其他` |

操作：`handleSearch`（重置 `pageIndex=1` 后 `loadList`）、`handleReset`（清空代码/名称/状态，操作来源恢复默认 `['manual']` 后回首页）、`openAddDialog`（新增）。

### 2.2 列表查询

临时证券代码按前缀匹配，临时证券全称、临时证券简称按包含匹配。

- 接口：`POST /api/v1/tempSecurityCode/queryTempSecurityCodePage`
- 请求体：`{ tempSecurityCode, tempSecurityFullName, tempSecurityShortName, statusList, oprtSourceList, pageIndex, pageSize }`（`TempSecurityCodeReq extends PageRequest`）
- 后端 `TempSecurityCodeService.queryTempSecurityCodePage`：`PageHelper.startPage(pageIndex, pageSize)` → `tempSecurityCodeMapper.queryTempSecurityCodePage(req)` → `PageInfo` → `PageResult`。
- SQL 行为：`FROM rrs_temp_security_code t`，`LEFT JOIN dict_security_type dst_temp ON dst_temp.security_type = t.temp_security_type AND dst_temp.is_deleted = 0`（取 `tempSecurityTypeName`），`LEFT JOIN dict_security_type dst ON dst.security_type = t.security_type AND dst.is_deleted = 0`（取正式 `security_type_name`）；`<where>` 固定 `t.is_deleted=0`，再拼 `temp_security_code LIKE`、`temp_security_full_name LIKE`、`temp_security_short_name LIKE`、可选 `status IN`、可选 `oprt_source IN`；排序按状态优先级 + `update_time`/`crte_time`/`id`。
- 列表和详情统一按 `is_deleted=0` 查询有效登记，兼容过滤历史软删数据。
- 分页：前端 `page-sizes=[10,20,50,100]`，默认 `pageSize=10`；`PageRequest` 后端 pageSize 上限 4000。
- 表格列：序号、临时证券全称/简称/代码/市场(el-tag)/类型(el-tag `tempSecurityTypeName`)、临时关联主体(`tempCompanyNameSnapshot`)、权益人(`tempRightsHolder`)、临时发行/到期日期、担保人(`guarantor`)、状态(el-tag)、**操作来源(el-tag `oprtSource`)**、证券名称/代码/市场(el-tag)/类型(el-tag `securityTypeName`)、更新时间(`updateTime`)、是否担保(el-tag)、是否永续(el-tag)、是否次级(el-tag)、是否私募(el-tag)、是否含权(el-tag)、是否回售(el-tag)、是否赎回(el-tag)、是否标准信用债(el-tag)、操作（更新/取消发行/删除）。（`tempMitigationCode` 前端隐藏但接口仍照常透传）

### 2.3 下拉选项查询

正式证券远程搜索调用 `queryFormalSecurityOptionList`，按代码前缀或名称片段匹配，最多返回 50 条。临时类型为 `crmw` 时传入 `tempSecurityType=crmw`，只返回可用的正式 CRMW 凭证。

- 接口：`POST /api/v1/tempSecurityCode/queryTempSecurityCodeOptions`
- 请求体：`{}`（`TempSecurityCodeReq`）
- 后端 `queryTempSecurityCodeOptions`：`OptionBundle` 装载 `queryCompanyOptionList(req)` + `querySecurityTypeList()`。
  - `queryCompanyOptionList`：`FROM ais_inv_ods.wind_compintroduction`（**跨库**，`COMP_ID` 对应主体代码，`COMP_NAME` 对应全称，`COMP_SNAME` 对应简称），可选按 `companyKeyword` 包含匹配名称或前缀匹配代码、`tempCompanyCode` 精确，`LIMIT 50`（不排序），返回 `companyCode/fullName/shortName`。页面加载证券类型时只读取 `securityTypes`。
  - `querySecurityTypeList`：`FROM dict_security_type WHERE is_deleted = 0 AND category_type != 'company' ORDER BY category_type ASC, sort_order ASC, id ASC`，返回 `securityType/securityTypeName/categoryType/categoryTypeName`。

### 2.4 发行主体弹窗查询

- 接口为 `POST /api/v1/tempSecurityCode/queryIssuerOptionList`，先从 `ais_inv_ods.wind_compintroduction` 查询最多 100 条匹配记录，无分页及总数统计。
- 当未按 `registerNumber`（统一社会信用代码）筛选且公司简介返回不足 100 条时，兜底查询小表 `ais_inv_analysis.t_inv_company`（按 `wind_code` 前缀、`full_name` 包含匹配，最多 100 条，统一社会信用代码返回空），在 Service 层按 `companyCode` 去重（保留公司简介记录优先）后补足至最多 100 条，以兼容仅存在于 `t_inv_company` 的少量特殊境外债发行人。
- 请求参数为 `companyCode`（前缀）、`companyFullName`（包含）、`registerNumber`（前缀）。打开时按空条件查询，重置清空条件并重新查询。
- 返回 `companyCode`、`companyFullName`、`companyShortName`、`registerNumber` 的列表。表格内滚动查看，序号从 1 开始。新增弹窗的发行人、ABS 权益人和担保人共用此选择弹窗，确认后分别以 `tempCompanyCode`、`rightsHolderCode` 和 `guarantorId` 提交。框内显示主体名称与代码，取消保留原值，点击清除可重新选择。新增与更新弹窗的字段顺序一致：临时证券代码、临时证券类型、临时证券市场、发行人；当临时证券类型为 `abs` 时在发行人后单独展示「权益人」，发行人与权益人均非必填。

---

## 3. 业务逻辑

四条工作流：

### 3.1 新增 `addTempSecurityCode`（`@Transactional`）

`validateAddReq` → 发行人（`tempCompanyCode`）与 ABS 权益人（`rightsHolderCode`）均非必填，填写时先查 `queryCompanyByCode`（`wind_compintroduction`），未命中时回退查 `queryFallbackCompanyByCode`（`t_inv_company`，按 `wind_code` 匹配）校验主体存在并解析名称（fullName 优先，其次 shortName，否则抛「发行主体缺少名称」）→ 构造 `TempSecurityCodeBo`，`secId = "TEMP_" + tempSecurityCode`，`status = TempStatus.TEMPORARY.getCode()`（`temporary`）、`oprtSource = manual`、`isDeleted=0`、`crteTime`/`updtTime=now` → `addTempSecurityCode` INSERT（回填 id）→ 同步写入 `rrs_securityinfo`（`wind_code=tempSecurityCode`，`sec_id=secId`，名称、类型；**ABS 将发行人写入 `abs_issuer` / `abs_issuer_code`、权益人写入 `issuer` / `issuer_code` 及内评 `inner_issuer_rating`；非 ABS 将发行人写入 `issuer` / `issuer_code` 及内评 `inner_issuer_rating`**；`firstissue_date`/`maturity_date` 将表单日期格式化为 `yyyyMMdd`，起息/止息/`date_exists` 未知不写，`security_status='L'` 上市中，`security_source='temporary'`；市场同时写入临时代码表 `temp_security_market` 和证券表 `market`，两处均取表单选择的市场编码）→ `queryTempSecurityCodeDetail` 返回详情（关联主档回显 `tempAbsIssuer*` 与 `tempRightsHolder*`）。正式证券字段仍为 NULL。**必须写明确的 `security_status`**：临时代码占位写 `'L'`（上市中）；外部/特殊来源若无状态写 `'U'`（未知，`SecurityStatus.UNKNOWN`）。证券到期状态筛选只排除主档状态 `D`，空值归为未到期。

新增临时代码时，「资产支持证券」（`abs`）的占位主档写入 `abs_flag=1`，可在「禁投池调整 → ABS」中查询。其他类型（含「资产证券化」`abs_all`）的占位标识为空。

新增时，表单填写的到期日同时以 `yyyyMMdd` 写入占位主档的 `maturity_date` 和 `delist_date`，并按北京时间当天与到期日计算自然日差（同日 `0天`，到期日早于当天带负号如 `-5天`，到期日为空则为 `NULL`）写入 `date_exists_str`。修改到期日时同步重算 `date_exists_str`；取消发行时改写摘牌日并清空 `date_exists_str` 为 `NULL`。后续调库、校验及快照均直接读取主档 `date_exists_str`，不再实时兜底计算。

新增弹窗提供是否担保、是否永续、是否次级、是否私募、是否含权、是否回售、是否赎回、是否标准信用债共 8 个标志，每次打开均默认「否」。新增接口接收这些可选字段，取值为 `0=否 / 1=是`，未传或传空按「否」处理，同时持久化到 `rrs_temp_security_code` 表（含 ABS 发行人 `temp_abs_issuer_code`/`temp_abs_issuer`、ABS 权益人 `temp_rights_holder_code`/`temp_rights_holder`、担保人 `guarantor_id`/`guarantor` 及 8 个标志字段）与 `rrs_securityinfo` 占位主档；列表查询与更新弹窗直接从 `rrs_temp_security_code` 读取展示（更新弹窗中 8 个标志以禁用单选框只读回显，是否担保为「是」时一并只读展示担保人）。占位主档写入 `guarant_flag`、`yx_flag`、`cj_flag`、`private_flag`、`inright_flag`、`repurchase_flag`、`redemption_flag` 和 `std_credit_flag`；私募选「是」时 `issue_type` 写「私募」，选「否」时留空，沿用现有非私募识别规则。

提交新增时，后端按主体代码单独查询一次 `ais_inv_analysis.v_inv_grade_result`，取 `ts` 最新记录的 `total_score`，写入占位主档的 `inner_issuer_rating`。无评分时写 `NULL`，仍可新增。

「是否担保＝是」时，在该选项旁显示担保人选择框，必须选定一个有效主体；改回「否」会清空已选担保人。后端按 `guarantorId` 查主体全称（缺少全称时用简称）和最新内评分，写入占位主档的 `guarantor`、`guarantor_id`、`inner_guarantor_rating`；无评分则评分留空。非担保债的三个字段留空。单笔与批量调库可从临时占位主档取得已录入担保人，转正后使用正式证券自身的担保关系。

### 3.2 更新为正式证券 `editTempSecurityCodeToUpdated`（`@Transactional`）

对齐老系统 `TempSecurityInfoTableAction#refreshTempSecurity`，**流程中 vs 已在池分叉处理**（逻辑不同）：

1. `validateUpdateReq`（仅 id + 正式证券代码必填）→ `queryOperableTempSecurityCode`（查询登记，必须 `temporary`）
2. 正式证券从主数据选券校验（`queryFormalSecurityByCode`，排除 temporary 占位）；正式码不能等于临时码。人工更新及 `bond_temp_code_replace` 均按临时登记的类型校验，临时 CRMW 只能转为正式 CRMW
   - **正式代码唯一关联**：人工更新与 `bond_temp_code_replace` 定时转正按所选正式代码精确判重。普通查询 `rrs_temp_security_code` 中除本登记外 `security_code` 相同且 `status=updated` 的记录；存在即报错，提示正式代码、已关联临时代码和登记 ID。只预填正式代码但尚未成功转正、取消或删除的登记不占用关联；已更新记录即使 `is_deleted=1` 也不释放关联。没有任何调库日志也执行此检查。关联写入与转换共用原事务，后续写入失败时一起回滚。不按名称或同券 ISIN 扩大这项判重范围；Wind 换码不套用此判断，已有重复映射不自动改写。
   - **转正前置判断**：人工更新与 `bond_temp_code_replace` 定时转正，在任何转换写入前检查所选正式代码及按相同 ISIN 和共用市场范围关联的全部市场代码，CRMW 凭证只检查所选正式代码。查询 `ip_adjust_log.security_code`；任一代码存在调整日志即报错，提示命中证券代码和调库记录 ID，不区分投资池、CRMW 凭证、调整方向、审批状态或软删除标志。临时代码本身的日志不作为正式代码历史判断依据。即使临时代码没有当前在池或在途业务，也执行该检查。`wind_code_sync` 换码不执行此判断。
   - **正式 CRMW 凭证在途检查**：人工和定时转正均按所选正式凭证查询 `ip_adjust_log.crmw_scode`。任一标的或投资池存在未删除的流程中（`00`）或驳回待修改（`11`）申请时，拒绝转正并提示正式凭证代码和调库记录 ID。临时凭证只有登记时也执行此检查。
   - 以下转换组件及其既有分支保持不变，仅在通过上述前置判断后执行；后续分支不能绕过正式代码已有调整日志的限制。
3. 临时字段只读（用库内原值）；正式名称、类型以主数据结果为准，市场经统一服务查询当前正式 Wind 代码的唯一映射；不覆盖正式主档的独立 `sec_id`
4. **统一转换入口**（`convertTempSecurityBusinessData`）按四阶段组织：①初始化替换及审计参数；②由 `TempSecurityCodeBusinessConverter.prepareOrdinaryPoolConversion` 和 `prepareCrmwConversion` 加载、校验普通池、CRMW 标的和凭证转换所需的数据，全部通过后更新转正登记 `status=updated`（影响行数必须为 1）；③由同组件的 `convertOrdinaryPoolBusinessData` 处理普通池当前在池状态和流程中申请；④由同组件的 `convertCrmwBusinessData` 迁移 CRMW 标的、保存标的转换快照，并更新临时凭证引用。各阶段共用外层事务，任一阶段失败时整次转正回滚。
   - 普通单券即使在 CRMW 池中，当前在池状态和未结束申请也走普通转正分支。目标为 CRMW 池且带凭证代码的申请按组合分支处理。
5. **各分支规则**：生成普通池计划时复用 `SecurityMarketService.queryRelatedMarketCodes`，正式代码的 ISIN → 共用市场范围内全部同券代码，去重、不递归、不按名称推断。同券关联市场与投资池投资市场共用 `MarketCode` 集合（`SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`），不另设白名单。先按 Wind `EXCHMARKET` 筛选主代码和关联代码，再查询本地主档；范围外代码不参与关联展示、关联校验和关联出入库，缺少主档不阻断，范围内缺少主档或市场仍报错。不按代码后缀或 `S_INFO_EXCHMARKET` 推断；目标池勾选的市场仍是逐券入池限制，不用于裁剪同券集合。证券池、ABS、CRMW、批量、Excel 及临时转正复用同一查询。临时占位不参与 Wind 同券查询。
   - **普通池在途调库日志**（`00/11`）：原位替换选中正式代码，其他市场生成「关联调整」日志及独立证券快照，沿用原审批状态、批次和已处理步骤，不独立发起流程、不提前落池。原临时代码快照保持原代码和业务内容，为各正式代码按其主档新增独立快照，ABS 在途主体按下文快照规则处理。正式代码组在信用债大库（`pool_type=credit_bond`，含各级库）存在独立在途申请时拒绝；其他池独立申请保持原样，不阻断或自动合并。原申请与转正后池状态冲突仍作为迁移数据异常拒绝。
   - **普通池已在池**（`ip_pool_status.audit_status=20`）：每个池
     1. 写「债券临时代码调出」`ip_adjust_log`（`adjust_mode=调出`，`audit_status=20`，系统操作人）
     2. 软删临时在池记录
     3. 若正式代码组**全部已在同池** → 不再入库；部分在池属于数据异常，整次拒绝，不自动补修
     4. 否则为全部正式代码写调入日志、池状态和快照；选中代码继承原调整类型，其他市场为「关联调整」，即时记录共用本次转换批次，调整人统一为系统（`0/系统`）。调整原因注明临时码、选中正式码和本条正式码，逐代码保存替换审计
   - **已在池且有在途调出**：当前状态先整组转正，原调出申请同时扩展为正式代码组，最终是否退出由原审批决定。多池分别整组处理，同次转正整体回滚或提交。
   - **互斥配套调出**：仅使用调入目标池自身配置的 `in_mutex`，不反向推断限制或互斥。正式组已在该互斥池时，逐市场补配套调出，选中代码为「互斥调整」，其他市场为「关联调整」。流程中调入的配套调出沿用原发起人、批次、状态和审批步骤，按各正式代码主档生成证券快照；审批前不改变原互斥池持仓，审批通过后随原批次一起落池。已在池转换的配套调出与本次转正共用即时批次、系统操作人和事务。原批次已有调出时不重复追加；新增调出仍检查调出限制，失败整次回滚。例如 T 申请调入五级库、正式组已在一级库，五级库配置一级库为调入互斥池，则转正后原审批包含整组调入五级库与整组调出一级库。
   - **业务校验仅三类**：①信用债大库及各级库的独立在途；②实际新增入池时逐码检查市场；③实际新增入池及原在途申请涉及的来源/限制/互斥关系，在途按补齐配套调出后的原批次核对最终池集合。`in_restrict` 为目标池有方向的硬限制，`in_mutex` 为配套调出规则，不直接作为转正失败原因。正式组已完整在池、只清理T时不重查入池市场及关系。不以容量、池启停、业务锁定、报告、评级选择或冻结期阻断身份迁移。
   - **转换数据保障**：主数据有效、目标池存在且为普通池、本次目标池与相关关系池的整组状态一致、原申请批次及方向有效、必要写入行数符合预期；事务回滚保留。无关池异常不阻断、不自动修补。无当前在池或在途业务时仅转正身份。
   - **CRMW 池**（`ip_pool_status_crmw`）：保留原凭证，标的按正式代码的 ISIN 扩展全部市场。同凭证下逐池处理上述六种情况：流程中主项原位换码并补关联项，保留原发起人、批次、审批状态和步骤；当前在池临时标的退出，正式组未在池则全部进入，已完整在池则只移除临时标的。其他凭证已有同一正式标的不影响本凭证入池，不能仅按证券代码和池去重。同凭证相关池部分在池、重复在池或目标池正式组存在独立流程中申请时报错；新增入池检查市场与池关系。证券快照写 `ip_adjust_security_snapshot_crmw`：保留原临时快照，按各正式标的主档新增快照，凭证字段取本笔业务。
   - **调整人**：人工与定时入口新生成的即时生效调出、调入及关联调入日志和池状态，统一使用 `adjuster_id=0 / adjuster_name=系统`；原流程中申请及同批扩展项保留原发起人，原已在池正式组与终态历史记录不改写。
   - **CRMW 凭证自身转正**按所选正式凭证单码处理。凭证作为单券时按普通池规则处理。作为组合凭证时，按凭证代码和类型定位旧记录，兼容市场为空的记录。在每个标的、每个池分别处理：
     1. 无当前持仓、无未结束申请时，只保存登记及替换映射。
     2. 仅有未结束申请时，原位更新凭证名称、代码、类型和市场，沿用原申请人、批次和审批，审批通过后再落池。
     3. 已在池时，临时凭证组合调出并使原持仓失效，正式凭证组合尚未在该池时同批调入，双方流水均记录为系统操作。正式组合已在该池时只调出临时组合，保留已有正式持仓。正式调入沿用原持仓标的快照，缺少快照时使用标的主档。
     4. 已在池且待调出时，先迁移持仓，再让原调出申请使用正式凭证继续审批。正式组合已有独立在途，或原调入申请与正式持仓冲突时，整次转正回滚。原终态日志和已有快照保留。
   - **投资池名称展示**：新生成调整原因中的「调入池」「互斥配套调出池」，以及流程冲突、市场、整组状态、来源与池关系等业务提示，均使用投资池名称，不展示池 ID。优先读取已有池配置、申请或持仓中的名称，不额外拼接层级全名；关系冲突涉及尚未加载的池时仅补查该池名称，历史日志不改写。
6. 临时占位 `rrs_securityinfo` 置 `security_status='D'`
7. 返回详情

> 正式证券主数据已存在时**不再 upsert**；历史已终态的调库日志（如 `20`）不改码，保留审计轨迹。

**转正快照取数规则**：正式代码组须未发生过调库，因此转正当次不查找其历史快照，而是按各正式主档生成基础信息快照。普通池和 CRMW、人工和债券临时代码定时转正一致；用途、观察事项、分析、评级、利率、日期等使用正式主档当前值，包含主档空值和零值，ABS 在途主体按下文处理。原临时快照不改码、不覆盖；在途主项沿用原日志 ID，新增正式快照，详情及审批按“日志 ID + 证券代码”准确读取。同一日志可保留旧、新代码版本，详情查询按日志 ID 和代码准确区分。

临时 ABS 转为正式 ABS 时，按状态区分处理：
- **在途转正**：原申请已保存的生效主体代码、名称、内评、外评及机构写入各正式 ABS 新快照的发行人五字段，同时保留普通权益人及自选权益人的回显名称；正式券主档的主体仍由后续审批通过流程写入。
- **已入池转正**：从原在池记录来源入库快照读取已确认主体，写入各正式 ABS 新入池快照的发行人五字段及普通/自选权益人回显名称，并同步将这五个发行人字段回写到各正式 ABS 券的 `rrs_securityinfo` 主档（普通池和 CRMW 组合均适用）。
- **Wind 代码变更（ABS）**：新代码主档已复制当前主体与最新评级时，换码入池新快照保留新主档的发行人及最新评级，并从原入池快照补齐普通/自选权益人回显名称；若换码时新主档尚无主体（如在途未确认），则与转正一致一并保留原快照主体五字段及权益人回显名称。

转正后新发起调库仍按现有规则读取主档并回填正式代码最新快照，用户后续填写可正常保存和再次带出；历史和审批读取该笔快照，不随其他申请的最新数据变化。无业务引用时仍仅转正身份，不额外生成快照。Wind 代码变更同样保留旧代码快照，按换码后的目标主档新增新代码快照，不复制旧快照业务值、不原位更新旧快照。此变更不自动迁移已经转正的存量数据。

**快照份数举例（当前实际入口）**：快照关联调库日志，每笔正式业务记录独立留痕，不是每个代码全局只保存一份。以下仅统计本次新增的正式代码快照，原临时快照均保留：

| 转正前业务 | 正式代码范围 | 新增正式快照 |
|---|---|---|
| 只有临时代码登记，无当前在池或在途申请 | B.IB | 0，直接从正式主档展示 |
| T 在一个普通池 | B.IB | 1，关联本次正式调入日志 |
| T 在一个普通池 | B.IB、B.SH | 2，各市场调入日志各一份 |
| T 在两个普通池 | B.IB | 2，各池调入日志各一份 |
| T 有一笔在途申请，尚未入池 | B.IB | 1，关联原申请日志并保留原临时快照 |

CRMW 按凭证、标的和日志分别留痕；重复扫描已完成事件不再新增。无业务时没有调库日志 ID，待正式代码首次提交调库后才生成该笔快照，此前读取正式主档。

**转换日志口径**：人工更新、`bond_temp_code_replace` 和 `wind_code_sync` 每次实际成功转换，均向 `rrs_temp_security_code_update_log` 固定写入一条旧新代码映射，`replace_table_name='rrs_temp_security_code'`、`replace_record_id` 为本次登记 ID。无在池、无在途业务时也记录该映射，不额外生成调库流水；有业务引用时继续逐条保存原有在途改码、池状态失效、正式调入及互斥配套、CRMW 凭证字段替换明细。映射和明细均校验 INSERT 影响行数为 1，写入失败与整次转换一起回滚。新增、取消发行、删除及 Wind 跳过/重复事件不新增转换日志。

### 3.3 取消发行 `editTempSecurityCodeToCancelled`（`@Transactional`）

`validateIdReq` → `queryOperableTempSecurityCode(id)`（必须 `temporary`）→ 将临时代码对应 `rrs_securityinfo` 的摘牌日 `delist_date` 和止息日期改为前一日（`yyyyMMdd`）并置 `security_status='D'` → 更新 `updateTime`/`status=CANCELLED`(`cancelled`)/`oprtSource=manual`/`updtTime` → 返回详情。不写正式证券字段。

### 3.4 删除 `deleteTempSecurityCode`（`@Transactional`）

按 ID 查询登记，仅允许删除 `is_deleted=0`、`status=temporary` 且未被 `ip_adjust_log`、`ip_pool_status`、`ip_pool_status_crmw` 引用的记录。同一事务内物理删除登记，以及 `rrs_securityinfo` 中同一 `wind_code` 且 `security_source=temporary` 的占位主档。删除后返回 `null`，该代码可以重新录入。

---

## 4. 接口清单

前缀 `/api/v1/tempSecurityCode`，统一 `@PostMapping`、`@RequestBody`、返回 `ApiResponse<T>`。

| 路径 | 请求体字段 | 返回类型 | 用途 |
|---|---|---|---|
| `queryTempSecurityCodePage` | `tempSecurityCode?, tempSecurityFullName?, tempSecurityShortName?, statusList?, oprtSourceList?, pageIndex, pageSize` | `ApiResponse<PageResult<TempSecurityCodeDto>>` | 分页查询临时代码列表；前端默认传 `oprtSourceList=['manual']` |
| `queryTempSecurityCodeOptions` | `companyKeyword?`（远程搜索）/`tempCompanyCode?`（精确回显） | `ApiResponse<TempSecurityCodeDto.OptionBundle>` | 查下拉：发行主体（wind_compintroduction 最多 50 条）+ 证券类型 |
| `queryIssuerOptionList` | `companyCode?, companyFullName?, registerNumber?` | `ApiResponse<List<IssuerOption>>` | 查询发行主体弹窗选项，最多 100 条 |
| `addTempSecurityCode` | `tempSecurityFullName, tempSecurityShortName, tempSecurityCode, tempSecurityMarket, tempSecurityType, tempMitigationCode?, tempCompanyCode, tempIssueDate, tempMaturityDate, guarantFlag?, guarantorId?, yxFlag?, cjFlag?, privateFlag?, inrightFlag?, repurchaseFlag?, redemptionFlag?, stdCreditFlag?` | `ApiResponse<TempSecurityCodeDto>` | 新增临时代码（status=temporary）；`guarantFlag=1` 时 `guarantorId` 必填 |
| `editTempSecurityCodeToUpdated` | `id, tempSecurityFullName, tempSecurityShortName, tempSecurityCode, tempSecurityMarket, tempSecurityType, tempMitigationCode?, tempCompanyCode, tempIssueDate, tempMaturityDate, securityName, securityCode, securityMarket, securityType` | `ApiResponse<TempSecurityCodeDto>` | 更新为正式证券（status=updated，同步 upsert rrs_securityinfo） |
| `editTempSecurityCodeToCancelled` | `id` | `ApiResponse<TempSecurityCodeDto>` | 取消发行（status=cancelled） |
| `deleteTempSecurityCode` | `id` | `ApiResponse<TempSecurityCodeDto>`（实返 null） | 物理删除临时登记及对应的临时占位主档 |

> `TempSecurityCodeReq extends PageRequest`，含 `id, tempSecurityFullName, tempSecurityShortName, tempSecurityCode, statusList, oprtSourceList, tempSecurityMarket, tempSecurityType, tempMitigationCode, tempCompanyCode, companyKeyword, tempIssueDate(yyyy-MM-dd), tempMaturityDate(yyyy-MM-dd), securityName, securityCode, securityMarket, securityType, operatorId`。`operatorId` **后端未使用**（无审计表），前端不传。`TempSecurityCodeDto` 含主表全字段（含 `oprtSource`）+ `tempSecurityTypeName`/`securityTypeName`（JOIN dict 得来）+ 静态内部类 `CompanyOption`/`SecurityTypeOption`/`OptionBundle`。

---

## 5. 关键数据库表

建表脚本 `sql/rrs_temp_security_code_schema.sql`，演示数据 `sql/rrs_temp_security_code_demo_data.sql`。本模块通过替换日志表记录临时代码转正式时影响的业务记录。

| 表 | 用途 | 关键字段/枚举 |
|---|---|---|
| `rrs_temp_security_code`（主表） | 临时代码 | `id, sec_id VARCHAR(100) DEFAULT NULL, temp_security_full_name, temp_security_short_name, temp_security_code, temp_security_market, temp_security_type, temp_mitigation_code, temp_company_code, temp_company_name_snapshot, temp_abs_issuer_code, temp_abs_issuer, temp_rights_holder_code, temp_rights_holder, temp_issue_date DATE, temp_maturity_date DATE, guarant_flag, guarantor_id, guarantor, yx_flag, cj_flag, private_flag, inright_flag, repurchase_flag, redemption_flag, std_credit_flag, security_name, security_code, security_market, security_type, update_time, status, is_deleted, oprt_source, memo, crte_time, updt_time`；`oprt_source`：manual=人工 / job=定时任务 / other=其他（仅记最近一次）；仅主键，无二级索引 |
| `rrs_temp_security_code_update_log`（日志表） | 替换日志 | 记录临时代码、正式代码、被替换表名、被替换记录 ID、替换状态、替换时间 |
| `dict_security_type`（只读+校验） | 证券类型字典 | `security_type, security_type_name, category_type(bond/stock/fund/company), category_type_name, sort_order, is_deleted`；`querySecurityTypeList` 过滤 `category_type != 'company'`，`querySecurityTypeCount` 校验类型存在 |
| `ais_inv_ods.wind_compintroduction`（跨库只读） | 发行主体 | `COMP_ID, COMP_NAME, COMP_SNAME, REGISTERNUMBER`；`queryIssuerOptionList` 最多取 100 条，`queryCompanyOptionList` 最多取 50 条，`queryCompanyByCode` 按主体代码取单条 |
| `ais_inv_analysis.t_inv_company`（跨库只读，兜底） | 特殊境外债发行主体兜底 | `wind_code, full_name, short_names`；仅在未传统一社会信用代码且公司简介命中不足 100 条时由 `queryFallbackIssuerOptionList` 补查去重；新增校验时公司简介未命中则回退 `queryFallbackCompanyByCode` |
| `rrs_securityinfo`（upsert 写入） | 证券基础信息库 | key=`wind_code`；`security_source` 区分来源：`official=原始数据（可能含临时代码） / temporary=临时代码占位证券 / temp_converted=临时代码转正式证券`；`addSecurityInfo` 按 `wind_code = securityCode` 写入：`full_name`/`short_name=securityName`、`market=securityMarket`（取表单临时市场，与 `temp_security_market` 一致）、`security_type`、`issuer=tempCompanyNameSnapshot`、`issuer_code=tempCompanyCode`、`firstissue_date`/`maturity_date` 将表单发行/到期日格式化为 `yyyyMMdd`（起息/止息/`date_exists` 未知不写）、**`security_status='L'`（上市中；上市状态枚举 `SecurityStatus`：`L`/`N`/`D`/`U`，来源无状态可用 `U`，状态为 NULL 也按未到期处理）**、`create_time`/`ts=updateTime`；正式证券已存在时不覆盖 `security_source` |

---

### 证券 ID（供外部使用）

- 新增时额外写入 `sec_id = "TEMP_" + tempSecurityCode`；输入 `001.IB` 时，两表证券 ID 均为 `TEMP_001.IB`，临时代码本身仍为 `001.IB`。
- 该字段仅供外部使用，当前项目不展示、不作为接口入参或出参，也不参与查询筛选、业务判断或专门校验。原有代码处理及校验规则保持不变。
- 人工及定时转正、取消发行保留原有证券 ID。页面删除会移除临时登记及其占位主档。Demo 在原始 INSERT 中补齐，不执行存量迁移或自动补数。

## 6. 状态流转

证券临时代码状态（`rrs_temp_security_code.status`）：
- `TempStatus.TEMPORARY("temporary")` — 新增默认
- `TempStatus.UPDATED("updated")` — 更新为正式证券
- `TempStatus.CANCELLED("cancelled")` — 取消发行

操作来源枚举（`oprt_source`，注释「manual=人工 / job=定时任务 / other=其他」）：
- `TempOprtSource.MANUAL("manual")` / `JOB("job")` / `OTHER("other")`

市场枚举 `MarketCode`：`SSE`=上海证券交易所 / `SZSE`=深圳证券交易所 / `NIB`=银行间市场 / `BSE`=北京证券交易所 / `COMPANY`=主体 / `OTC`=场外市场 / `HKEX`=香港交易所 / `QDII`=其他QDII市场 / `JWCW`=JWCW市场 / `UNKNOWN`=未知 / `OTHER`=其他（前端 `marketOptions` 与 `docs/dict.js` 同此 11 项）。

```
新增 → temporary ─┬─ 转正 → updated
                   ├─ 取消发行 → cancelled
                   └─ 删除 → 物理移除登记及临时占位主档
```

**关键守卫**：
- `queryOperableTempSecurityCode(id)`：先 `queryExistingTempSecurityCode`（`is_deleted=0` 存在），再判 `!TempStatus.TEMPORARY.getCode().equals(bo.getStatus())` → 抛「只有临时状态可以执行该操作，id=..., status=...」。**更新、取消发行均要求 `temporary` 状态**。
- `deleteTempSecurityCode` 只接受未删除的 `temporary` 登记，并检查核心调库引用。
- `updated` 和 `cancelled` 的记录作为历史登记保留。
- 前端按钮可见性：`canOperate(row) = row.status === 'temporary'`（显示「更新」「取消发行」）；`canDelete(row) = row.status === 'temporary'`（显示「删除」）。
- 前端状态 tag 配色 `statusTagType`：`temporary→info`、`updated→success`、`cancelled→warning`；`statusOptions` 中文：临时/已更新/已取消。

---

## 7. 关键校验/业务规则

- **新增校验** `validateAddReq`：
  - `tempSecurityCode`/`tempSecurityMarket`/`tempSecurityType`/`tempCompanyCode`/`tempMaturityDate` 必填（`tempSecurityFullName`/`tempSecurityShortName`/`tempIssueDate` 为非必填，填写发行日期时要求到期日期晚于发行日期）
  - `tempCompanyCode` 非空（「发行主体不能为空」）
  - `tempIssueDate`/`tempMaturityDate` 必填，`tempMaturityDate` 格式为 `yyyy-MM-dd`，且 `tempMaturityDate.after(tempIssueDate)`（「到期日期必须晚于发行日期」）
  - `validateMarket(tempSecurityMarket)`：使用 `MarketCode.isValid` 校验上述 11 项市场编码，否则「临时证券市场不合法，market=...」
  - `validateSecurityType`：`querySecurityTypeCount > 0`，否则「证券类型不存在或已删除，securityType=...」
  - 唯一性：`queryTempSecurityCodeCount(tempSecurityCode, null) > 0` → 「临时证券代码已存在，tempSecurityCode=...」（查 `is_deleted=0`）
- **更新校验** `validateUpdateReq`：同新增全部临时字段校验 + `validateIdReq`（id 必填）+ 唯一性排除自身 `queryTempSecurityCodeCount(tempSecurityCode, id)` + 正式证券字段 `securityName`/`securityCode`/`securityMarket`/`securityType` 必填 + `validateMarket(securityMarket)` + `validateSecurityType(securityType)`。
- **取消发行/删除校验**：`validateIdReq`（id 必填）；取消发行和删除均要求 `temporary` 状态，删除还检查核心调库引用。
- **主体快照** `resolveCompanyName`：`fullName` 优先，其次 `shortName`，两者皆空抛「发行主体缺少名称，companyId=...」。
- **`rrs_securityinfo` 占位写入**：以 `securityCode` 为 `wind_code` 主键判定。市场同时写入临时代码表 `temp_security_market` 和证券表 `market`，两处均取表单选择的市场编码，`sec_id` 与登记表一致，为 `TEMP_` + 临时代码；临时代码不写 ODS，也不参与 Wind ISIN 同券关联。`issuer` 取 `tempCompanyNameSnapshot`，`issuer_code` 取 `tempCompanyCode`。表单发行/到期以 `yyyyMMdd` 写入 `firstissue_date`/`maturity_date`；起息、止息、`date_exists` 未知不写。**`security_status` 固定 `'L'`**（上市中；枚举见 `SecurityStatus`；不写则为 NULL，证券池调整 `!= 'D'` 查不到；外部无状态数据应落 `'U'`）。`create_time`/`ts` 取新增时间。转正时正式主数据已存在则不再覆盖。
- **事务**：`addTempSecurityCode`/`editTempSecurityCodeToUpdated`/`editTempSecurityCodeToCancelled`/`deleteTempSecurityCode` 均 `@Transactional(rollbackFor = Exception.class)`。
- **前端校验** `addRules`/`updateRules`：与后端必填项对齐（`required:true`）；日期 `value-format="yyyy-MM-dd"`；`openUpdateDialog` 只读回显临时证券全称、简称等字段，正式证券字段默认留空待远程选券。

**值得注意的不一致/风险点**：
1. **历史软删兼容**：列表和详情过滤 `is_deleted=1` 的旧登记。
2. **删除返回 null**：`deleteTempSecurityCode` 服务方法 `return null`，故 `ApiResponse.success(null)`，前端 `loadList()` 刷新即可。
3. **无审计表**：与投资池模块的 `_evt` 审计表不同，`operatorId` 字段定义但全程未用。
4. **跨库读主体**：弹窗查询和新增主体校验优先读取 `ais_inv_ods.wind_compintroduction`，未传信用代码且弹窗不足 100 条（或按编码核验未命中）时回退读取 `ais_inv_analysis.t_inv_company`，依赖两个跨库的访问权限与 schema 稳定。
5. **正式代码重复关联**：转正入口在转换前检查已成功关联登记，同一正式代码只允许关联一个临时代码；没有调库流水时同样拦截。正式主档保持原有资料，已有重复数据不自动清理。
6. **更新时主体变更才重查**：仅 `tempCompanyCode` 变化时重查主体并刷新快照，未变更时保留旧 `tempCompanyNameSnapshot`（即使主体名已被改名）。

---

## 8. 验收标准

- 新增临时代码初始 `temporary`，临时证券代码在未删除记录中唯一。
- 发行主体弹窗按主体代码、主体全称、社会统一信用代码筛选，最多列出 100 条且序号紧跟单选列；仅确认选择时回填主体，重置清空查询条件。
- 更新为正式证券要求 `temporary` 状态，成功后 `updated` 且 `rrs_securityinfo` 同步 upsert（按 `wind_code` 判重）。
- 取消发行要求 `temporary` 状态，成功后 `cancelled`，不修改证券字段。
- 删除仅适用于无核心调库引用的 `temporary` 记录，物理删除登记及临时占位主档，返回 null。
- 必填校验、市场白名单、证券类型存在性、到期晚于发行日期校验生效。
- 列表过滤历史软删登记，删除按钮仅在 `temporary` 状态显示。

## 9. 关键源码索引

- 前端：`znty-rrs-ui/temp_security_code.html`、`css/temp_security_code.css`、`js/api.js`
- Controller：`controller/TempSecurityCodeController.java`
- Service：`service/TempSecurityCodeService.java`（`queryTempSecurityCodePage`、`queryTempSecurityCodeOptions`、`addTempSecurityCode`、`editTempSecurityCodeToUpdated`、`editTempSecurityCodeToCancelled`、`deleteTempSecurityCode`、`validateAddReq`/`validateUpdateReq`/`validateIdReq`/`validateRequired`/`validateMarket`/`validateSecurityType`、`queryOperableTempSecurityCode`/`queryExistingTempSecurityCode`、`upsertSecurityInfo`、`resolveCompanyName`、`queryTempSecurityCodeDetail`）
- Mapper：`mapper/TempSecurityCodeMapper.java` / `resources/mapper/TempSecurityCodeMapper.xml`
- 实体：`entity/tempsecuritycode/TempSecurityCodeDto.java`（含 `CompanyOption`/`SecurityTypeOption`/`OptionBundle`）、`entity/tempsecuritycode/TempSecurityCodeReq.java`；`entity/bo/TempSecurityCodeBo.java`
- 枚举：`common/enums/TempStatus.java`、`common/enums/TempOprtSource.java`、`common/enums/MarketCode.java`
- SQL：`sql/rrs_temp_security_code_schema.sql`、`sql/rrs_temp_security_code_demo_data.sql`；关联 `sql/rrs_external_import_schema.sql`（`rrs_securityinfo` upsert）、`sql/rrs_dict_schema.sql`（`dict_security_type`）

## 证券代码转换组件参数

独立 `SecurityCodeConversionService` 仍未接入人工转正流程，保持 `Propagation.MANDATORY` 事务边界。调用前必须先准备正式证券主档，同时保留临时主档；组件只迁移业务引用，不负责创建、覆盖或合并主档。独立组件的在途证券及 CRMW 凭证改码均保留旧快照，按最终日志中的实际证券主档新增快照；同一日志的证券和凭证同时变更只新增一份。正式调入只取正式主档，临时调出可复制旧快照留痕但不修改原行；运行态复核排除保留的历史快照。请求参数约定：请求移除五个旧市场代码参数，新增必填 `tempSecurityMarket` 明确提供临时市场。临时转正按正式主档新增证券快照并保留临时快照；Wind 换码同样保留原快照，并按目标主档新增新代码快照。两类快照均不保存市场代码列。


## Wind 事件复用转换

Wind 换回之前的代码时，只允许重建 `security_source=temporary`、`security_status=D` 的目标主档。在同一事务内按唯一 `wind_code` 删除符合条件的失效目标行、释放当前行的正式 SEC_ID，再插入目标主档并带回原创建时间。普通定时转正留下的失效临时主档也适用。相同临时代码换出多次时，每次成功登记分别保留。读取失效临时主档的市场时，优先取与其临时 SEC_ID 匹配的最近成功登记。

`wind_code_sync` 从页面扩展参数读取 scanDays（省略默认 1 天），由 SQL 按数据库时间过滤对应天数，按 SEC_ID 先取最新 CHANGE_DATE，同日取最新 OPDATE，按主档当前代码拆分保存失效临时代码主档和最新代码主档，并使用本模块单码转换入口；具体四类分支与事务见需求 29 的“Wind代码变更同步”。official 保持来源并补任务登记；temporary 复用原登记、旧主档保留为失效临时代码、新主档来源转为 temp_converted；temp_converted 新增本次登记保留历史并拆分旧主档；无主档特别提示后跳过。任务会补登记和新代码主档，将正式 SEC_ID 转交新码，旧主档改用临时 SEC_ID；登记备注保留原内容并保存完成事件标记。人工转正和债券临时代码任务继续使用原 ISIN 整组方式，不受单码模式影响。后续换码按正式 SEC_ID 查询持有该 ID 的当前主档。源表 A→B、B→C 而主档仍为 A 时，实际仅执行 A→C；原记录旧码 B 不存在也不跳过。主档已是最新代码时不生成转换和调库记录，标记仍使用源记录旧新码，保证重复扫描结果稳定。
