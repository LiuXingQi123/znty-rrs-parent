# 证券池调库申请（调入 / 调出）需求说明

> 前端页面：`security_pool_adjust.html`（列表 + 详情两视图）
> 后端前缀：`/api/v1/securityPoolAdjust`
> 角色定位：研究员 / 业务人员检索证券 → 查看池状态 → 在权限范围内发起调入或调出申请，提交前完成关系、权限与风控校验。

### 排除逻辑两维度（勿混用）

| 维度 | 字段 | 用在 | 本模块口径 |
|## 同券跨市场整组校验

同券关联市场与投资池投资市场共用 `MarketCode` 集合（`SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`），不另设白名单。先按 Wind `EXCHMARKET` 筛选主代码和关联代码，再查询本地主档；范围外代码不参与关联展示、关联校验和关联出入库，缺少主档不阻断，范围内缺少主档或市场仍报错。不按代码后缀或 `S_INFO_EXCHMARKET` 推断；目标池勾选的市场仍是逐券入池限制，不用于裁剪同券集合。证券池、ABS、CRMW、批量、Excel 及临时转正复用同一查询。

同一 ISIN 的债券按各市场实际代码读取证券主档状态及在池情况。调入和调出结果均保留主券及每个关联市场的独立记录。证券状态为 `D`（债券视为到期）或调出时已不在目标池的关联码保留在结果中，仅该行标记为不可调整并展示原因。其余有效码继续按组校验。有效码中任一项命中在途等阻断规则时，按 `adjustGroupKey` 拦截整个可提交组。明确选中的主券到期时，仍展示各市场结果，本组不可提交。其他独立调库组不受影响。

“放开规则”由主券传递给所有关联券，仅跳过既有主体债入库矩阵规则；在途流程、市场、品种、到期、容量及其他硬限制仍按每个实际代码校验。提交时通过 `releaseRules` 落库到 `ip_adjust_log.release_rules_flag`（`1=是 / 0=否`，未涉及该开关的链路为 `NULL`），便于后续排查。

人工单笔调入由后端按当前同券关系重新核对各目标池应提交的代码。普通批量和 Excel 复用本次校验结果中的实际代码集合。普通调库提交及终审逐码复核调入，实际提交的代码到期时要求重新校验整组。Excel 提交及终审沿用到期作为调整提示的口径。逐券活动流程检查继续执行。

------|------|------|------------|
| **证券类型** | `security_type` | 候选证券/主体/凭证列表 | 主列表限定债券大类，包含 CRMW；批量候选保留 CRMW，排除主体 |
| **投资池类型** | `pool_type` | 可选投资池、链路隔离、禁止/观察/信用债规则 | 选池：入/出方向均排除 CRMW 池（`pool_type='crmw'`），禁投/观察等按现有规则处理；硬逻辑仍认 forbidden/observe/credit_bond |


## 列表查询字段

- 证券代码、主体编码 `issuerCode` 按前缀匹配，证券全称 `securityFullName` 按包含匹配；留空不限制，与既有条件按 AND 组合
- 列表展示主体编码 `issuerCode`、证券全称 `fullName`，已有证券全称列直接保留；值为空时留白
- 原“发行人”“发行主体全称”查询条件及对应列表列统一显示为“主体全称”，继续使用 `issuer` 字段及原有匹配规则
- 新增条件支持回车查询，查询回到第一页，重置时清空；证券基础信息等非查询、非列表区域保持原样

“是否特征”追加“是否标准信用债”（`bondYesFlags` 选项 `stdCredit`），勾选仅筛选证券主档 `std_credit_flag=1`，与其他特征按 AND 组合；不勾选时不限制该字段。对应列表追加 `stdCreditFlag` 列：1=是，其他值（含 NULL）按现有是否类标识显示否，接口保留原始数值，沿用是=`success`、否=`info` 的 Tag。仅使用上游维护的原始标志，不按其他特征或 `std_clause_flag` 推断；CRMW 按标的证券筛选及展示。

---

## 1. 页面概览

单 Vue 实例（`el: '#security_pool_adjust'`），通过 `currentPage` 在两个视图间切换：

- **列表页**（`currentPage === 'list'`）：Topbar + 搜索面板 + 数据表格卡片（含分页）。
- **详情/调库操作页**（`currentPage === 'detail'`）：返回按钮 + 证券基本信息 + 当前所在池 + 调库操作卡（步骤 1 选池 / 步骤 2 校验确认）+ 流程选择弹窗 + 信评报告选择弹窗。

详情页内部再通过 `adjustStep`（1=选池，2=校验确认）控制步骤切换。

**初始化**（`created`）：调用 `loadSecurityTypeOptions()` 加载证券类型下拉，再调用 `applyUrlSecurityOrList()`：URL 带 `securityCode` 时写入筛选并进入该券详情（事宜「去调库」、查询/历史点代码等入口）；无参数则 `loadList()` 只加载列表。

**apiPost 封装**：页面内置方法，返回 `{ success, data, message }`，`!json.success` 弹错并抛异常；附件下载接口返回 Base64 字符串后由前端还原为 Blob。

---

## 2. 筛选与查询逻辑

### 2.1 列表页筛选项（`searchForm`）

| 控件 | 绑定字段 | 说明 |
|---|---|---|
| 文本输入 | `securityCode` | 证券代码，回车查询 |
| 文本输入 | `securityShortName` | 证券简称，回车查询 |
| 文本输入 | `securityFullName` | 证券全称，回车查询 |
| 文本输入 | `issuerCode` | 主体编码，回车查询 |
| 下拉 | `securityType` | 证券类型，精确匹配；选项来自 `querySecurityTypeList` |
| 文本输入 | `issuer` | 主体全称，回车查询 |
| 多选 | `bondYesFlags` | 是否特征，含标准信用债；勾选即筛「是」，多选 AND |

- **查询** `handleSearch()`：重置 `pageIndex=1` 后调 `loadList()`。
- **重置** `handleReset()`：清空文本/类型字段及特征多选、`pageIndex=1`、`loadList()`。
- **初始化**（`created`）：`loadSecurityTypeOptions()` + `applyUrlSecurityOrList()`（有 `securityCode` 进详情，否则 `loadList()`）。

### 2.2 loadList → 接口

- 路径：`POST /api/v1/securityPoolAdjust/querySecurityPage`
- 请求体：`{ securityCode, securityShortName, securityFullName, issuerCode, securityType, issuer, bondYesFlags, pageIndex, pageSize }`
- 后端：`SecurityPoolAdjustService.querySecurityPage`，`PageHelper.startPage` 分页，SQL 限定 **`dict_security_type.category_type=bond`（债券大类，包含 CRMW 凭证）**，主体、股票、基金由大类过滤，固定排除主档状态为 `D` 的证券。`L` 上市中、`N` 待上市、`U` 未知均可进入候选；按 `wind_code` 前缀匹配，按 `short_name` / `issuer` 包含匹配，`securityType` 精确匹配 `si.security_type`（列表无固定 ORDER BY），INNER JOIN `dict_security_type` 取 `security_type_name`。可选 `bondYesFlags` 多选（`guarant`/`inright`/`repurchase`/`redemption`/`yx`/`private`/`abs`/`cj`/`stdCredit`）：勾选即筛对应「是」，多选 AND；`private` 为 `private_flag=1`，`repurchase` 为 `repurchase_flag=1`，`redemption` 为 `redemption_flag=1`，`abs` 为 `abs_flag=1`。CRMW 凭证可作为人工单券候选，禁投池旗下债券统计与联动也包含 CRMW。
- 返回：`PageResult<SecurityInfoDto>`，前端取 `data.records` 与 `data.total`。
- 参数传递：`SecurityPoolAdjustService.querySecurityPage` 将完整 `SecurityPoolAdjustReq` 传给 Mapper，证券全称和主体编码与其他筛选条件一起绑定，避免拆分参数时遗漏

### 2.2.1 证券类型下拉 `querySecurityTypeList`

- 路径：`POST /api/v1/securityPoolAdjust/querySecurityTypeList`
- 请求体：`{}`
- 返回：`List<SecurityTypeOptionDto>`（`{securityType, securityTypeName}`）
- 后端 SQL：与列表同口径，`INNER JOIN dict_security_type` 限定有效字典 `category_type='bond'`，`SELECT DISTINCT si.security_type, dst.security_type_name`，包含 CRMW 凭证，排除退市 `D`，按 `dst.sort_order ASC, si.security_type ASC` 排序；`U` 未知可出现在下拉候选来源证券中

### 2.3 表格列（列表页）

| 列 | prop | 渲染 |
|---|---|---|
| 序号 | — | `(pageIndex-1)*pageSize + $index + 1` |
| 证券代码 | `windCode` | 可点击 `desc-link` → `handleAdjust(row)`；空值空白 |
| 证券简称 | `shortName` | 可点击 |
| 证券全称 | `fullName` | tooltip |
| 主体编码 | `issuerCode` | tooltip |
| 主体全称 | `issuer` | tooltip |
| 证券类型 | `securityTypeName` | `el-tag type=info`，空值空白（后端 JOIN 出 name，前端不做 code→name） |
| 发行总额(亿) | `issueAmountplan` | 等宽字体，非空才显示 |
| 当期利率(%) | `couponRate` | 等宽字体 + 琥珀色 |
| 起息日期 | `carryDate` | 居中 |
| 到期日 | `maturityDate` | 居中 |
| 证券期限 | `dateExistsStr` | 库字段 `date_exists_str`（VARCHAR(20)，展示串如「3年6天」「3年6个月3天」）；列表与证券基本信息区只读展示。凡需换算成“年”的判断均解析此字段，兼容「月/个月」「天/日」写法：年原值保留、月÷12、日÷365，不再用 `date_exists` 总天数÷365。普通债及含权债赎回侧均用 `date_exists_str`；含权债回售侧使用已经是年单位的 `date_inright_exists` / `date_repurchase_exists`，两侧都有时取更短；`date_call_exists` 仅展示/落库、不参与匹配。**期限无法解析时默认最长档（>5 / `GT_5`）继续走矩阵，不跳过**；简易流程中明确要求期限≤1年或≤5年的场景，无法解析则不满足。原「剩余期限(天)」`dateExists`/`date_exists` 仍保留在数据及快照中，基本信息区以 `v-if=false` 隐藏，不再参与简易流程期限比较。 |
| 证券评级 | `ratingBond` | `el-tag type=success`，有值才显示 |
| 主体评级 | `ratingBondissuer` | 空值空白 |
| 主体内评分 | `innerIssuerRating` | `el-tag`，空值空白 |
| 是否担保 | `guarantFlag` | 前端判定：`===1` 为是；`el-tag` 展示「是/否」 |
| 是否含权 | `inrightFlag` | 前端判定：`===1` 为是；`el-tag` 展示「是/否」 |
| 是否永续 | `yxFlag` | 前端判定：`===1` 为是；`el-tag` 展示「是/否」 |
| 是否私募 | `issueType` / `innerClass` | 前端对齐 `CreditBondSpecialInboundRule.isPrivateBond`：发行方式或内部分类含「私募」为是 |
| 是否ABS | `absFlag` | 前端对齐 `isAbs`：仅按 `absFlag=1` 判定 |
| 是否次级 | `cjFlag` | 前端判定：`===1` 为是；`el-tag` 展示「是/否」 |
| 是否标准信用债 | `stdCreditFlag` | 1=是，其他值（含 NULL）为否；是/否 Tag |
| 操作 | — | 「调库」按钮 → `handleAdjust(row)` |

> 是否类字段由前端统一判定并展示「是/否」Tag（是=`success`，否=`info`），后端仍返回原始 flag / 文案，不做中文映射。仅主列表展示，详情页「证券基本信息」不增加这些字段。

### 2.4 分页

`pagination: { pageIndex:1, pageSize:10, total:0 }`，`page-sizes=[10,20,50,100]`，layout `total, sizes, prev, pager, next, jumper`。翻页/切条数均调 `loadList()`。

### 2.5 进入详情页 `handleAdjust(row)`

- 从 URL 读取可选参数 `targetPoolId`、`adjustLogId`/`adjust_log_id`、`adjustBatchNo`/`adjust_batch_no`（支持从其他入口带参跳入）。
- `currentPage = 'detail'`，调用 `loadDetailData(row.windCode || row.securityCode)`。

### 2.6 详情页初始化（并发加载）

仅含权债（`inrightFlag=1`）展示只读的下一个行权日（`dateNext`），证券期限提示同样按含权标志展示。

可转债、可交换公司债券和可分离转债存债在转股价与转股溢价率之间显示“转换价值(元)”（`convertValue`）。手工填写，可留空，零值保留。主档和普通、CRMW 快照均使用 `convert_value DECIMAL(10,4)`。单笔手工申请提交时保存快照，驳回待修改可重新填写或清空，审批通过或直通生效后才回写 `rrs_securityinfo`。证券池批量和 Excel 调库仅为 ABS 债和担保债生成快照，不回写转换价值。

人工新增的临时担保债没有对应 Wind 担保关系时，从临时占位主档补入已录入的担保人候选并按主体代码查询最新评级。同一证券、主体、担保人类型已存在 Wind 关系时只返回一条。

新发起调库时，页面以 `newAdjustment: true` 查询证券基本信息。普通字段（含正式证券的「证券期限」）直接取 `rrs_securityinfo`，证券分析沿用同发行人近 180 天最新已审批通过的调入记录回填。担保人、ABS 权益人和所选主体评级沿用现有查询及回填。

新发起调库时，列表与详情页均直接读取主档 `rrs_securityinfo.date_exists_str`（主档为空时留白，不做实时兜底计算）；临时代码的 `date_exists_str` 在临时代码新增/修改到期日时按北京时间当天与到期日计算落库，取消发行时清空，后续由外部定时任务刷新。准入校验和提交生成的快照均直接采用主档 `date_exists_str`，负数期限的准入判断仍按原规则处理。历史详情和审核的期限取值见 [11](11-security-pool-adjust-detail.md)。

`loadDetailData(securityCode)` 先调用 `querySecurityDetail` 取得证券基本信息，再调用调库专用相关主体接口；仅 ABS 首次申请默认使用首个权益人。担保债回显已保存且仍在候选中的担保人，否则默认选择首个候选。随后并发加载池列表、池状态和调库记录：

| 接口 | 请求体 | 用途 |
|---|---|---|
| `queryRelatedRatingCompanyList` | `{ securityCode }` | 担保债的担保人下拉和 ABS 的权益人下拉统一查询当前证券 `115004000/115203000/115200000/115201000` 四类关系主体；主体内评左关联，无内评主体仍返回，内评字段为空；同一主体兼多类关系时按类型分别返回（例如既是原始权益人又是差额支付承诺人则占两行），仅对同证券、同主体、同类型去重；四类依次映射排序号 `1/2/3/4` 升序，同类型按内评时间倒序 |
| `querySelfSelectedRightsHolderList` | `{ companyCode, companyName }` | ABS 自选权益人列表（不分页，最多返回 100 条）；采用两段式查询：先单表查 `ais_inv_ods.wind_compintroduction`（直接读 `COMP_ID` 与 `COMP_NAME`，编码按前缀、`COMP_NAME` 按包含匹配，`LIMIT 100`；上游保证 `COMP_ID` 与 `COMP_NAME` 不为 `NULL` 或空字符串，`COMP_SNAME` 允许 `NULL` 但不使用空字符串），再按命中编码批量补全 `ais_inv_analysis.v_inv_grade_result` 最新主体内评和 `ais_inv_ods.wind_cbondissuerrating` 最新认可外评（名称沿用内评 `windname` 优先、回退 `COMP_NAME`） |
| `queryAdjustPoolList` | `{ securityCode, adjustDirection:'in', currentUserId, releaseRules, guarantorCode, rightsHolderCode, selfSelectedRightsHolderCode }` | 可调入池 |
| `queryAdjustPoolList` | `{ securityCode, adjustDirection:'out', currentUserId }` | 可调出池 |
| `querySecurityPoolStatus` | `{ securityCode }` | 当前所在池 + 主体所在池 |
| `queryAdjustLogList` | `{ securityCode, adjustBatchNo }` | 历史调库记录（不传批次仅返回未终结流程：`audit_status NOT IN ('-1','20','21','99')`） |

仅 ABS 展示权益人和自选权益人，同时基本信息区将原「发行人名称」（绑定 `issuer`，即权益人名称）标签展示为「权益人名称」，并新增只读「发行人名称」（绑定 `abs_issuer`，展示实际计划管理人/信托/SPV）；基本信息区外评与内评标签按当前生效主体动态展示（非 ABS 及 ABS 未选权益人时展示「发行人评级 / 发行人内评分」，ABS 选普通权益人时展示「权益人评级 / 权益人内评分」，选自选权益人时展示「自选权益人评级 / 自选权益人内评分」）；财报区标题动态展示具体主体名称，即「{主体/权益人/发行人名称}最近三年及一期财务数据」（无主体时显示「最近三年及一期财务数据」）。ABS 有效在库已绑定或在途已选时锁定同一权益人；全部出库且无在途时解锁，再次新建调库默认预选主档保留的上次权益人（允许自由改选），首次申请按首个权益人候选初始化。仅担保债展示担保人和担保人主体内评分。可编辑时从该券关系主体候选中选择一名担保人，内评分随选择更新。ABS 担保债分别选择担保人与权益人。担保人优先回显已保存且仍有效的选择，否则默认选中首项，可手动改选。ABS 担保债同时展示两组字段，权益人内评展示在「主体内评分」。ABS 自选优先于普通权益人，清除后回到普通权益人。未绑定的 ABS 即使没有候选也可继续调整。选择变化后刷新可调入池并清空原调入选择。未绑定时允许清空两项，普通调出和非矩阵库调入不因空选受阻。正式和临时 ABS 空选均不使用默认内评，信用债一至五级库按无内评处理，保留放开规则。

随后：
1. 用 `securityCurrentPools.targetPoolId` 构建 `currentSecurityPoolIds` 集合。
2. **调出池过滤**：仅保留证券当前已在其中的池及其父节点。
3. **调入池过滤**：排除证券已在其中的叶子节点；父节点若所有子节点均被排除则一并移除。
4. `buildPoolTree` 按 `parentId` 组装为树。
5. 由 `inPools`/`outPools` 的 `inMutexPoolIds`/`outMutexPoolIds` 构建 `inMutexMap`/`outMutexMap`（前端互斥校验用）。
6. `loadLogAttachments` 加载调库记录附件，`loadFlowSteps` 加载当前活跃流程步骤。

同主体证券统一按 `rrs_securityinfo.issuer_code` 的代码相等关联，适用于主体所在池、近半年报告豁免、同主体信评回填及简易流程近180天的一般信用债入库经历与入库业务信评附件查询；复用本服务的批量调库和 Excel 导入采用相同口径。主档发行人代码缺失时为 `NULL`，简易流程要求发行人代码有值。名称不同但代码相同仍属同主体，名称相同但代码不同不关联。`issuer` 继续用于展示和名称模糊查询。

### 2.7 发行主体最近三年及一期财务数据

- 路径：`POST /api/v1/securityPoolAdjust/queryIssuerFinancialList`
- 请求体：`{ securityCode }`
- 数据源：证券主档 `rrs_securityinfo.issuer_code` 关联 `ais_inv_ods.wind_companyfinancial.COMPANYCODE`。按中国标准时间的当前自然年确定四期：默认前三列为前三年年报，第四列为数据库最新一期；最新一期恰好为上一年年报，或主体完全没有财报时，显示前四年年报。缺失期保留报告日期，指标为空，不以季报或其他年份替代。
- 默认四期查询保持 `List<IssuerFinancialDto>` 返回形式和列顺序；例：2026 年最新为半年报时返回 2023/2024/2025 年报和 2026 半年报；最新为 2025 年报或完全没有财报时返回 2022/2023/2024/2025 年报。
- 指定报告期查询：`POST /api/v1/securityPoolAdjust/queryIssuerFinancialByReportDate`，请求体 `{ securityCode, reportDate }`；切换列头报告类型时查询对应记录，不存在时保留空值并允许补录。
- 页面位置：证券基本信息下方。步骤一四列全部可编辑，每列年份固定，独立提供年报、三季报、半年报、一季报下拉；默认前三列年报。原右上角统一报告期下拉改为“保存”按钮。步骤二隐藏编辑控件并只读，返回步骤一恢复编辑。
- 缓存口径：按报告日期共享财报数据；城投债/产业债仅切换指标行，共同指标保持一致，切换报告类型或指标分类不丢失编辑。标准日期后缀为 `1231 / 0930 / 0630 / 0331`。
- 城投债指标顺序：总资产、所有者权益、资产负债率、营业收入、净利润、经营性净现金流、投资性净现金流、地区生产总值、一般预算收入、一般预算支出。
- 产业债指标顺序：总资产、所有者权益、净资产收益率、营业收入、EBITDA 利息保护倍数、资产负债比率、EBITDA、经营性净现金流、净利润、总债务/EBITDA。
- 产业债取值映射：总债务/EBITDA（接口字段 `debtToEbitda`）查询和保存 `wind_companyfinancial.DEBT_TO_EBITDA`；EBITDA 利息保护倍数（接口字段 `expToEbitda`）查询和保存 `wind_companyfinancial.EXP_TO_EBITDA`。两项均直接取原值，空值保持空白，不从 `EBITDA_TO_DEBT` 或 `EBIT_INT_COV` 补值；证券池、CRMW、禁投池 ABS 共用此口径。
- 单位口径：数据库绝对金额字段直接以亿元存储；前端不做单位换算或小数位补齐，金额、比例和倍数均直接展示数据库返回值，编辑值也按用户输入原样展示，空值保持空白。
- 地域信息：`wind_companyfinancial.PROVINCE`、`CITY` 分别保存主体所在省份和城市；同一主体不同报告期的地域信息保持一致，当前财务指标区域暂不展示这两个字段。
- 独立保存：右上角“保存”和“下一步”均保存本次编辑过的全部报告期及城投债/产业债指标，包含切换后未显示的修改。下一步先完成页面必填检查，再保存财报、执行调库校验、进入步骤二；保存失败保留编辑并停留原页，调库校验失败不撤销已保存财报。最终提交不再携带或回写财报。
- 保存接口：`POST /api/v1/securityPoolAdjust/saveIssuerFinancialList`，请求体 `{ securityCode, records: [{ reportDate, totAssets, ...完整14项指标 }] }`，返回已保存记录列表。指标允许数字或数字字符串，清空传 `null`。服务端根据证券代码从主档取得发行主体，在独立事务内按 `COMPANYCODE + REPORTDATE` 新增或更新；每个已修改报告期覆盖完整14项页面指标，前端从共享缓存一并发送两类指标；已有地域及其他非页面指标保留，未编辑空期不新增。任一记录写入失败则整批回滚。

---

## 3. 调入 / 调出 申请逻辑

### 3.1 用户操作步骤

**步骤 1（选池，`adjustStep===1`）**：
- 左右双栏：左「可调入库」（绿色），右「可调出库」（红色），均为树表格（`row-key="id"`），仅叶子节点可选。可调入库、可调出库默认全部收起。选池结果只保留 `pool_category = 'bond'` 的池，并保留这些池的上级；提交与终审复核同时校验目标池归属债券大类。
- 每个叶子行展示：投资池名称、现有数量（`currentCount`）、信评报告列（选择报告 + 上传附件）、其他材料列（同上）。
- 固定在页面可视区底部的操作栏展示「取消」「下一步」按钮，页面内容区预留底部空间；`disabled` 当 `selectedInPools.length===0 && selectedOutPools.length===0`。

**前端互斥校验**：
- `handleInPoolSelect`：勾选调入池时检查 `inMutexMap[id]` 是否与已选调入池或已选调出池冲突，冲突弹 warning 并取消勾选。
- `handleOutPoolSelect`：对称处理调出，并反向检查已选调入池的 `inMutexMap` 是否含当前调出池。

**信评报告 / 其他材料选择**：
- `openReportDialog(poolId, column)` 打开报告弹窗（column=`'credit'`/`'material'`）。
- 弹窗含「内部报告」（`/api/v1/reports/queryInReportPage`）与「外部报告」（`/api/v1/reports/queryOutReportPage`）两个 Tab，支持按标题/证券编码/报告类型/撰写日期范围筛选 + 分页，证券编码按前缀匹配。
- **打开弹窗时默认将当前证券编码（`bondDetail.windCode`）写入内/外报告筛选条件 `securityCode` 并自动查询**；用户仍可清空或改写后重新查询。
- **选池阶段自动回填最近信评报告**：加载可调入/可调出库后调用 `POST /api/v1/securityPoolAdjust/queryLastCreditReport`。查数顺序为 **当前券 → 同主体**；条件为近 6 个月、审批通过、调入、日志挂有 `credit_report_in` / `credit_report_out` / `credit_report_hand` 信评附件，其他材料不参与回填。同一日志内按手工信评附件、内部库、外部库的顺序选择，分别赋值 3/2/1 并使用 `CASE ... END DESC`，同类附件按 `id DESC` 取 ID 最大的一份；手工信评附件通过相同 `file_name` 反查 `rrs_report_in` 的 `report_in` 库附件，返回报告库附件 ID 供再次提交。选定历史记录后，若查不到有效报告或库附件则不回填，不再尝试更早记录。报告库分类仍为 `report_in`，原有/新增报告由 `data_source` 区分。仅预填到 **信用债大库下 1～5 级**（`pool_code` 常量写死：`credit_bond_level_1`…`credit_bond_level_5`，禁止库等不在名单内不回填）；**可删除**；不按当前目标池过滤历史。
- `el-upload` `auto-upload=false` 仅在前端暂存 File 对象到 `attachmentFiles[poolId]` / `materialFiles[poolId]`。
- `handleConfirmReportDialog` 把选中报告写入 `creditReportSelections[poolId]` / `otherMaterialSelections[poolId]`，并同步到 `adjustReviewList`。

**步骤 2（校验确认，`adjustStep===2`）**：
- 显示「调库校验结果」表格（`adjustReviewList`）与「原因和建议」区（`adjustReason`/`adjustAdvice` 文本域，maxlength 500）。
- 固定在页面可视区底部的操作栏展示「返回列表」「上一步」「提交」按钮，滚动校验结果与原因建议时始终可操作。

### 3.2 接口调用顺序

1. **`goToStep2()`**：
   - `syncSelectedPoolsFromTables()` 规范化已选池（仅保留叶子节点，去重）。
   - 组装 `items`：调入池 `{ targetPoolId, targetPoolName, poolType, adjustMode:'调入' }`，调出池 `adjustMode:'调出'`。
   - 调 `POST /api/v1/securityPoolAdjust/checkAdjust`，请求体：
     ```
     { securityCode, securityShortName, securityType,
       items: [{ targetPoolId, targetPoolName, poolType, adjustMode }] }
     ```
   - 用 `adjustCheckSeq` 序号防止旧请求覆盖新结果。
   - 将返回 `result.items` 映射为 `adjustReviewList`（含 `valid`、`failReason`、`flowOptions`、默认选中推荐流程），`adjustStep=2`。

2. **`handleSubmit()`**：
   - 校验 `validCount>0` 且 `allValidRowsHaveFlow`（所有手工可提交项均已选流程）。
   - 打开流程选择弹窗，用户为每条 `validManualAdjustReviewList`（`itemTag==='manual' && valid`）选择审批流程，`confirmFlowSelection()` → `submitAdjustLog()`。

3. **`submitAdjustLog()`**：
   - 取 `adjustReviewList.filter(r=>r.valid)` 为 `validItems`。
   - `collectSubmitFiles` 收集本地上传 File 到 `submitFiles` 数组，并记录每个 item 的 `creditReportFileIndexes`/`materialFileIndexes`。
   - `collectReportAttachmentIds` 收集已选报告库附件 ID 到 `creditReportSourceAttachmentIds`/`materialSourceAttachmentIds`。
   - `submitAdjustMultipart('/api/v1/securityPoolAdjust/addAdjustLogWithFiles', payload, submitFiles)` 用 `FormData` 提交：`request` 为 JSON Blob，`files` 为 multipart 文件数组，并附带同序 `originalFileNameListJson`（JSON 数组字符串，值为浏览器 `file.name`，兼容公司环境 multipart 中文名乱码；后端优先写入 `original_file_name`）。multipart 入口路径与 JSON 入口 `addAdjustLog` 不同，前端实际调 `addAdjustLogWithFiles`。
   - 成功后 `$message.success` + `backToList()`：工作台动态页签先 `RrsWorkbench.closeActiveTab()`（仅动态页签返回 true）；菜单进入则回页内列表。禁止 `history.back()`。

### 3.3 addAdjustLog 请求体（`SecurityPoolAdjustSubmitReq`）

| 字段 | 类型 | 说明 |
|---|---|---|
| securityCode | String | 证券代码 |
| securityShortName | String | 证券简称 |
| securityType | String | 证券类型 |
| adjustType | String | 调整类型（前端固定传 `'手工调整'`） |
| adjustReason | String | 调整原因 |
| adjustAdvice | String | 调整建议 |
| securityInfo | SecurityInfoBo | 详情页可编辑的证券字段全量（约 28 字段） |
| adjusterId | String | 调整人 ID（前端默认 `'1'`） |
| adjusterName | String | 调整人名称（默认 `'管理员'`） |
| items | List<AdjustItem> | 调库明细 |

`AdjustItem` 字段：`targetPoolId/targetPoolName/poolType`、`adjustMode`、`itemTag`（manual=手工 / linkage=联动 / mutex=互斥）、`adjustGroupKey`（手工项及其触发的联动/互斥项共用）、`flowId/flowKey/flowType`、`adjustmentNote`、`creditReportFileIndexes/materialFileIndexes`、`creditReportSourceAttachmentIds/materialSourceAttachmentIds`。

返回 `AdjustSubmitDto`：`{ securityCode, submitCount, logIds:[...] }`。

### 3.4 checkAdjust 返回结构（`AdjustCheckDto`）

- `items: List<CheckResultItem>`：每个 `targetPoolId` 的校验结果，含 `poolName`（全路径）、`poolType`、`adjustMode`、`itemTag`、`adjustGroupKey`、`canAdjust`、`failReasons: List<String>`、`flowOptions: List<FlowOption>`。
- `flowOptions`：全局去重的流程候选项。
- `recommendedFlowId/Key/Type`。

`FlowOption`：`flowType`（simpleInbound/normalInbound/specialInbound/upgradeInbound/downgradeInbound/normalOutbound；白名单流程开关关闭时不返回 whitelistInbound）、`flowName`、`flowId`、`flowKey`、`recommended`、`matched`、`selectable`、`matchReasons`、`unmatchReasons`。

### 3.5 前端校验结果展示

校验结果表列：序号、投资池名称、调整类型（`getAdjustTypeLabel`：manual→手工调整 / linkage→联动调整 / mutex→互斥调整）、调整方向（调入 success / 调出 danger）、审批流程、信评报告、其他材料、调整说明、**校验结果**（绿色圆点「可调整」/ 红色圆点「不可调整」，由 `row.valid` 决定）。未通过项的 `failReason` 以 `；` 连接。

### 3.6 后端 checkAdjust 完整校验逻辑

入口 `SecurityPoolAdjustService.checkAdjust`，分五阶段：

**① 前置校验** `validateCheckAdjustReq`：`securityCode` 非空、`items` 非空，否则抛 `BizException`。

**② 参数初始化** `loadSharedData`：
- `querySecurityBoByCode` 取证券（null 抛「证券不存在」）。
- `queryPoolList` 全量投资池 → `poolMap`。
- `querySecurityCurrentPoolIdList` 取证券当前有效入池（`audit_status='20'`）→ `currentPoolIds`。
- `queryAllPoolRelationList` 取全量 `ip_pool_relation` → 三层嵌套 Map `poolRelationMap`（poolId → relationType → List<poolId>）。
- 拆分请求中调入/调出目标池集合。
- 查证券级标志：`querySecurityHasPendingProcess`（是否有 pending 步骤）、`querySecurityPendingProcessNodeLabel`（进行中节点名）、`querySecurityInObservePool`、`queryIssuerInObservePool`。

**③ 调入校验** `executeInAdjustCheck`，对每个 `adjustMode==='调入'` 项执行 `checkInConditions`：先跑通用 `checkCommonIn`，再按证券 `categoryType` 路由类型特有校验（`checkBondIn`/`checkStockIn`/`checkFundIn`/`checkCompanyIn`），任一返回非 null 即加入 `failures`。

**通用调入校验** `checkCommonIn`（13 条，所有类型都走）：

| # | 规则方法 | 失败原因 |
|---|---|---|
| 1 | `inCheckPoolLocked` | 目标投资池已锁定（`lock_flag=1`，最硬拦截优先执行） |
| 2 | `inCheckVariety` | 证券不在本池投资品种范围内（`variety_codes` 不含证券 categoryType） |
| 3 | `inCheckMarket` | 证券不在本池投资市场范围内（`market_codes` 不含证券所在市场） |
| 4 | `preCheckPendingProcess` | 证券存在进行中的调库流程（当前节点：xxx） |
| 5 | `inCheckSecurityAlreadyInPool` | 证券已在目标投资池中 |
| 6 | `inCheckPoolCapacity` | 目标投资池已达持仓上限（N）（`maxCapacity>0` 且 `currentCount>=maxCapacity`） |
| 7 | `inCheckSourcePool` | 目标池配置了来源池限制，证券须先在以下池中：xxx（`source` 关系；当前已在来源池或本次同批调入来源池均视为满足） |
| 8 | `inCheckRestrictPool` | 证券当前在调入限制池中：xxx（`in_restrict`）；开关开启时，非 ABS、担保人内评为 1 档的强担保债仅豁免其中 `pool_type=restricted` 的重点观察名单池，其他 `in_restrict` 池仍拦截 |
| 9 | `inCheckMutexConflict` | 与以下互斥池不可同时调入：xxx（同请求同时勾选 `in_mutex` 关系池） |
| 10 | `inCheckElasticPool` | 证券在调入弹性禁投池中，作为警告返回（`in_soft_restrict`，不直接阻断） |
| 11 | `inCheckForbiddenPool` | 证券当前在禁止池中（目标池或同证券在 `pool_type` 为 forbidden 且 `audit_status='20'` 的池中，区别于池间 `in_restrict`） |
| 12 | `inCheckIndustry` | 证券行业与目标池行业配置不一致（**调用已注释**，不执行；方法体仍保留） |
| 13 | `inCheckOpenDay` | 当前不在本池开放日内（池 `open_day_adjust=1` 时，当日须落在 `ip_pool_open_day` 的 `begin_date~end_date` 区间内） |

> 通用顺序（与代码一致）：池锁定 → 品种 → 市场 → pending → 已在目标池 → 容量 → 来源池 → 调入限制池 → 同请求互斥 → 弹性禁投（警告）→ 全局禁止池 → **行业限制（已注释）** → 开放日。强担保开关开启时，对调入限制池的例外仅适用于重点观察名单 `restricted`，不适用于其他限制池；禁止池仍由全局禁止池校验拦截。

> **强担保豁免开关**：统一使用 `common/constants/BusinessSwitches.java` 中的代码常量 `BusinessSwitches.STRONG_GUARANTEE_ENABLED`，当前为 `false`。改为 `true` 可恢复豁免，修改后需重新编译并重启服务生效。关闭时，非 ABS 担保人内评 1 档也执行重点观察名单限制；开启时恢复原有重点观察名单准入及池间 `in_restrict` 豁免。普通担保债内评取较优值及矩阵规则不变，ABS、禁止池及其他限制池不享受该豁免。 单笔选池、校验、简易流程匹配、审批改判及落池复核使用同一开关，批量和定时提醒复用此口径。

**类型特有调入校验**（按 `categoryType` 路由，证券到期/退市从原 `preCheckSecurityExpired` 拆分到此）：

| 类型 | 规则方法 | 失败原因 |
|---|---|---|
| 债券 bond | `inCheckBondMaturity` / `inCheckMainGradeRule` | 失败文案为检查项表述（可多条并存）：债券已到期（`security_status = 'D'`）；主体债入库矩阵未配置允许池；目标池不在矩阵/特殊债下调后允许范围内；**主体无内评分**（ABS 为“所选权益人无内评分”）；**无法匹配债券期限档**；**可转债、可交换债、信用风险缓释工具不适用信用债分级库**。矩阵内评来源：非 ABS 非担保债只用债务主体内评；非 ABS 担保债取债务主体与页面所选担保人内评较优值；ABS 直接使用自选权益人（优先）或普通权益人内评，不与债务主体/担保人孰高。特殊债降档、期限档和观察池规则保持不变。ABS 权益人内评不作为强担保评级，不触发重点观察名单强担保豁免。`releaseRules` 仍跳过矩阵。 |
| 股票 stock | `inCheckStockDelist` / `inCheckGradeAstrict` | 股票已退市（`security_status = 'D'`）；`grade_astrict` 入口仍调用但**方法恒 return null**（未接 StockResearch/investrank，空实现不拦截） |
| 基金 fund | `inCheckFundRate` | 基金池的评分，必须在{expr}（仅 **checkAdjust** 按请求 `fundRate` 校验；**正式提交不携带 fundRate、不再次校验**） |
| 主体 company | —（主体不校验到期，暂无） | |

- **自动追加联动调入项**：取目标池 `in_linked` 关系，对每个联动池若未覆盖则 `buildAutoResultItem(linkedId,'调入','linkage')`，并 `inheritManualItemFailure`（手工项失败则阻断联动项）。
- **自动追加互斥配套调出项**：取目标池 `in_mutex` 关系，若证券当前在互斥池中则 `buildAutoResultItem(mutexId,'调出','mutex')`。
- **互斥失败反阻断手工项**：同组任一条互斥调出 `canAdjust=false` 时，手工调入亦置失败；失败原因拆成多条（先「配套互斥调出未通过（池名）」，再展开互斥项各检查原因，避免 `；` 嵌套）；提交接口同样校验须带齐互斥调出且可调出。
- **前端「调整说明」**：失败时分条展示「未通过（共 N 项）」+ 编号列表（`failReasons` 数组）；通过时展示类型+方向（及警告）。

**④ 调出校验** `executeOutAdjustCheck`，对每个 `adjustMode==='调出'` 项执行 `checkOutConditions`：先跑通用 `checkCommonOut`，再按 `categoryType` 路由类型特有校验（`checkBondOut`/`checkStockOut`/`checkFundOut`/`checkCompanyOut`）。

**通用调出校验** `checkCommonOut`（9 条，所有类型都走）：

| # | 规则方法 | 失败原因 |
|---|---|---|
| 1 | `outCheckPoolLocked` | 目标投资池已锁定（`lock_flag=1`，最硬拦截优先执行） |
| 2 | `preCheckPendingProcess` | 证券存在进行中的调库流程（当前节点：xxx） |
| 3 | `outCheckSecurityNotInPool` | 证券当前不在目标投资池中 |
| 4 | `outCheckFrozenPeriod` | 证券仍在目标投资池冻结期内（`frozen_period_in`）；入池生效时间缺失时返回「证券入池生效时间缺失」 |
| 5 | `outCheckRestrictPool` | 证券当前在调出限制池中：xxx（`out_restrict`） |
| 6 | `outCheckMutexPool` | 证券当前在调出互斥池中：xxx（`out_mutex`） |
| 7 | `outCheckMutexConflict` | 与以下互斥池不可同时调出 |
| 8 | `outCheckElasticPool` | 证券在调出弹性禁投池中（`out_soft_restrict`，警告） |
| 9 | `outCheckOpenDay` | 当前不在本池开放日内（池 `open_day_adjust=1` 时，当日须落在 `ip_pool_open_day` 的 `begin_date~end_date` 区间内） |

**类型特有调出校验**（按 `categoryType` 路由，证券到期/退市从原 `preCheckSecurityExpired` 拆分到此）：

| 类型 | 规则方法 | 失败原因 |
|---|---|---|
| 债券 bond | `outCheckBondMaturity` | 债券已到期（`security_status = 'D'`） |
| 股票 stock | `outCheckStockDelist` | 股票已退市（`security_status = 'D'`） |
| 基金 fund | —（暂无） | |
| 主体 company | —（主体不校验到期） | |

> 说明：`checkInConditions`/`checkOutConditions` 在证券池/禁投池/CRMW/批量四条链路同构（禁投池固定 company、CRMW 固定 crmw）。`categoryType` 由 `queryCategoryTypeBySecurityType` 按证券 `securityType` 推导（`dict_security_type.category_type`，演示数据大类：bond/stock/fund/company/index/warrant/trust/private_wealth/unknown）。

调出方向自动追加 `out_linked` 联动调出项。

**⑤ 流程类型判断** `resolveAdjustFlowOptions`（仅对 `canAdjust && itemTag==='manual'` 的项生成候选）：
- **调出**：目标池标准调出流程（`outFlowId/outFlowKey`），`flowType=normalOutbound`，标记 recommended。
- **调入·产品库快速资格**：先判断存量产品库范围与当前指定来源，命中时优先推荐快速流程并保留原候选，详见文末“快速入库与本次材料豁免”。
- **调入·命中特殊审批**：若证券当前已在目标池配置的 `in_mutex` 互斥池中，优先返回 `specialInbound`，固定使用 `bond:special-inbound`，覆盖默认/简易流程；**信用债大库（`pool_type=credit_bond`）默认排除**，仍走白名单/简易/升降级/默认调入；若特殊流程未启用则回退原流程选择。
- **调入·其余非信用债大库**（`poolType != 'credit_bond'`）：默认调入流程（`inFlowId/inFlowKey`），`normalInbound`。
- **调入·已在信用债大库**：`resolveCreditBondAdjustFlowType` 按同父级下 `innerSort` 比较，目标池 sort 小于当前池→`upgradeInbound`（上调）；大于→`downgradeInbound`（下调）。
- **调入·不在信用债大库**：依次评估白名单、简易、默认调入，推荐优先级 白名单 > 简易 > 默认。
  - 白名单条件顺序：解析 `date_exists_str` 后的剩余期限≤3 年 → 非永续/私募/ABS → 债券类 → 主体在白名单池（**`WHITELIST_POOL_IDS` 当前 emptySet，本条件固定不成立**）→ 非担保债。`date_exists_str` 为空或格式不正确时不命中白名单。
  - 简易条件顺序：按当前信用债矩阵及特殊债入库规则计算完整允许层级，**唯一且为一/二/三级库，并与本次目标层级一致** → 同发行人债券近180天曾以**非简易入库流程**成功进入信用债大库任意层级 → 信评附件开关开启时检查近180天实际入库的业务是否有信评附件 → 同发行人近180天实际入库的已通过调入业务有有效证券分析 → 满足对应债券类型要求。全部适用条件满足后，`simpleInbound` 可选并优先推荐，仍可改选默认调入流程。

#### 简易入库的具体口径

**必要条件：**

1. 按当前矩阵与特殊债准入规则计算信用债大库 **1～5级的完整允许层级集合**，不能只看本次勾选的池或仅筛一至三级后判断唯一；集合只能有一个层级，该层级必须为1～3，且等于目标池 `innerSort`。普通校验未通过的项、非手工调入项及已在信用债大库的证券不进入简易分支；放开规则不免除简易自身的条件。
2. `queryIssuerHasNonSimpleCreditBondInboundWithinDays(securityCode, 180)` 按非空 `issuer_code` 查同发行人债券的历史 `ip_pool_status`：`pool_type=credit_bond`、`adjust_mode=调入`、`flow_type` 非空且不为 `simpleInbound`、`audit_status=20`，`entry_time` 在近180天内。**不要求历史层级与当前目标层级相同，已出池软删记录仍计入**。这里的一般入库流程指非简易流程，包含标准调入、特殊调入、升库、降库、白名单和批量调入等；简易流程及流程类型为空的记录不计入。简易条件中的“半年”统一为180天。

**债券类型要求：**下调一级指在《标准信用债入库规则》对应的最佳准入层级基础上，层级数字增加1；“至少一级”允许更低等级，但仍须同时满足允许层级唯一的必要条件。

| 债券类型 | 主体内评 | 简易流程额外要求 |
|---|---|---|
| 永续债 | 1档 | 在标准信用债规则基准上**恰好下调一级** |
| 永续债 | 其他档 | 在标准信用债规则基准上**至少下调一级** |
| 次级债 | 1档 | **仅可调入一级库** |
| 次级债 | 2-、2、2+档 | 在标准信用债规则基准上**恰好下调一级**；其中2-档期限还须**≤5年** |
| 次级债 | 其他档 | 在标准信用债规则基准上**至少下调一级** |
| 标准信用债 | 3档 | 债券期限须**≤1年** |
| 标准信用债 | 其他档 | 无额外期限要求，仍须满足全部必要条件和报告条件 |

简易入库按永续债、次级债、标准信用债的顺序命中一类专项校验。永续和次级属性同时存在时执行永续债校验。非永续且非次级的债券，按标准信用债汇总标识判断是否执行标准信用债校验。

未列举的其他债券类型不增加上述附加要求，仍须通过普通入库校验，并满足唯一准入层级、非简易入库经历及报告条件。期限统一复用现有证券期限解析及含权债期限工具：普通债解析 `date_exists_str` 为年，含权债按现有回售/赎回侧口径取值，不使用旧 `date_exists` 天数。明确要求≤1年/≤5年时，空值、无效文本或负数不视为满足。

**标准信用债的定义：**公开发行；不涉及永续、回售、赎回、递延付息等特殊条款；无担保、内部分层、差额补足等增信措施；偿付不依赖特定资产；违约风险仅由发行主体信用资质决定；且未在内评系统观察或重点观察名单中。资产支持证券、私募债、永续债、次级债、担保债、含权债等不属于标准信用债。上游按该定义维护 `std_credit_flag`；本服务在进入标准信用债分支时通过 `isStandardCreditBond` 读取该标识，`1` 认定为标准信用债，`0`、`NULL` 不认定。

**报告条件：**`queryIssuerHasRecentCreditReportWithinDays(securityCode, 180)` 查询同发行人债券的已通过调入业务：通过 `ip_pool_status.adjust_log_id` 关联 `ip_adjust_log`，证券发行人代码与当前券非空 `issuer_code` 相同，池状态与调库日志均为 `audit_status=20`、`adjust_mode=调入`，日志未删除。近180天统一按池状态的实际入库时间 `entry_time` 判断，包含边界、不接受未来或缺失时间，日志创建、报告创建和附件绑定时间均不参与计算。业务下存在未删除的信评附件（`sys_attachment.table_name=ip_adjust_log`、`main_id=调库日志ID`、`attachment_category=credit_report_hand/credit_report_in/credit_report_out`）即可；手工上传、内部引用和外部引用均计入，不检查原报告主体、类型或创建时间，出库业务及其他材料不计入。已出池软删的历史入库记录仍计入。**非简易信用债入库经历与信评附件条件仍独立判断，不要求来自同一笔业务；信评附件所在入库业务不额外限制流程类型或目标池类型**。简易流程不复用“近180天调入日志带报告”的提交报告豁免条件，该豁免亦已统一为 `ip_adjust_log.entry_time` 口径（180天）。

**证券分析条件。** `queryIssuerHasRecentAnalysisWithinDays(securityCode, 180)` 通过 `ip_pool_status.adjust_log_id` 关联 `ip_adjust_log` 及本券有效快照，查询同发行人已审批通过且正文非空的调入业务，近 180 天统一按池状态的实际入库时间 `entry_time` 判断（含 `<= NOW()`，已出池软删历史仍计入）。发起单笔调库时，`queryLatestAnalysisByIssuerWithinDays(securityCode, 180)` 按同一口径带出最新正文。

旧简易流程的“本券剩余天数≤同主体目标池最大剩余天数”“同目标池180天内非简易入池”及原主体/展望/担保人评级下调条件不再参与简易命中。

简易资格仅在“下一步”的 `checkAdjust` 阶段判定，正式提交时不重新核验简易资格。最终落池仍沿用落池前的动态校验子集，不再次判断简易资格。

### 3.7 后端 addAdjustLog / submitAdjustLog 完整逻辑

**入口分层**（批量 / 存量复用后者）：

| 方法 | 用途 |
|------|------|
| `addAdjustLog(req)` / `addAdjustLog(req, files)` | 单券页面与 Controller 入口：自建 `SubmissionFiles` 与 `new BatchNoContext()` 后转调 `submitAdjustLog` |
| `submitAdjustLog(req, submissionFiles, batchNoContext)` | 实际五阶段落库；批量/存量整批共享附件与批次号时直接调用 |
| `addExcelImportAdjustLogList(requests)` | Excel 导入内部调用，先检查整批已有在途流程，再按导入行复用提交步骤；各行可使用不同评级主体，并分别保存证券快照 |
| `isDirectAdjustFlow(flowId, flowKey)` | 对外直通判断（解析流程后与内部 `isDirectFlow` 同口径），供批量整批预检 |
| `recheckBeforeFinalApproval(logList)` | 直通/终审前动态复核（容量、在池、限制等） |
| `ReportService.addInternalReportsOnFinish(logList)` | 简易直通/终审落池成功后，将手工信评附件生成内部报告 |

入口 `addAdjustLog(req, files)` → `submitAdjustLog`，`@Transactional(rollbackFor=Exception.class)`，分五阶段：

**① 前置校验** `validateSubmitReq`：`securityCode` 非空、`items` 非空、每项 `adjustMode` 与 `targetPoolId` 非空。

**② 参数初始化** `loadSubmitSharedData`：
- 取证券、全量池 Map、`currentPoolIds`、`poolRelationMap`、证券级标志。
- 简易资格沿用“下一步”的校验结果，提交阶段不重新判断准入层级、180天非简易入库经历、入库业务信评附件和类型附加条件。
- 收集 `items` 中所有 `flowId`/`flowKey`，`resolveFlowIdFromItem` 解析（flowId 优先，否则用 flowKey 查活跃流程），为每个唯一流程 `buildFlowSnapshot`（定义+活跃版本+节点+连线+审批配置+处理人）。
- 创建 `BatchNoContext`（批次号时间片 `yyyyMMddHHmmss` + 调入/调出/无流程三个序号）。

**批次号规则** `buildAdjustBatchNo`：
- 无流程：`BOND + batchTimeText + (3000 + ++noFlowBatchSeq)`
- 调入：`BOND + batchTimeText + (1000 + ++inboundBatchSeq)`
- 调出：`BOND + batchTimeText + (2000 + ++outboundBatchSeq)`
- 同 `adjustGroupKey` 复用同一批次号。

**直通流程判断** `isDirectFlow`：从 start 出发，所有出边目标为 end，或为「发起人自动提交节点」（`approvalStrategy=='initiator'` 或紧邻 start 且 label 含「发起/提交」）且其后连到 end → 直通（无需人工审批即可生效）。

**③ 调入处理** `executeInboundSubmit`，对每个调入项：
- **报告必填校验** `checkReportRequired`（先判断主项快速资格对应的同组材料豁免，未豁免才执行；提交阶段，对应老项目 `rschDocMode`）：按目标池 `in_report_restriction` 校验报告附件——none=不限制 / any=任意一篇研究报告 / internal=必须是内部研究报告，不通过抛 `BizException` 中断提交。报告附件取 `item.creditReportFileIndexes`（上传文件下标）与 `item.creditReportSourceAttachmentIds`（内部报告库附件 ID）；any 要求两者任一非空，internal 要求 `creditReportSourceAttachmentIds` 非空。
- `resolveManualSubmitItem` 取同组手工项（联动/互斥项共用手工项的流程）。
- `isDirect = noFlow || isDirectFlow(snapshot)`。
- **直通**：`buildAdjustLog` → `auditStatus='20'` → `addAdjustLog`（写 `ip_adjust_log`）→ `bindSubmitAttachments`（绑定附件）→ 手工项且有快照则 `createInitialSteps`（写前 3 步）→ `addPoolStatus`（写 `ip_pool_status`，`audit_status='20'` 即时生效）。
- **非直通**：`buildAdjustLog` → `auditStatus='00'` → `addAdjustLog` → `bindSubmitAttachments` → 手工项则 `createInitialSteps`（返回 true 表示流程已走完 end，则升 `'20'` 并 `addPoolStatus`）。
- **完成后的内部报告生成**：简易直通、无流程即时生效、初始步骤自动走到 end 的记录，均在最终复核及落池成功后调用 `ReportService.addInternalReportsOnFinish`，与正常人工审批通过共用一套逻辑。每条调库记录若有 `credit_report_hand`，生成一份 `rrs_report_in`（`data_source=uploaded`），该记录下全部手工信评附件复制为 `rrs_report_in + report_in` 库附件；其他材料及内部/外部库引用附件不生成新报告。报告与附件写入和落池处于同一事务，任一步失败整体回滚。

**④ 调出处理** `executeOutboundSubmit`：逻辑对称，先按目标池 `out_report_restriction` 跑 `checkReportRequired`（对应老项目 `rschDocOutMode`，语义同调入 none/any/internal），生效操作为 `deletePoolStatusSoft`（软删除 `ip_pool_status` 中该证券在目标池的 `audit_status='20'` 记录，`is_deleted=1`）。

**⑤ 后续处理** `postSubmitProcess`：若 `req.securityInfo` 非空，`buildMergedSecurityInfo` 用主档 + 前端传入字段合并后，按本次提交产生的**每个** `logId` 各 `INSERT` 一行 `ip_adjust_security_snapshot`（本笔调库证券信息留痕）。**不**再 UPDATE `rrs_securityinfo`（主档仍为全站真相源）。

**`createInitialSteps`**（懒创建）：start（auto_process）→ 若下一节点是发起人节点则自动 submit 并继续 → 若是审批节点则 `createPendingSteps`（按处理人展开为多条 pending 记录，并排除本批次在其他节点已提交或审批通过的 `handler_id`，含刚写入的发起人；reject/pending/skipped/auto_process 及目标节点自身历史不排除；剔光则报错）返回 false → 若是 end 则 auto_process 并返回 true。

### 3.8 涉及的数据库表与写入

| 表 | 操作 | 关键字段 |
|---|---|---|
| `ip_adjust_log` | INSERT | security_code, adjust_type, adjust_mode, **adjust_batch_no**, target_pool_id, flow_id/key/type, **audit_status**(00 或 20), adjuster_id/name, adjust_reason/advice, submit_time |
| `ip_pool_status` | INSERT（调入生效）/ UPDATE 软删（调出生效） | security_code, adjust_log_id, target_pool_id, **audit_status='20'**, entry_time, is_deleted |
| `ip_adjust_step` | INSERT（初始 3 步 + 审批时按需创建） | adjust_log_id, **adjust_batch_no**, flow_node_id, node_type, approval_strategy, **step_status**(pending/auto_process/submit), handler_id/name |
| `rrs_securityinfo` | 只读 | 提交不再改主档；列表/校验/矩阵仍读主档 |
| `ip_adjust_security_snapshot` | INSERT | 按 `adjust_log_id` 固化提交时证券信息（审批/详情优先读） |
| `sys_attachment` | 绑定/复制附件 | adjustLogId, attachment_category(credit_report_hand/material_hand) |
| `wf_flow_*` | 只读（构建流程快照） | — |

---

## 4. 接口清单

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `querySecurityPage` | securityCode, securityShortName, securityFullName, issuerCode, securityType, issuer, pageIndex, pageSize | `PageResult<SecurityInfoDto>` | 分页查询证券列表 |
| `querySecurityTypeList` | `{}` | `List<{securityType, securityTypeName}>` | 证券类型下拉（与列表同口径：债券大类含 CRMW，排除退市证券） |
| `querySecurityDetail` | securityCode，可选 adjustLogId、newAdjustment | `SecurityInfoDetailDto` | 有日志 ID 时优先读本笔快照；无日志 ID 且 newAdjustment=true 时从主档初始化；其他查询无本笔快照时以主档打底，有同券最近快照则覆盖可编辑字段 |
| `queryIssuerFinancialList` | securityCode | `List<IssuerFinancialDto>` | 四期报告，缺失期保留日期和空指标 |
| `queryIssuerFinancialByReportDate` | securityCode, reportDate | `IssuerFinancialDto` | 精确查询指定报告期，不存在返回 null |
| `saveIssuerFinancialList` | securityCode, records[{reportDate,...完整14项指标}] | `List<IssuerFinancialDto>` | 独立事务批量覆盖本次已修改报告期的完整指标 |
| `queryRelatedRatingCompanyList` | securityCode | `List<RelatedRatingCompanyDto>` | 当前证券四类关系主体，供担保债担保人和 ABS 权益人下拉共同使用；同一主体兼多类关系时按类型分别返回；主体内评左关联，未评级主体仍返回 |
| `querySelfSelectedRightsHolderList` | companyCode?, companyName? | `List<SelfSelectedRightsHolderDto>` | 从 `ais_inv_ods.wind_compintroduction` 两段式查询自选权益人列表（最多 100 条），批量补全最新内评和认可外评 |
| `queryAdjustPoolList` | securityCode, adjustDirection(in/out), currentUserId, releaseRules?, guarantorCode?, rightsHolderCode?, selfSelectedRightsHolderCode? | `List<PoolDto>`（含 inMutexPoolIds/outMutexPoolIds/currentCount） | 可调入/可调出投资池列表。保留投资品种包含债券的池及其上级，入/出方向均排除 CRMW 池（`pool_type='crmw'`）。调入时按最终评级主体执行矩阵：非 ABS 非担保债仅主体内评；非 ABS 担保债主体/所选担保人孰优；ABS 自选权益人优先，否则普通权益人，且不享受强担保豁免。所选主体通过 `selectedRatingCompany` 直接传入，不重复读取名称和评级 |
| `querySecurityPoolStatus` | securityCode | `SecurityPoolStatusDto`（securityCurrentPools[], issuerCurrentPools[]） | 证券/主体当前所在池 |
| `checkAdjust` | securityCode, securityShortName, securityType, items[{targetPoolId,targetPoolName,poolType,adjustMode}] | `AdjustCheckDto` | 提交前可行性校验 |
| `addAdjustLog`（JSON） | `SecurityPoolAdjustSubmitReq` | `AdjustSubmitDto` | 提交调库申请（无附件） |
| `addAdjustLogWithFiles`（multipart） | `request`=JSON + `files`=MultipartFile[] + `originalFileNameListJson`=JSON 数组字符串（可选，与 files 同序） | `AdjustSubmitDto` | 提交调库申请（带附件，multipart 入口；JSON 无附件入口为 `addAdjustLog`）。公司环境优先用 `originalFileNameListJson` 落库原始中文名 |
| `queryAdjustLogList` | securityCode, adjustBatchNo | `List<AdjustLogDto>` | 历史调库记录 |
| `queryAdjustStepList` | adjustLogId, adjustBatchNo | `List<IpAdjustStepDto>` | 流程步骤列表 |
| `attachments/queryAttachmentList` | adjustLogIds[]（兼容 adjustLogId） | 附件列表（含 mainId） | 批量加载调库记录附件，单页一次请求 |
| `attachments/downloadAttachment` | id | `ApiResponse<String>`（Base64） | 下载附件 |
| `reports/queryInReportPage` | pageIndex, pageSize, reportTitle, securityCode, reportType, crteTimeStart/End | PageResult | 内部报告分页 |
| `reports/queryOutReportPage` | 同上 | PageResult | 外部报告分页 |

> 路径均带前缀 `/api/v1/`；`attachments`、`reports` 前缀独立。

---

## 5. 关键数据库表

### 5.1 `ip_adjust_log`（调库记录表）

| 字段 | 说明 |
|---|---|
| id | 主键 |
| security_code / security_short_name / security_type | 证券信息 |
| adjust_type | 手工调整/联动调整/互斥调整/关联调整/Excel导入/清空目标池/手动批量调整 |
| adjust_mode | 调入/调出 |
| **adjust_batch_no** | 批次号，同组记录共用 |
| target_pool_id / target_pool_name / pool_type | 目标池 |
| flow_id / flow_key / flow_type | 流程快照 |
| **audit_status** | 见第 6 节状态枚举 |
| adjuster_id / adjuster_name | 调整人 |
| adjust_reason / adjust_advice | 原因/建议 |
| submit_time / audit_time / entry_time | 时间 |
| is_deleted | 0 正常 / 1 删除 |

### 5.2 `ip_pool_status`（投资池当前状态表）

字段与 `ip_adjust_log` 基本一致，额外有 `adjust_log_id`（来源调库日志）。`audit_status='20'` 表示证券在该池中已生效；调出生效 = `is_deleted=1`。

### 5.3 `ip_adjust_step`（流程步骤表）

| 字段 | 说明 |
|---|---|
| adjust_log_id / adjust_batch_no | 关联调库记录/批次 |
| flow_node_id / node_code / node_label / node_type | 节点信息（start/approval/auto/end/notify/condition） |
| approval_strategy | preempt=抢占 / all=会签 / initiator=发起人 |
| sort_order | 排序 |
| **step_status** | pending/approve/reject/submit/auto_process/canceled |
| handler_id / handler_name | 处理人 |
| process_action | submit/approve/reject/auto_process/skipped |
| process_comment | 处理意见 |
| start_time / process_time | 时间 |

### 5.4 `ip_pool_relation`（投资池关系表）

| relation_type | 含义 |
|---|---|
| source | 来源池（目标池调整须先在来源池） |
| in_restrict / out_restrict | 调入/调出限制池 |
| in_linked / out_linked | 调入/调出联动池 |
| in_mutex / out_mutex | 调入/调出互斥池 |
| in_soft_restrict / out_soft_restrict | 调入/调出弹性禁投池 |

### 5.5 `rrs_securityinfo`（证券信息表）

> 建表与 Demo 归属外部导入脚本 `sql/rrs_external_import_schema.sql` / `sql/rrs_external_import_demo_data.sql`，不在 `rrs_security_pool_adjust_*` 中。

主档按市场代码逐条存储，`wind_code` 为业务键；不在主档重复保存 ISIN，同券关系从 Wind `S_INFO_ISINCODE` 实时读取。删除原有五个市场代码列及五个市场证券 ID 列，保留 `sec_id VARCHAR(100) DEFAULT NULL COMMENT '证券 ID'`，其后在表末尾追加 `market VARCHAR(10) DEFAULT NULL COMMENT '交易市场代码'`。`sec_id` 是外部独立证券 ID，不映射 Wind 的 OBJECT_ID 或 S_INFO_ASHARECODE，表单编辑和临时转正不覆盖正式证券 ID。

正式证券当前市场直接读取 `rrs_securityinfo.market`。外部导入按 `wind_code = ais_inv_ods.wind_windcustomcode.S_INFO_WINDCODE` 同步 `EXCHMARKET` 原值，不读取 `S_INFO_EXCHMARKET`，不在业务查询时回退到 Wind，银行间市场统一使用 `NIB`；缺失、不支持或同一代码重复映射时明确报出代码，禁止按代码后缀推断。临时代码只读取登记表 `temp_security_market`，不向 ODS 写占位记录。

同券关联固定为当前 Wind 代码 → 当前 Wind 记录的 `S_INFO_ISINCODE` → 同 ISIN 的其他代码，去重、排除自身、不递归。上游保证该字段不为 NULL 或空字符串。相同 ISIN 表示同一只券的不同市场代码，Demo 同一 ISIN 内不得出现重复市场。不同券使用各自的 ISIN。详情新增只读 `marketCode` 与 `relatedMarketCodes: [{ windCode, marketCode }]`，完整展示同券各市场代码；提交不包含旧市场字段。

普通证券及 ABS 扩批后每个代码独立校验市场、重复项、在池状态及容量，保留原主项、联动、互斥、审批和批次规则。证券/CRMW 快照不再存市场列；历史详情读取当前关联代码，其余业务字段按提交快照回显。

Demo 共 55 条主档，所有 `wind_code` 均须在 `ais_inv_ods.wind_windcustomcode.S_INFO_WINDCODE` 中有对应记录，包含 TMP001.IB、TMP003.IB、WCTMP001.IB、WCTMP002.IB 四条临时代码。四条临时代码和反向换码样例各用独立的模拟 ISIN。交投、城投、能源三组各含 NIB/SSE/SZSE 三个不同市场代码，同组共用相同 ISIN。各主档 SEC_ID 独立唯一，不以 ISIN 合并主档身份；Wind 换码样例使用不超过 10 位的模拟 ID。Demo 预置外部源记录，不改变临时代码新增入口的写入范围。字段定义直接维护在原始 `CREATE TABLE` 中，Demo 列和值直接维护在原始 `INSERT` 中；存量迁移仅在用户明确要求时另行处理，不自动执行数据库写入。

主档新增两个外部导入标识，均为 `INT DEFAULT NULL`，由 `SecurityInfoBo` 的 `Integer` 字段承接并保留原始值：

| 数据库字段 | 返回字段 | 含义 |
|---|---|---|
| `std_clause_flag` | `stdClauseFlag` | 标准条款判定：1=条款合格 / 0=条款不合格 / NULL=未判定 |
| `std_credit_flag` | `stdCreditFlag` | 标准信用债标识：1=标准信用债 / 0=非标准信用债 / NULL=未判定 |

独立方法 `isStandardCreditBond` 仅以 `std_credit_flag=1` 认定标准信用债，`0` 与 `NULL` 不认定，原值保持不变；标准信用债的完整业务定义由上游维护。`std_clause_flag` 和其他特殊标志不参与该方法。标准条款字段不新增页面展示；标准信用债字段在列表展示，并支持“是否特征”筛选。

Demo 在原始 `INSERT` 中为全部 54 条证券显式填写标识，设置以下演示场景（不是系统按类型自动判定的规则，也不按评级高低判定）：

| 演示样本 | `std_clause_flag` | `std_credit_flag` |
|---|---|---|
| XYB001～XYB003、普通公司债、中票、短融、担保债 | 1 | 1 |
| 私募债、定向工具 | 1 | 0 |
| 永续债、次级债、含权债及 XYB004 条款不合格样本 | 0 | 0 |
| ABS、资产证券化、CRMW、存单、国债、Govt债、可转债 | NULL | 0 |
| XYB005 未判定信用债、Corp债、临时代码 | NULL | NULL |

详情页按 ABS 区分字段：非 ABS 展示“担保人、担保人主体内评分”，ABS 隐藏担保人并展示“权益人、自选权益人、担保人主体内评分”。ABS 的“担保人主体内评分”优先显示自选权益人内评；没有自选时显示当前权益人内评，切换权益人、确认自选或清除自选后即时刷新。两个普通下拉都通过 `queryRelatedRatingCompanyList` 查询当前证券四类关系主体：`115004000=担保人`、`115203000=差额支付承诺人`、`115200000=权益相关主体`、`115201000=原始权益人`；该查询与原公共担保人接口一致，不使用 `wind_cbondissuer.used` 过滤，主体内评左关联，无内评主体仍返回且评分为空。同一主体兼多类关系时按类型分别返回，仅对同证券、同主体、同类型去重；四类依次映射排序号 `1/2/3/4` 升序，同类型按内评时间倒序，页面默认选中第一条。自选权益人通过 `querySelfSelectedRightsHolderList` 采用两段式查询：先单表查 `ais_inv_ods.wind_compintroduction`（直接读 `COMP_ID` 与 `COMP_NAME`，按 `COMP_ID` 前缀、`COMP_NAME` 包含匹配，最多返回 100 条，不分页；上游保证 `COMP_ID` 与 `COMP_NAME` 不为 `NULL` 或空字符串，`COMP_SNAME` 允许 `NULL` 但不使用空字符串），再批量补全最新内评和认可外评，名称沿用内评 `windname` 优先、回退 `COMP_NAME`；单选列位于序号列左侧。自选优先于普通权益人。后端校验和提交直接使用页面传入的主体代码、名称和内评。`abs_originator_name` 保存普通权益人名称，`company_selector` 保存自选权益人名称；ABS 的本次实际生效评级主体只写 `issuer`、`issuer_code`、`inner_issuer_rating`、`rating_bondissuer`、`rating_bondissuer_agency` 五个发行人字段，`guarantor`、`guarantor_id`、`inner_guarantor_rating` 留空，不借用担保人字段承载权益人；非 ABS 担保债仍写担保人三字段。非 ABS 非担保债仍保存所选担保人，但计算不使用其内评。期限字段：`date_exists` 剩余期限（**天**，页面隐藏保留在数据及快照中，不再用于简易流程）；`date_exists_str` 证券期限（页面只读，同时供矩阵、白名单和简易流程的年口径判断解析）；`date_inright_exists` 含权债剩余期限（**年**）；`date_call_exists` 赎回行权剩余期限（**年**，仅展示/落库，不参与矩阵匹配）；`date_repurchase_exists` 回购剩余期限（**年**）。

### 5.6 `ip_investment_pool`（投资池表）

`pool_type`（与 `PoolType`/`DICT_POOL_TYPE` 一致：credit_bond/offshore_bond/convertible_bond/bond_product/special_account/stock/stock_product/fund/forbidden/observe/blacklist/restricted/whitelist/crmw/other）、`pool_level`、`max_capacity`、`inner_sort`（升降级判断）、`in_flow_id/key/name`、`out_flow_id/key/name`、`simple_in_flow_id/key/name`。

---

## 6. 状态流转

### 6.1 audit_status 枚举（`ip_adjust_log` / `ip_pool_status`，dict.js `DICT_AUDIT_STATUS`）

| code | 名称 | 含义 |
|---|---|---|
| -1 | 无效调整 | 批量校验不通过，操作中止，流程未正式发起 |
| 00 | 流程中 | 待审批 / 审批中，等待后续流程节点处理 |
| 11 | 驳回待修改 | 一级审核驳回，发起人可修改后重新提交 |
| 20 | 审批通过 | 二级审批通过，证券已入池/已生效（`ip_pool_status` 即时落地） |
| 21 | 审批驳回 | 二级审批驳回，流程终止 |
| 32 | O32自动审批 | 审批通过后进入 O32 自动审批节点 |
| 99 | 发起人已撤回 | 发起人主动撤回，流程终止 |

### 6.2 流转条件（申请阶段）

**创建时**（`addAdjustLog`）：
- 直通流程（无流程 或 `isDirectFlow`）→ `audit_status='20'`，直接写/删 `ip_pool_status`。
- 非直通流程 → `audit_status='00'`，`createInitialSteps` 创建 pending 步骤；若初始步骤已走到 end（流程极短）则升级为 `'20'` 并落地池状态。

后续审批推进的状态变迁见 [05-security-pool-adjust-approve.md](05-security-pool-adjust-approve.md)。

### 6.3 业务阻断

`querySecurityHasPendingProcess` 检测同证券是否存在 `step_status='pending'` 的步骤，存在则 `checkAdjust` 前置规则 `preCheckPendingProcess` 阻止再次发起调库，避免并发入池状态混乱。

---

## 7. 关键校验汇总

- 证券、目标池、调整方向必填，目标池必须在用户可调整权限范围内。
- 调入已在池证券、调出不在池证券、重复待审批申请应被拦截。
- 同批联动和互斥记录共享主流程，不重复创建审批步骤。
- 未最终通过的申请不得生成有效池状态（仅 `audit_status='20'` 落地 `ip_pool_status`）。
- 校验失败时不生成调整日志和流程步骤。

## 8. 新老系统校验差异与业务问题

> 本节记录对老系统 `investpool` 调入/调出校验逻辑的对比结论，作为后续补齐调库校验的业务问题清单。当前新系统总体方向是按证券大类拆分校验，避免老系统所有类型混在一处导致误拦截；后续补齐应优先补真实业务缺口，而不是原样搬运老系统所有 `if` 分支。

### 8.1 调入校验差异

| 校验项 | 老系统口径 | 新系统现状 | 差异/风险 |
|---|---|---|---|
| 池锁定 | `LockFlag=1` 禁止调入 | 已有 `inCheckPoolLocked` | 基本一致 |
| 投资品种 | 池配置 numeric `ptype`，证券类型映射后校验 | 已有 `variety_codes` JSON + `categoryType` | 迁移时需确保 numeric `ptype` 和新 code 映射准确 |
| 投资市场 | 池配置 numeric `mktcode` | `market_codes` JSON 仅匹配当前 Wind 代码所属市场 | 同券其他市场项独立校验，不放宽当前代码 |
| 正在审批中 | 按证券 + 市场 + 类型 + `poolGroupId` 判断，部分批量场景可用批次排除 | 按 `security_code` + pending step 判断 | 新系统可能更严格，同一证券任意池有 pending 都会拦截 |
| 已在目标池 | 已在池则不可重复调入 | 已有 | 基本一致 |
| 来源池限制 | 当前已在来源池，或本次同批勾选调入来源池 | 已补齐：当前已在来源池或 `requestInPoolIds` 包含来源池均通过 | 已对齐老系统选择阶段口径 |
| 最大容量 | `MaxCount != -1` 且当前数 >= 上限则拦 | `maxCapacity > 0` 且当前数 >= 上限则拦 | 迁移时需统一 `-1/null/0` 的不限制含义 |
| 调入限制池 | `LimitedPoolId` 命中则拦 | 已有 `in_restrict` | 基本一致 |
| 弹性限制池 | 命中后返回 code=2，偏提示/警告 | 新系统作为 warning，不阻断 | 基本一致，需确认前端是否醒目展示 warning |
| 全局禁投池 | 通过配置 `Forbiddenlastpoolid` 指定池 ID | 通过池 `pool_type in ('forbidden')` 判断 | 配置口径不同，迁移时必须把老配置池正确标成 forbidden |
| 开放日 | `open_day_adjust=1` 时查开放日 | 已有 `ip_pool_open_day` | 基本一致 |
| 行业限制 | 查 `IndustryPartition.industrycode` 与池 `IndustryCode` 比对 | 用 `rrs_securityinfo.industry_name == pool.industry_code` | 可能有问题，老系统是行业编码，新系统当前像名称对配置值精确匹配 |
| 股票分管人限制 | `IsManage=1` 且当前用户不是分管股票则拦 | 未实现 | 缺少；如果股票池仍要求分管人权限，需要补 |
| 股票入池评级限制 | `grade_astrict` + `StockResearch.investrank` | 入口保留，但当前无股票评级来源，先跳过 | 当前是有意放宽；后续接股票研究评级后再补强 |
| 股票退市 | 股票 `EndDate` 有值就拦 | `security_status = 'D'` 时拦截 | 以主档状态判定退市 |
| 债券到期 | 到期日早于当前日则拦 | `security_status = 'D'` 时拦截 | 以主档状态判定到期 |
| 债券大库/主体评级矩阵 | 私募→次级→永续→担保后写覆盖；ABS 直接使用自选权益人（优先）或普通权益人内评并保留原特殊债降档；非 ABS 担保债取主体/所选担保人内评孰优，非担保债仅主体内评；含权只改期限；重点观察名单禁新增、已在库只能去五级，开关开启时强担保可豁免重点观察名单准入及池间调入限制，ABS 权益人不享受强担保豁免；可转债/可交换/CRMW 不适用 1～5 | 已落地于证券池调库申请页的选池、校验和提交链路；本次不改变批量调库、CRMW、详情及审批页面 | 永续+担保按担保债，不再强制下调。观察池不跳过矩阵。已在库不符由定时任务生成待办，不自动出池。CRMW 按需求豁免 |
| 基金评分 | 池配置 `FundRateLimit`，且传了 `fundRate` 才校验 | 池配置后，未传 `fundRate` 也失败 | 新系统更严格，需确认前端是否总能提供基金评分 |
| 研报限制 | check/提交阶段均有逻辑，且支持 `RschDocMode > 100` 自定义规则类 | 提交阶段支持 none/any/internal | 缺少自定义研报规则；批量跳过报告配置也未复刻 |
| 互斥池特殊审批模板 | 调入目标池时，若证券当前在该目标池的调入互斥池中，可按 `目标池+调入互斥池` 配置覆盖审批模板 | 命中任意 `in_mutex` 当前所在池时固定走 `bond:special-inbound`；**信用债大库默认排除** | 第一阶段用代码常量覆盖；信用债互斥走升降级/默认流；后续可扩展配置表 |
| CRMW 必填/重复 | 通过 `CRMWPOOLID_XYJJ` 判断 CRMW 池，调入必须有 CRMW 代码，并校验 CRMW 是否已在池/审批中 | CRMW 已拆独立链路 | 普通证券池不再混入；CRMW 链路需单独确认是否完全覆盖 |

### 8.2 调出校验差异

| 校验项 | 老系统口径 | 新系统现状 | 差异/风险 |
|---|---|---|---|
| 池锁定 | `LockFlag=1` 禁止调出 | 已有 `outCheckPoolLocked` | 基本一致 |
| 正在审批中 | 按证券 + 市场 + 类型 + 池组/批次判断 | 按证券 pending step 判断 | 同调入，新系统可能更严格 |
| 不在目标池 | 不在池不可调出 | 已有 | 基本一致 |
| 调出冻结期 | 用池 `Frozenperiodin` + 老状态 `submitTime` 计算 | 用 `ip_pool_status.entry_time` 计算 | 基准字段不同；新系统更贴近实际入池时间，但不完全等同老系统 |
| 调出限制池 | `LimitedOutPoolId` 命中则拦 | 已有 `out_restrict` | 基本一致 |
| 调出互斥池 | 老系统有调出互斥/限制关系 | 已有 `out_mutex` + 同批互斥冲突 | 基本覆盖 |
| 调出弹性限制池 | 命中返回提示 code=2 | 新系统 warning | 基本一致 |
| 开放日 | `open_day_adjust=1` 时调出也校验 | 已有 | 基本一致 |
| 股票分管人限制 | 调出也校验 `IsManage` | 未实现 | 缺少 |
| 股票退市/债券到期 | 调出也会校验 | 已有 | 新系统按证券主档状态判定 |
| 调出研报限制 | `RschDocOutMode`，支持 any/internal/custom | 提交阶段支持基础 none/any/internal | 缺少自定义规则、批量跳过配置 |
| CRMW 组合调出 | CRMW 池调出必须传 CRMW 代码，并校验证券+凭证组合在池 | CRMW 独立链路中有组合校验 | 需单独确认“凭证+标的组合”覆盖所有老场景 |

### 8.3 优先关注的业务问题

| 优先级 | 问题 | 建议 |
|---|---|---|
| 高 | pending 审批判断可能过严 | 确认是否应按池组/链路隔离；否则同一证券在任意池审批中都会阻断全部调库 |
| 高 | 行业限制现在用 `industry_name == industry_code` | 要么配置存行业名称，要么补行业编码字段，避免编码名称错配 |
| 中 | 股票分管人限制缺失 | 如果股票池还需要“只允许分管人调库”，需补 `is_manage` 和股票分管关系 |
| 中 | 研报自定义规则缺失 | 如果老系统 `RschDocMode > 100` 有实际使用，需要设计新规则扩展点 |
| 中 | 基金评分新系统比老系统更严格 | 若前端不传 `fundRate`，配置了基金评分限制的池会无法调入 |
| 低 | 互斥池特殊审批模板配置化 | 已补齐第一期：常量特殊流程；如需完全复刻老系统，可新增 `目标池+调入互斥池+流程` 配置表和维护页面 |
| 低 | CRMW 设置型校验迁移口径不同 | 新系统独立 CRMW 链路更清晰，但要单独确认“CRMW 池必填凭证”和“凭证+标的组合”都覆盖 |

## 9. 验收标准

- 提交成功后主记录、从属记录、批次号和初始步骤一致。
- 直通流程即时入池；非直通流程进入流程中。
- `SecurityPoolAdjustApiTest` 覆盖查询、校验、提交和追踪业务线。

## 10. 关键源码索引

- 前端：`znty-rrs-ui/pages/security_pool_adjust.html`（`applyUrlSecurityOrList`、列表、详情步骤 1/2、流程弹窗、报告弹窗、`goToStep2`、`submitAdjustLog`、`submitAdjustMultipart`、`backToList`）
- dict.js：`DICT_AUDIT_STATUS`、`DICT_POOL_RELATION_TYPE`、`DICT_POOL_TYPE`
- Controller：`SecurityPoolAdjustController.java`
- Service：`SecurityPoolAdjustService.java`（`checkAdjust`、`addAdjustLog`、`submitAdjustLog`、`isDirectAdjustFlow`、`recheckBeforeFinalApproval`、`checkInConditions`、`checkOutConditions`、`isDirectFlow`、`createInitialSteps`、`buildAdjustBatchNo`、`BatchNoContext`）
- Mapper：`SecurityPoolAdjustMapper.java` / `SecurityPoolAdjustMapper.xml`
- 实体：`SecurityPoolAdjustSubmitReq`、`AdjustCheckReq`、`AdjustCheckDto`、`IpAdjustLogBo`、`IpAdjustStepBo`、`PoolDto`
- SQL：`sql/rrs_external_import_schema.sql`（`rrs_securityinfo`）、`sql/rrs_security_pool_adjust_schema.sql`（`ip_adjust_log`/`ip_pool_status`/`ip_adjust_step`）、`sql/rrs_pool_init_schema.sql`（`ip_pool_relation`）


## 证券主档差异提示

证券池调库申请、详情、审核保留既有取数、快照、编辑权限、选池、校验与提交行为，仅附加当前主档对比。独立调用 `POST /api/v1/securityPoolAdjust/querySecurityMasterDetail`，入参 `{ securityCode }`，返回 `SecurityInfoDetailDto`，直接读取 `rrs_securityinfo` 及证券类型字典，不合并快照、不写数据库。

主档维护且基本信息区展示的字段与页面当前值不同时，标签以橙色轻度突出，悬停或键盘聚焦显示页面值、主档值和本次数据读取时间；空值提示“（空）”。数字 `1`/`1.00`、日期 `yyyyMMdd`/`yyyy-MM-dd` 按同值处理，零值与空值不同。普通编辑实时更新标记，不额外请求主档。市场关联代码、ABS 普通/自选权益人名称不参与比较；调库页担保人和内评分按现有控件实际显示值比较。

读取失败或主档缺失时显示“主档对比数据暂不可用”，不影响原操作，不将其视为无差异。换券、同券重新加载、返回列表及销毁时，旧对比响应不得回写。主档值为本次查询结果，不代表上游已实时同步；提示不改变规则实际使用的数据。

公共实现为 `js/security_master_diff.js` 与 `css/security_master_diff.css`。将 `window.RrsSecurityMasterDiff.enabled` 的定义设为 `false` 并刷新页面，可统一停止所有接入页面的额外请求、样式和提示。打印及导出 PDF 保持原有外观。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。

## 快速入库与本次材料豁免

适用证券池调整（包括详情页调库和审核页下一步模式）、证券池批量调整、存量证券批量调整及证券池 Excel 导入。证券池批量调整与存量证券批量调整均沿用单笔流程候选和推荐。证券池 Excel 导入通过 `BatchAdjustFlowOptionHelper` 追加并推荐目标池已配置的批量流程。

- 信用债沿用 isSimpleInboundFlowMatched，资格在“下一步”计算，提交不重复查询矩阵、180 天入库经历、历史报告或证券分析条件。资格中的历史证券分析要求保留，豁免的是本次提交材料；调库申请默认带出同发行人近180天内最新证券分析。
- 信用债简易入库同发行人近 180 天历史有效信评报告条件由 `BusinessSwitches.SIMPLE_INBOUND_RECENT_REPORT_REQUIRED` 开关控制，当前默认 `false`（暂不要求）；若后续需重新启用，改为 `true` 并重新编译重启服务生效。
- 调库研报限制的「同主体近 6 个月内带报告入池记录豁免」（`queryHasRecentInboundWithReport` / 定时补债报告豁免 / 清空目标池报告豁免）由 `BusinessSwitches.RECENT_INBOUND_REPORT_EXEMPT_ENABLED` 开关控制，当前默认 `false`（不走 6 个月历史报告豁免，按目标池研报限制直接校验）；业务上通常与 `SIMPLE_INBOUND_RECENT_REPORT_REQUIRED` 配套同开同关。
- 产品库快速资格适用于 `bond_product_root` 子树启用叶子。信用债一至三级、转债核心/重点按 `ip_pool_status` 判断。CRMW 库默认认可 `ip_pool_status` 的有效在池记录和 `ip_pool_status_crmw.security_code` 的有效组合标的，任一命中即可。有效记录须审批通过且未删除。本次待申请调入来源池不计入资格。
- `BusinessSwitches.CRMW_USE_POOL_STATUS` 默认开启。改为 `false` 并重新编译、重启服务后，快速入库和材料豁免的 CRMW 来源仅认组合表。
- ABS 不适用快速入库：简易入库与产品库快速入库的资格对 ABS 直接判为不匹配，`matched` 与 `selectable` 同时为 false，不返回材料豁免提示；批量与 Excel 复用单笔资格，一般/特殊流程及其他材料规则不变。
- 材料豁免按主项快速资格决定，与选择快速、一般、特殊或批量流程无关。免材料不代表免审批，提交保留所选流程 ID、Key、类型，仍由该流程决定人工审批或直接生效。
- 行级 CheckResultItem.materialExemptionType 返回 creditBondSimple / productSource，无资格时为空；前端随主项透传，批量和 Excel 映射保持该字段。FlowOption.materialExemptionType 只记录快速候选的资格匹配信息，不再按当前选中候选决定材料规则。
- 同组联动、互斥和关联市场项跟随主项豁免；关联码逐码判断快速资格，任一不符则整组不获得快速材料豁免。独立调出及无资格主项沿用原材料规则，混合批次逐组处理，整批事务不变。
- 提交时按相同口径复核产品来源，主券复用已加载的普通在库集合，关联市场代码按自身在池记录复核。信用债简易资格沿用校验结果。材料豁免与本次所选流程无关。
- 六个相关页面统一提示“本次免提交材料（信评报告及其他附件）”，切换流程不撤去有资格主项的提示；详情和审核页补齐批量调入/调出标签。保留现有材料入口和内容，不显示合同投资范围确认提示，不增加勾选。
- 补充的报告引用仍检查有效性，材料绑定及完成后的报告生成沿用原逻辑；准入硬限制和落池复核保留，不改表，不改变其他调库链路。
- Excel 证券导入的后续变更见 [28-security-pool-excel-import.md](28-security-pool-excel-import.md)：原规则执行后统一作为调整提示放行，提交及落池使用相同口径；普通单笔和批量仍按本节资格及原阻断规则办理。


## ABS 跨池唯一主体身份

- 普通 ABS 单券申请沿用普通证券快照，即使目标池为 CRMW 池。目标为 CRMW 池且带组合凭证代码的申请读取 CRMW 快照。
- 仅 ABS 使用多主体逻辑。普通权益人查询限定 `s_info_typecode IN (115004000, 115203000, 115200000, 115201000)`；全市场自选主体保持现有来源。候选一次返回名称、代码、内评、认可机构最新外评及对应机构，选择后复用已查询数据；后端候选缓存有效期为 1 分钟，动态池状态不缓存。
- 同一 ABS 的所有有效在库和未结束申请（00/11）只能使用同一个主体代码。自选优先；同代码的不同关系角色或选择方式不算更换身份。该约束对单券、批量、Excel、禁投 ABS 和标的为 ABS 的 CRMW 申请均不可绕过。
- 在途身份保存在申请快照，提交不更新主档五字段。审核通过或直通生效时，在同一事务内更新 `issuer/issuer_code/rating_bondissuer/rating_bondissuer_agency/inner_issuer_rating` 并落池；驳回、撤回不改主档。
- 上游新导入 ABS 时，证券主档 `issuer / issuer_code / inner_issuer_rating / rating_bondissuer / rating_bondissuer_agency` 五字段默认为空（上游不填且不覆盖），ABS 实际发行人（计划管理人/信托/SPV）单独存放在 `abs_issuer / abs_issuer_code` 仅作展示（非 ABS 为空）。人工调入选定权益人后，审批通过或直通生效时回写主档五字段并在库期间锁定主体代码；**当该 ABS 在普通池（`ip_pool_status`）和 CRMW 池（`ip_pool_status_crmw`）均已全部出库且无在途申请（00/11）时自动解锁，允许更换新权益人**。全部出库后主档保留上次权益人 `issuer*` 不清空，再次发起调库默认预选上次权益人（未锁定可改选），新申请审批通过或直通生效后覆盖回写 `issuer*` 五字段。主体联动自动入池只生成 `audit_status=00` 的待确认调库日志，暂不写入 `ip_pool_status` 和主档五字段；研究员确认主体后才转为 `audit_status=20` 并正式入池。此前仅有驳回或撤回且从未成功确认的申请不形成绑定；未结束申请只占用实际选择的主体。历史详情保留原申请快照。
- ABS 在普通池或 CRMW 池有效在库且已绑定权益人，或在途申请（00/11）已选权益人时，调入和调出都必须沿用该主体及其评分。页面默认回显该主体，仍允许选择或清空，由校验与提交阶段统一提示主体冲突并拦截。仅在库但未绑定、也没有在途已选主体时，两项可选可清空。解锁后空选重新入库，生效时清空主档保留的上次主体和评级。
- 只读查询不因身份占用提前报错；已有在库/在途主体冲突，以及同一批内同一 ABS 选择不同主体，都在下一步以 `canAdjust=false`、`failReasons` 返回，展示于“调整说明”。冲突组的联动、互斥和关联市场项同时不可调整，其他独立证券继续校验。Excel 提示放行、放开规则均不可绕过；正式提交和终审保留身份冲突校验。人工空选快照有效，主体和评级留空，不触发联动待确认提醒。提交和审批通过前查询当前在库及在途身份并校验一致性，不增加数据行锁。
- ABS 申请阶段财报查询和独立保存通过 `selectedRatingCompany` 使用本次选择；未选权益人时页面回显实际发行人（`abs_issuer_code`）的主体评级、主体评级机构、主体内评分和财务数据（财报可查看和保存，「权益人名称」保持为空），但不写入快照与主档五字段，也不参与信用债一至五级大库矩阵及可选调入池判定；无实际发行人时财报留白且不允许保存。切换主体前保存原主体尚未保存的财报修改。
- Demo 区分从未成功和曾成功身份：从未成功入库的 5 条 ABS 初始五字段为空；`108008901.IB` 首次成功主体为 `C10008`，全部出库后仍固定该代码，同券新增在途场景沿用该身份。所有证券申请逐笔配套提交快照，ABS 的 `guarantor_id` 同样明确记录实际采用的 `C10008`；担保债快照记录单一所选担保人，不复制主档多候选列表。
- ABS 主体身份确认后只受确认主体影响：限制池、观察池、黑名单质押库校验以及主体联动的入池、出池判断均只使用主档 `issuer_code`，其他权益人的进出和所在池不再影响该 ABS；未确认身份时四类关联主体全部参与判断。
- ABS 不提供快速入库候选：简易入库和产品库快速入库的资格计算对 ABS 直接判为不匹配，流程候选只保留一般或特殊流程；材料豁免规则不变。

## CRMW 普通池入口边界

CRMW 凭证可在证券池调整、批量调整和证券池 Excel 导入中按单券办理。存量证券批量调整也支持凭证，目标限定在债券产品库。前三个入口开放 CRMW 池作为目标池，沿用原调库校验。单券审批通过后写入 `ip_pool_status`。凭证与标的组合继续走专用 CRMW 调库，状态写入 `ip_pool_status_crmw`。 CRMW 专用批量调入仍从 `bond_product1_root`（债券产品库1）及其下级池的有效在池证券组成候选。清空目标池按各类对象的单笔出库规则执行，校验全部通过后直通落库。

## 已查询数据复用

- 权益人、担保人或自选权益人候选已带回主体代码、名称、内评、认可机构最新外评及机构；选池、校验、提交通过 `selectedRatingCompany` 传递所选主体及普通/自选名称，后端直接使用，不重复查询候选或评级
- 未转正 ABS 的主档只有登记主体且没有内外评时，详情按登记主体代码查询评级并回显，查询结果只用于本次回显和后续申请。自选权益人弹窗查询到已勾选的主体时，直接确认会使用本次查回的主体记录
- 主体候选和发行人、担保人评级下调校验均按评级日期 `ann_dt` 取认可机构的最新外评
- 单券页面传递已加载的 `securityInfo`，校验、提交及快照共用；批量仍读取实际需要的完整证券信息，同批主体比较直接使用页面传入类型和主体代码，不逐项复查主档
- 财报查询/保存直接使用已知主体代码，保存后返回本次记录，不逐期回查；当前在库、在途及同一 ABS 主体一致性仍按业务时点查询

## 空主体预览与财报

清空权益人/自选权益人只清空本次页面的五字段及财报编辑缓存，并使旧响应失效，不在选池预览阶段检查主体名称。两种选择都为空时，四期财报值留白且不可编辑、不可保存；清除自选后仍有普通权益人时使用普通权益人的财报。未绑定时下一步和正式提交均允许不选权益人，身份冲突继续放在调整说明中显示不可调整。财报查询和保存复用 `selectedRatingCompany`；审核及历史只读页面沿用原展示口径。
