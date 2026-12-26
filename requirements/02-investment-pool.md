# 投资池维护需求说明

> 前端页面：`investment_pool.html`（左树 + 右详情三 Tab）
> 后端前缀：`/api/v1/investmentPool`
> 角色定位：投资池管理员维护投资池树、池间关系、关联审批流程、自动规则和操作权限，为证券调库提供可执行的业务边界。

---

## 1. 页面概览与初始化

全屏三段式布局（`flex-direction: column` 撑满 100vh）：
- **顶部导航栏**：Logo + 「投资池维护」标题 + 面包屑 + 当天日期。
- **主体区**左右两栏：
  - **左侧侧边栏**：标题「投资池树」+「新增顶级」按钮 + 刷新按钮 + 树搜索框 + 大类筛选条（按当前用户业务域 `/api/v1/myMatters/queryBusinessDomainList` 动态过滤：多个权限显示「全部」及对应大类，仅 1 个权限时隐藏「全部」并默认选中该大类，无权限时隐藏整条；「基础配置 / 新增顶级」大类下拉同步过滤）+ `el-tree`（`node-key="id"`，默认全部收起，自定义节点模板：父节点 folder 图标随展开状态切换、叶子 document 图标，hover 显示「+添加子节点」「删除节点」）。关系/规则选池弹窗仍 `default-expand-all`。
  - **右侧内容区**：`pool-header`（池名 + 编码 + 大类徽章 + 类型徽章 + 启用徽章）+ `el-tabs` 三个标签页：
    - **基础配置**：基础信息表单（名称/`poolCode` 可创建下拉/投资池大类/投资池类型/恒生池名/投资市场复选/投资品种复选/锁池/调入冻结期/外部排序/内部排序/调入研报限制/调出研报限制/调入其他材料限制/调出其他材料限制/描述）+ 审批流程表单（6 个流程下拉）+ 刷新/保存按钮。
    - **关系配置**：9 种关系类型卡片网格 + 自动调入/调出规则两张卡片 + 刷新/保存按钮。
    - **权限配置**：可查看人员/可调整人员/可 Excel 导入人员三类分区，每区 `el-tag` 列表 +「添加人员」+ 刷新/保存按钮。

- **6 个弹窗**：添加子池、新增顶级池、关系池选择、自动规则选择、配置模板选择、权限人员选择。

**初始化**（`created`）依次调用：
1. `initRelationForm()`：为 9 种关系类型各置空数组。
2. `loadFlowOptions()`：`POST /api/v1/flows/queryFlowList` 请求 `status:'active'` 流程，首位插入「不需要审批」占位项。
3. `loadPoolTree()`：`POST /api/v1/investmentPool/queryPoolList`，`buildPoolTree` 组装树、`flattenPools` 展平、`buildPoolParentMap` 构建面包屑映射，默认选中第一个节点并 `loadPoolDetail`。
4. `loadScheduledTasks()`：`POST /api/v1/scheduledTask/queryTaskList` 加载全部定时任务，用于自动调入/调出规则选择弹窗。

请求封装 `Vue.prototype.apiPost`：`apiBase='http://localhost:18090'`，统一 POST，`!json.success` 弹错并抛异常。

---

## 2. 查询逻辑

### 2.1 投资池树查询

- 路径：`POST /api/v1/investmentPool/queryPoolList`
- 请求体：`{}`（req 字段被服务实现忽略，直接返回全量未删除池）
- 后端 `queryPoolList`：`SELECT` 全部 35 字段，`WHERE is_deleted=0`，`ORDER BY outer_sort ASC, parent_id ASC, inner_sort ASC, id ASC`，逐个 `convertPool` 转 DTO。
- 返回 `List<InvestmentPoolDto>`（含 `id, parentId, poolCode, poolName, poolFullName, poolType, poolCategory, poolLevel, marketCodes, varietyCodes, hsPoolName, 6 个 FlowOptionDto, inReportRestriction, outReportRestriction, maxCapacity, outerSort, innerSort, description, status, relationPoolIds, autoIn/outRuleIds/Descs, permissions, children` 等）。
- 前端 `buildPoolTree` 按 `parentId` 挂到父节点 `children`；`flattenPools` 递归拼接 `fullName`（用 ` / ` 分隔）。

### 2.2 投资池详情查询

- 路径：`POST /api/v1/investmentPool/queryPoolDetail`
- 请求体：`{ id }`
- 后端 `queryPoolDetail`：校验 id 非空、池存在；`convertPool` 转基础 DTO；`fillRelationConfig`（查 `ip_pool_relation` 按 `relationType` 分组塞 `relationPoolIds`）；`fillAutoRuleConfig`（查 `ip_pool_auto_rule`，auto_in/auto_out 分组）；`fillPermissionConfig`（查 `ip_pool_permission` 塞 `permissions`）。

### 2.3 详情区渲染

详情区用表单 + 卡片网格（非 el-table）：
- **基础配置**字段：`poolName`（必填）、`poolCode`（必填，`el-select` filterable + allow-create；**选项前端写死**为 Demo 标准编码列表，下拉展示「左侧 code / 右侧中文名」，也可手输新编码）、**`poolCategory`（必填，单选 `bond` 债券 / `stock` 股票 / `fund` 基金；仅顶级节点可修改并级联更新全部下级子池及审计，子级池只读展示并自动继承）**、**`poolType`（必填可改，分组下拉；按所选 `poolCategory` 联动过滤对应业务类型，风控类与 `other` 三大类通用，切换大类时自动清空不匹配类型；仅更新当前节点不级联子树）**、`hsPoolName`、`marketCodes`（含 SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER）、`varietyCodes`（bond/stock/fund/company/index/warrant/trust 等，按大类预填默认值，仅用于入池品种准入校验）、`lockFlag`（0=未锁定/1=锁定）、`frozenPeriodIn`（调入冻结天数，空或 0 表示不限制）、`outerSort`、`innerSort`、`inReportRestriction`/`outReportRestriction`（none/any/internal）、`description`（`maxCapacity` 表字段保留但已停用，前端不再展示、后端不再校验）。
- **审批流程**：6 项（inFlowId/outFlowId/simpleInFlowId/simpleOutFlowId/batchInFlowId/batchOutFlowId），下拉来自 `flowOptions`（含「不需要审批」占位），绑定值为 `String(flowId)`。
- **关系配置**：9 张卡片，每张右上角显示已选数量，下方 chip 列表显示「父路径 › 池名」面包屑。
- **状态**：详情页 `pool-header` 显示启用徽章 + **大类 tag**（`getPoolCategoryName(poolCategory)`）+ **类型 tag**（`getPoolTypeName(poolType)`）。

### 2.4 投资池大类（pool_category）与投资池类型（pool_type）

三个分类字段职责划分如下：
- **`pool_category`（投资池大类，单选）**：取值 `PoolCategory`（`bond`=债券 / `stock`=股票 / `fund`=基金），对应老系统 `ip_poolinfo.type`（0/1/2），决定该池归属哪条研究业务线（用于各查询/历史/单笔调库/批量调库/Excel 导入选池树过滤及维护页大类筛选）。新建顶级必填，子池自动继承且只读，仅顶级池可修改并级联更新整棵子树及审计。
- **`pool_type`（投资池类型，单选）**：表示**业务域/规则角色**（可扩展），决定硬逻辑（如信用债内评矩阵、禁投、观察池、CRMW）。
- **`variety_codes`（投资品种，JSON 多选）**：仅用于**调库入池时的标的品种准入校验**（未选模板新建顶级池时按 `pool_category` 自动预填默认品种）。

`pool_type` 表示**业务域类型**（可扩展），**不是**池名称、也不是老系统「研究池/基金池/限制池/其他」四类。  
**同一类型下可挂多棵顶级树**（例：`credit_bond` 下可有「信用债大库」「兴业中高等级信用债」两个根节点）。

| 分组 | code | 中文 | 对应示例树（可扩展） | 硬逻辑 |
|------|------|------|----------------------|--------|
| 固收 | `credit_bond` | 信用债 | 信用债大库、中高等级信用债 | 升降级/内评矩阵/互斥特殊审批排除 |
| 固收 | `offshore_bond` | 境外债 | 境外债 | — |
| 固收 | `convertible_bond` | 转债 | 转债库、转债产品库 | — |
| 固收 | `bond_product` | 债券产品 | 债券产品库 | — |
| 固收 | `special_account` | 专户 | 专户债券产品库 | — |
| 权益 | `stock` | 股票 | 公司股票库、公司港股库 | —（预留） |
| 权益 | `stock_product` | 股票产品 | 股票产品库(A股/H股) | —（预留） |
| 基金 | `fund` | 基金 | 公司基金库、基金产品库 | —（预留评分等） |
| 风险 | `forbidden` | 禁止库 | 债券禁止库、量化/指数禁止控制等 | 全局禁止 + 禁投查询 |
| 风险 | `observe` | 观察池 | 观察池 | 内评可跳过 + 禁投相关 |
| 风险 | `blacklist` | 黑名单 | 黑名单质押库等 | 禁投查询 |
| 风险 | `restricted` | 限制名单 | 重点观察名单 | 禁投查询，无全局禁止 |
| 风险 | `whitelist` | 白名单 | 白名单库 | 预留流程/规则 |
| 独立 | `crmw` | CRMW库 | CRMW 核心/关注等 | CRMW 独立链路 |
| 兜底 | `other` | 其他 | 临时命名根池等 | — |

**扩展方式**：新增业务域时同步 `PoolType` + `dict.js DICT_POOL_TYPE` + 维护页 `poolTypeOptionGroups`；后端 `addRootPool` 仅校验类型非空，不拦未知 code（便于过渡）。硬逻辑 code 变更须同步 Mapper/Service 过滤条件。

- **新建顶级**：分组选择上述类型。
- **新建子池**：强制继承父池 `poolType`。
- **编辑基础配置**：可修改当前节点 `poolType`（必填；**不级联**子树；改硬逻辑类型时请确认业务影响）。
- 品种/市场/关系/评分等**不**靠本字段，见 `variety_codes`、`market_codes`、`ip_pool_relation`、`fund_rate_limit` 等。

---

## 3. 增删改逻辑

### 3.1 新增顶级投资池

- 路径：`POST /api/v1/investmentPool/addRootPool`
- 请求体：`{poolName, poolCode, poolCategory, poolType, outerSort?, templatePoolId?, operatorId?}`
- 后端 `addRootPool`：校验 poolName/poolType/poolCategory（`PoolCategory.isValid`）/poolCode 非空；`resolveAndValidatePoolCode` 校验编码长度≤64 且未删除记录中唯一；模板存在性校验；`buildRootPool`（`parentId=null`，**`poolCode` 取请求值**，`poolCategory` 必填校验，`poolLevel=1`，`outerSort` 未传取最大+1，`innerSort=1`，有模板则 `copyBaseConfig` 复制市场/品种/恒生池名/6 流程/研报限制/容量/锁池/冻结期/描述，否则默认 `marketCodes="[]"`、按 `poolCategory` 预填默认 `varietyCodes`（`bond`→`["bond"]`、`stock`→`["stock"]`、`fund`→`["fund"]`）、`lockFlag=0`，`status='enabled'`）；`addPool` 插入回填 id；`addPoolEvent(INSERT)` 审计；有模板则复制关系/规则/权限。
- 前端「投资池编码」为可创建下拉，选项**前端写死**（与 Demo 标准编码一致，如 `credit_bond_root`、`crmw_core_pool`），下拉项左侧编码、右侧名称。

### 3.2 新增子投资池

- 路径：`POST /api/v1/investmentPool/addChildPool`
- 请求体：`{parentId, poolName, poolCode, innerSort?, templatePoolId?, inheritParentConfig?, operatorId?}`
- 后端 `addChildPool`：校验 parentId/poolName/poolCode 非空、父池存在、父池 `poolCategory` 合法、编码唯一；模板选择（显式传 templatePoolId 优先，否则 inheritParentConfig 用父池当模板）；`buildChildPool`（**`poolType` 与 `poolCategory` 均强制继承父池**不读 req，`poolLevel=父.level+1`，`outerSort=父.outerSort`，`innerSort` 未传取父下最大+1，**`poolCode` 取请求值**）；插入+事件+模板复制。
- 前端打开弹窗时默认把 `templatePoolId` 设为父节点 id（「以父节点为模板」）；编码同样为可创建下拉。

### 3.3 编辑基础配置

- 路径：`POST /api/v1/investmentPool/editPoolConfig`
- 请求体：`{id, poolName, poolCode, poolCategory, poolType, marketCodes, varietyCodes, hsPoolName, inFlow, outFlow, simpleInFlow, simpleOutFlow, batchInFlow, batchOutFlow, inReportRestriction, outReportRestriction, maxCapacity, outerSort, innerSort, description, operatorId}`（流程字段为完整 `FlowOptionDto`）
- 后端 `editPoolConfig`（`@Transactional`）：校验 id、池存在；`buildPoolForEdit` set 指定字段（含 **`poolCode`** 唯一性校验排除自身、**`poolCategory` 仅顶级节点可改且变更后级联更新整棵子树并批量写 UPDATE 审计，子级池阻断篡改并沿用原大类**、**`poolType` 必填可改**；**不更新 status、poolLevel、parentId**）；`applyFlow` 对 6 流程逐个 `normalizeFlow`（flowId 为 null 时清空）；`editPoolConfig` UPDATE（含 `pool_type` 与 `pool_category`）；`addPoolEvent(UPDATE)`。
- 流程字段存储为快照（flowId/flowKey/flowName 三列），避免流程改名后历史池配置失真。
- 投资市场选项通过 `POST /api/v1/common/queryMarketCodeList`（入参 `{}`，返回代码列表）读取，与同券关联筛选及保存校验共用 `MarketCode`；前端仅映射中文名称，不单独维护可选市场范围。
- 投资市场 `marketCodes` 保存前逐项按 `MarketCode.isValid()` 校验，合法值为 `SSE/SZSE/NIB/BSE/COMPANY/OTC/HKEX/QDII/JWCW/UNKNOWN/OTHER`。非法编码、大小写或空格不一致、空字符串及 `null` 元素均拒绝保存，错误包含数组下标与原值；不写配置及修改事件。未传列表或传空列表仍保存为 `[]`，保留既有空配置语义。
- 银行间统一使用 `NIB`，与 `rrs_securityinfo.market` 和临时代码登记市场一致；`CIBM`、`IB` 均非合法市场编码。证券代码的 `.IB` 后缀不变，恒生导出将 `NIB` 转为数字编码 `4`。存量池配置若仍含 `CIBM`，需改为 `NIB` 后才能匹配银行间证券；本次仅更新代码与初始化脚本，不自动迁移存量库。

### 3.4 删除投资池节点

- 路径：`POST /api/v1/investmentPool/deletePoolNode`
- 请求体：`{id, operatorId?}`
- 前端 `$confirm`（「确认删除"X"及其所有下级节点？删除后相关关系配置也会同步清理。」）。
- 后端 `deletePoolNode`（`@Transactional`）：校验 id、池存在；`collectDescendantPoolIds` 递归收集当前节点+全部后代 id；对 deleteIds 批量：
  - 删除这些池**作为主池**的关系（先审计后逻辑删）；
  - 删除其他池**引用这些池**的关系（避免悬挂引用）；
  - 删除自动规则、权限；
  - 逻辑删除主表 `is_deleted=1`。
- 返回删除前的池 DTO。

### 3.5 池关系维护

- 路径：`POST /api/v1/investmentPool/editPoolRelation`
- 请求体：`{id, relationPoolIds(Map<relationType,Long[]>), autoInRuleIds, autoInRuleDescs, autoOutRuleIds, autoOutRuleDescs, operatorId}`

**9 种关系类型**（固定顺序）：

| key | 中文 |
|---|---|
| `source` | 来源池 |
| `in_restrict` / `out_restrict` | 调入/调出限制池 |
| `in_linked` / `out_linked` | 调入/调出联动池 |
| `in_mutex` / `out_mutex` | 调入/调出互斥池 |
| `in_soft_restrict` / `out_soft_restrict` | 调入/调出弹性禁投池 |

- 后端 `editPoolRelation`（`@Transactional`）：**全量替换**——先审计+逻辑删旧关系，再 `addRelations`（批量查名称快照，按 `RELATION_TYPES` 固定顺序逐条 insert，`relation_pool_name` 存快照名，`sort_order` 从 1 递增）；自动规则同样全量替换（auto_in/auto_out，下标对齐取 descs）。
- 前端配置：9 张关系卡片，点击「选择」打开关系池选择弹窗（深拷贝主树、预填已选、过滤不可选节点）。可选性判断 `isPoolPickerNodeSelectable`：**排除当前池本身 + 排除有子节点的父节点（只允许选叶子池）**。关系池 chip 显示面包屑，可单独移除。
- 自动规则配置：点击「选择」打开定时任务选择弹窗（左侧表格多选全部 `sys_scheduled_task`，列：任务名称、任务说明；右侧已选列表），确认后写回 `autoInRuleIds/Descs` 或 `autoOutRuleIds/Descs`。`rule_id` 存定时任务主键，`task_code` 由后端按 id 回填，desc 为任务名称快照。绑定后，对应自动调库任务扫描该池，并与任务扩展参数 `poolIds` 取并集。

### 3.6 流程绑定

每个投资池可绑定 **6 个审批流程**（存储为快照三列）：

| 字段 | 用途 |
|---|---|
| `in_flow_id/key/name` | 标准调入审批流程 |
| `out_flow_id/key/name` | 标准调出审批流程 |
| `simple_in_flow_id/key/name` | 简易调入流程 |
| `simple_out_flow_id/key/name` | 简易调出流程 |
| `batch_in_flow_id/key/name` | 批量调入流程 |
| `batch_out_flow_id/key/name` | 批量调出流程 |

- 流程下拉来源：前端实际调 `/api/v1/flows/queryFlowList`（流程定义模块）。Controller 里的 `queryFlowOptionList` 接口仅后端定义、前端未直接使用。
- 研报限制：`in_report_restriction`/`out_report_restriction`（none/any/internal），与流程同属基础配置。
- 其他材料限制：`in_material_restriction`/`out_material_restriction`（none/any/internal），与研报限制同属基础配置，但调库校验不走 6 个月入池报告豁免。

### 3.7 权限配置

- 路径：`POST /api/v1/investmentPool/editPoolPermission`
- 请求体：`{id, permissions:List<PoolPermissionBo>{permissionType, handlerType, handlerId, handlerName}, operatorId?}`

**权限类型**（3 种）：`viewable` 可查看 / `adjustable` 可调整 / `excel_importable` 可 Excel 导入。
**主体类型**（2 种）：`role` 角色（橙色 tag）/ `user` 人员（蓝色 tag）。

- 后端 `editPoolPermission`（`@Transactional`）：全量替换——审计+逻辑删旧权限，再逐条 `addPermission` + 审计，存 `handler_name` 快照。
- 前端：权限人员选择弹窗（左侧角色树 `show-checkbox`/`check-strictly`/可「显示全部人员」，右侧人员表格搜索+多选）。前端 `permissionType` 用驼峰（excelImportable），写入时映射成数据库下划线（excel_importable）。
- 人员/角色下拉：
  - `/queryRoleList`：查 `t_sys_role WHERE enable=1`，返回 `RoleDto{id, roleName, parentId, sortOrder}`，前端 `buildRoleTree` 组装角色树。
  - `/queryUserList`：`{roleId?, keyword?}`，`LEFT JOIN t_sys_user_role + t_sys_role`，`GROUP_CONCAT` 拼角色名（、分隔），支持按 `roleIds`（递归子角色）和 keyword 过滤。

### 3.8 关键校验汇总

| 校验点 | 行为 |
|---|---|
| 顶级池名称/类型非空 | `BizException` |
| 模板池存在 | `模板投资池不存在` / `配置模板不存在` |
| 子池 parentId/名称非空、父池存在 | `BizException` |
| 详情/编辑/删除 id 非空、池存在 | `投资池 ID 不能为空` / `投资池不存在` |
| 子池类型强制继承父池 | 不读 req |
| 子池层级 = 父层级+1 | 自动计算 |
| 关系池可选性（前端） | 排除当前池 + 排除父节点（只选叶子） |
| 自动规则空值过滤 | ruleId==null && desc 为空时跳过 |

---

## 4. 接口清单

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `queryPoolList` | `{}`（req 被忽略） | `List<InvestmentPoolDto>` | 查全量投资池平铺列表，前端组装树 |
| `queryPoolDetail` | `{id}` | `InvestmentPoolDto`（含 relationPoolIds/autoIn(out)RuleIds/Descs/permissions） | 查单池详情 |
| `editPoolConfig` | id, poolName, poolCode, poolCategory, poolType, marketCodes, varietyCodes, hsPoolName, inFlow, outFlow, simpleInFlow, simpleOutFlow, batchInFlow, batchOutFlow, inReportRestriction, outReportRestriction, maxCapacity, lockFlag, frozenPeriodIn, outerSort, innerSort, description, operatorId | `InvestmentPoolDto` | 保存基础配置（含大类与类型） |
| `editPoolRelation` | id, relationPoolIds(Map), autoInRuleIds, autoInRuleDescs, autoOutRuleIds, autoOutRuleDescs, operatorId | `InvestmentPoolDto` | 全量替换关系配置（9 关系 + 自动规则） |
| `addRootPool` | poolName, poolCode, poolCategory, poolType, outerSort?, templatePoolId?, operatorId? | `InvestmentPoolDto` | 新增顶级池 |
| `addChildPool` | parentId, poolName, poolCode, innerSort?, templatePoolId?, inheritParentConfig?, operatorId? | `InvestmentPoolDto` | 新增子池 |
| `deletePoolNode` | id, operatorId? | `InvestmentPoolDto`（删除前的池） | 递归级联删除节点及全部后代 + 关系/规则/权限 |
| `queryFlowOptionList` | `{}` | `List<FlowOptionDto>` | 查启用流程下拉（前端实际用 `/flows/queryFlowList`） |
| `addSeedPoolList` | operatorId? | `List<InvestmentPoolDto>` | 初始化种子数据（幂等） |
| `queryRoleList` | `{}` | `List<RoleDto>` | 查启用角色 |
| `queryUserList` | roleId?, keyword? | `List<UserDto>` | 查人员（按角色树递归 + 关键字） |
| `editPoolPermission` | id, permissions, operatorId? | `InvestmentPoolDto` | 全量替换权限配置 |

> 路径均带前缀 `/api/v1/investmentPool`。另：前端 `created` 还调用流程定义模块 `/api/v1/flows/queryFlowList` 和定时任务模块 `/api/v1/scheduledTask/queryTaskList`。

---

## 5. 关键数据库表

来源 `rrs_pool_init_schema.sql`。每业务表配同结构 `_evt` 审计表（增 `evt_id/opter_id/opt_time/oprt_type`，oprt_type 存英文：INSERT/UPDATE/DELETE）。逻辑删除 `is_deleted TINYINT(1)`。

### 5.1 `ip_investment_pool`（投资池主表）

关键字段：`id, parent_id, pool_code, pool_name, pool_type, pool_category, pool_level, market_codes(JSON), variety_codes(JSON), hs_pool_name, 6×3 流程快照列, in/out_report_restriction(none/any/internal), max_capacity, lock_flag, frozen_period_in, outer_sort, inner_sort, description, status(enabled/disabled), is_deleted, crte_time/updt_time`。

`pool_category` 枚举（dict.js `DICT_POOL_CATEGORY` / `PoolCategory`）：bond=债券 / stock=股票 / fund=基金（详见 §2.4）。

`pool_type` 枚举（dict.js `DICT_POOL_TYPE` / `PoolType`）：credit_bond / offshore_bond / convertible_bond / bond_product / special_account / stock / stock_product / fund / forbidden / observe / blacklist / restricted / whitelist / crmw / other（详见 §2.4）。
`status` 枚举：enabled=启用 / disabled=停用。
`variety_codes`：JSON 数组，元素取值 `dict_security_type.category_type`（演示数据去重大类）：bond=债券 / stock=股票 / fund=基金 / company=公司主体 / index=指数 / warrant=权证 / trust=信托 / private_wealth=私募理财 / unknown=未知；调库时与证券经字典映射后的 `categoryType` 比对。

### 5.2 `ip_pool_relation`（投资池关系表）

`id, pool_id, relation_type(source/in_restrict/out_restrict/in_linked/out_linked/in_mutex/out_mutex/in_soft_restrict/out_soft_restrict), relation_pool_id, relation_pool_name(快照), sort_order, remark, is_deleted`。

### 5.3 `ip_pool_auto_rule`（自动调入调出定时任务绑定表）

`id, pool_id, rule_type(auto_in/auto_out), rule_id（sys_scheduled_task.id）, task_code, rule_desc（任务名称快照）, is_deleted`。自动调库任务按 `task_code + rule_type` 查出绑定池，与扩展参数 `poolIds` 取并集后扫描。

### 5.4 `ip_pool_permission`（投资池权限配置表）

`id, pool_id, permission_type(viewable/adjustable/excel_importable), handler_type(role/user), handler_id, handler_name(快照), is_deleted`。

### 5.5 辅助表

- `t_sys_role`（角色/部门表）：`id, name, parent_id, sort_order, enable`，树形结构。
- `t_sys_user`（人员表）：`id, name, user_name(拼音), dr`。
- `t_sys_user_role`（人员角色关联表）：`user_id, role_id, dr`，多对多。
- `wf_flow_definition`（流程定义表）：被 `queryFlowOptionList` 引用（`status='active'`）。

### 5.6 审计表（7 张 `_evt` 表）

所有写操作遵循「先写审计表，再改主表」或「改主表后写审计」模式。`opter_id` 来自 `req.operatorId`，缺省 `"system"`（前端所有调用硬编码 `operatorId:'system'`，未接入真实登录用户）。

---

## 6. 关键校验与约束

### 6.1 删除约束

- **递归级联删除**：`collectDescendantPoolIds` 递归收集当前节点+全部后代，批量逻辑删除。
- **关系双向清理**：既删 `pool_id IN (deleteIds)`（池作为主池），也删 `relation_pool_id IN (deleteIds)`（池被其他池引用），避免悬挂引用。自动规则、权限按 `pool_id IN (deleteIds)` 清理。
- **删除前审计**：所有删除先 `addXxxEventByXxxIds(DELETE)` 写审计，再逻辑删除。
- ⚠️ **删除不检查业务引用**：`deletePoolNode` **不检查**该池是否被进行中的调库申请（`ip_adjust_log`/`ip_pool_status`）引用。删除仅清理投资池自身关系/规则/权限，其他模块若持有 `pool_id` 引用，删除后可能产生数据不一致（潜在风险点）。
- 逻辑删除 `is_deleted=1`，产品层面不可恢复，前端二次确认。

### 6.2 启停影响

- `status` 枚举 enabled/disabled，新增池默认 `status='enabled'`。
- **当前页面无启停操作入口**：`editPoolConfig` 的 `buildPoolForEdit` 不更新 status，前端 `baseForm` 无 status 控件，详情页只硬编码显示「启用」徽章。
- 后端查询大多不按 status 过滤（只按 `is_deleted=0`），停用的池仍出现在树中、仍可被选为关系池/模板池。
- 启停的实际影响在消费方（如 `SecurityPoolAdjustService` 发起调整时校验目标池状态）。

### 6.3 父子池约束

- 顶级池 `parentId=null`、`poolLevel=1`；子池 `parentId=父.id`、`poolLevel=父.level+1`。
- 子池 `poolType` **强制继承父池**，不读请求参数。
- 子池 `outerSort` 继承父池，`innerSort` 默认取父下最大+1。
- `poolCode` 自动生成：顶级=`poolType+"_root_"+时间戳`；子级=`父.poolCode+"_child_"+时间戳`。
- **无层级深度限制**；**无同名校验**（新增/编辑都不校验同父下 poolName 重复）。

### 6.4 容量与排序

- `maxCapacity`：表字段保留但已停用，前端不再展示，后端不再进行最大上限数量校验。
- `outerSort`/`innerSort`：前端 `:min="0" :max="9999"`，新增未传则自动取最大+1。
- 排序用于树展示顺序。

### 6.5 跨模块引用

投资池 Mapper 的以下方法被其他业务模块直接调用（投资池是基础数据，被多方依赖）：
- `queryMutexRelationList`（查 in_mutex+out_mutex）→ `SecurityPoolAdjustService` 调整时校验互斥池。
- `queryUserRoleIdList` + `queryPermissionListByType("adjustable")` → `SecurityPoolAdjustService` 校验当前用户对目标池的 adjustable 权限。
- `queryPoolBoList` / `queryPoolFullNameMap`（递归 CTE 拼全路径名）→ 各查询/调整模块取池基础信息与全路径名。

**意味着**：投资池删除/改名/改关系会直接影响证券池调整、禁投池查询、主体池查询等模块。但 `deletePoolNode` 不检查这些消费方的在途数据，是主要风险点。

### 6.6 事务边界

所有写操作 Service 方法均 `@Transactional(rollbackFor=Exception.class)`：`editPoolConfig`、`editPoolRelation`、`addRootPool`、`addChildPool`、`deletePoolNode`、`editPoolPermission`、`addSeedPoolList`。任一步骤抛异常全部回滚。

### 6.7 种子数据初始化

`addSeedPoolList` 幂等：`queryPoolTotalCount > 0` 直接返回现有列表。首次初始化仅创建信用债大库+一~五级库、境外债库、转债库、CRMW 根池。完整树（含公司股票库、转债产品库、股票产品库 A/H 股、公司港股库、公司基金库、基金产品库、专户债券产品库）以 `sql/rrs_pool_init_demo_data.sql` 为准；转债产品库 `outer_sort=7`、专户债券产品库 `outer_sort=8`，依次紧挨信用债大库(new)（`outer_sort=9`）之上。股票/股票产品树绑 `stock:*` 一般/快速/批量入出库流程，基金树绑 `fund:*` 对应流程，与债券流程分开。该接口前端未调用，供首次部署/测试手动调用。

## 7. 验收标准

- 树节点新增、配置、移动和删除后前后端结构一致。
- 关系/规则/权限全量替换后与详情查询结果一致。
- 删除节点级联清理关系/规则/权限，不产生悬挂引用。
- `InvestmentPoolApiTest` 覆盖维护、配置和选项业务线。

## 8. 关键源码索引

- 前端：`znty-rrs-ui/investment_pool.html`（树 `loadPoolTree`/`buildPoolTree`、基础配置 `handleSaveBase`、关系配置 `handleSaveRelation`/`openPoolTreePicker`、权限 `handleSavePermission`/`handleConfirmPermissionDialog`、删除 `handleDeletePool`）
- dict.js：`DICT_POOL_TYPE`、`DICT_POOL_LEVEL`、`DICT_POOL_STATUS`、`DICT_POOL_RELATION_TYPE`、`DICT_POOL_PERMISSION_TYPE`、`DICT_PERMISSION_HANDLER_TYPE`、`DICT_AUTO_RULE_TYPE`、`DICT_REPORT_RESTRICTION`
- Controller：`InvestmentPoolController.java`
- Service：`InvestmentPoolService.java`（`queryPoolList/Detail`、`addRootPool`、`addChildPool`、`editPoolConfig`、`editPoolRelation`、`editPoolPermission`、`deletePoolNode`、`syncNormalized`、`fillRelationConfig`/`fillAutoRuleConfig`/`fillPermissionConfig`）
- Mapper：`InvestmentPoolMapper.xml`
- 实体：`InvestmentPoolReq`、`InvestmentPoolDto`、`InvestmentPoolBo`、`PoolPermissionBo`、`FlowOptionDto`、`RoleDto`、`UserDto`
- SQL：`sql/rrs_pool_init_schema.sql`、`sql/rrs_pool_init_demo_data.sql`
