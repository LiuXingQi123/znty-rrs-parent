# 主体池查询需求说明

> 前端页面：`company_pool_query.html`（发行主体池查询）
> 后端前缀：`/api/v1/companyPoolQuery`、`/api/v1/common`
> 角色定位：信用研究、投资和风控人员从发行主体维度查询主体在各投资池中的准入状态，辅助主体风险和投资限额管理。

---

## 0. 关键现状（数据来源）

**主体池不是按 issuer 聚合证券池状态而来，而是独立表 `ip_pool_status` 中 `security_type` 属于 `dict_security_type.category_type='company'` 的记录**。

核心机制：
1. `ip_pool_status` 是证券池与主体池**共用**的「当前在池状态表」，字段同时承载债券证券和公司主体两类记录。
2. 主体与证券的区分靠 `dict_security_type.category_type`。演示数据去重大类：bond=债券 / stock=股票 / fund=基金 / company=公司主体 / index=指数 / warrant=权证 / trust=信托 / private_wealth=私募理财 / unknown=未知；`category_type='company'` 的记录即「公司主体」类型。
3. **「主体」被当作一种伪证券登记入池**：`ip_pool_status` 中主体记录的 `security_code` 存主体代码（如 `C10001`）、`security_short_name` 存主体名称。DTO 把 `security_short_name` 映射为「主体名称」、`security_code` 映射为「主体代码」。
4. **仅展示已生效状态**：`ips.audit_status='20'`（审批通过），即只看「当前在池」的主体。
5. **没有 GROUP BY、没有 issuer 聚合**：一个主体进入多个池会产生多条 `ip_pool_status` 记录，每条独立展示。

---

## 1. 页面概览与初始化

根容器 `#company_pool_query`，布局：顶栏（图标 +「主体池查询」+ 系统名 + 当天日期）+ 列表区（搜索面板 + 表格卡片含分页）。

**初始化**（`mounted`）：
1. `axios.defaults.baseURL = 'http://localhost:18090'`
2. `loadPoolTree()` — 加载投资池树
3. `loadList()` — 首次加载主体池列表（无筛选，第 1 页 20 条）

表格列：序号、主体名称（`securityShortName`）、主体代码（`securityCode`）、调整人（`adjusterName`）、入池时间（`entryTime`，`YYYY-MM-DD HH:mm`）、投资池名称（`targetPoolName`）。主体名称/主体代码绑定 `@click="openForbiddenPoolAdjustDetail(row)"`，工作台内新开禁投池主体详情页签。

总数徽标文案「共 X 个主体」。

### 1.1 跳转详情

`openForbiddenPoolAdjustDetail(row)`：拼 `companyCode`（取 `securityCode` 或 `companyCode`）/`targetPoolId`/`adjustLogId`（状态表 `adjust_log_id`）/`adjustBatchNo`/`entryMode=view`。工作台内 `RrsWorkbench.openDetailTab`（键含主体代码 + 记录 ID + 批次），进 `forbidden_pool_adjust_detail.html`；脱离工作台回退 `location.href`。**不要**套用证券详情页 `security_pool_adjust_detail.html`。

---

## 2. 筛选项与查询逻辑

### 2.1 筛选项

| 控件 | 字段 | 说明 |
|---|---|---|
| 投资池选择器（popover + tree，多选） | `poolIds` | 父节点禁用，仅叶子可选；`check-strictly` |
| 主体代码（文本输入） | `companyCode` | 前缀匹配，回车查询 |
| 主体名称（文本输入） | `companyName` | 按当前在池状态快照的主体名称模糊查询，回车查询 |
| 统一社会信用代码（文本输入） | `registerNumber` | 按 `security_code` 关联 `ais_inv_ods.wind_compintroduction.REGISTERNUMBER` 前缀匹配，回车查询；列表同步展示该列 |
| 入池时间范围（daterange） | `entryTimeRange` | `value-format='yyyy-MM-dd'` |
| 调整人（文本输入） | `adjusterName` | 模糊，回车查询 |
| 查询 / 重置 | — | 查询重置页码为 1；重置清空全部条件并清树勾选 |

投资池树加载：`loadPoolTree()` → `POST /api/v1/common/queryPoolTreeList`（body 含 `permissionType=viewable`、`includePoolCodes`：`forbidden_root` 债券禁止库、`observe_root` 观察池、`pledge_blacklist_root` 黑名单质押库、`key_watch_list_root` 重点观察名单，以及 `includeSubtreePoolCodes`：`bond_product1_root` 债券产品库1及其全部子池）→ 扁平节点列表，前端 `buildPoolTree` 按 `parentId` 组装嵌套树，每节点计算 `fullPath`。树默认收起。`handlePoolTreeConfirm` 合并 `getCheckedKeys()` 与 `getHalfCheckedKeys()` 一并放入 `poolIds`。

### 2.2 查询接口

- 路径：`POST /api/v1/companyPoolQuery/queryCompanyPoolPage`
- 导出：`POST /api/v1/companyPoolQuery/exportCompanyPoolExcel`（同筛选、不分页；列与页面一致，统一社会信用代码经筛选生效但导出模板暂不含该列）
- 请求体（`CompanyPoolQueryReq`）：
  ```json
  { "poolIds": [2,3] | null, "companyCode": "C100" | null, "companyName": "交投" | null,
    "entryTimeStart": "2026-05-01 00:00:00" | null, "entryTimeEnd": "2026-05-31 23:59:59" | null,
    "adjusterName": "管理" | null, "pageIndex": 1, "pageSize": 10 }
  ```
  前端将日期范围补全为 `起 00:00:00`/`止 23:59:59`；`poolIds` 为空数组时传 null。
- 后端 `CompanyPoolQueryService`：`PageHelper.startPage` 分页；`queryCompanyPoolPage` SQL；`fillPoolFullName`（用投资池全路径名覆盖 `targetPoolName`）；返回 `PageResult`。
- 返回 `PageResult<CompanyPoolQueryDto>`（`id, securityShortName(主体名称), securityCode(主体代码), adjusterName, entryTime, targetPoolName, targetPoolId, adjustLogId, adjustBatchNo`）。

### 2.3 分页

`pageIndex` 默认 1、`pageSize` 默认 10，可选 `[10,20,50,100]`；后端 `PageRequest.getPageSize()` 硬上限 4000。`handleSizeChange` 同时重置到第 1 页。排序 `entry_time DESC, id DESC`。

---

## 3. 关键校验与可见数据范围

- **可见范围** = `ip_pool_status` 中 `is_deleted=0` 且 `audit_status='20'` 且 `security_type` 属于 `category_type='company'` 的记录。无角色/用户级数据权限过滤（无「我的主体池」概念）。
- 筛选条件全部可选；`poolIds` 为空时不过滤投资池；`companyCode`/`registerNumber` 走 `LIKE CONCAT(?, '%')`；`registerNumber` 按 `COMP_ID` 关联 `ais_inv_ods.wind_compintroduction` 后匹配 `REGISTERNUMBER`；`companyName`/`adjusterName` 走 `LIKE CONCAT('%', ?, '%')`。
- 时间范围：`entry_time >= start` 且 `entry_time <= end`，前端补秒。
- `pageSize` 后端封顶 4000；`pageIndex` <1 自动归 1。
- 投资池树只返回 `is_deleted=0` 的池；已停用（`status='disabled'`）的池**仍会出现在树中**（SQL 未过滤 status）。

---

## 4. 接口清单

| 路径 | 请求体字段 | 返回结构 | 用途 |
|---|---|---|---|
| `common/queryPoolTreeList` | `permissionType=viewable`，`includePoolCodes` 为四个风险池编码，`includeSubtreePoolCodes` 为 `['bond_product1_root']` | `List<PoolTreeDto>{id, parentId, poolName, poolFullName, poolCode}` | 债券禁止库、观察池、黑名单质押库、重点观察名单及债券产品库1下全部子池（受权限裁剪），默认收起 |
| `companyPoolQuery/queryCompanyPoolPage` | poolIds, companyCode, entryTimeStart, entryTimeEnd, adjusterName, pageIndex, pageSize | `PageResult<CompanyPoolQueryDto>` | 主体池分页查询（仅 audit_status='20' 且 category_type='company'） |

> 路径均带前缀 `/api/v1/`。

---

## 5. 关键数据库表与查询逻辑

涉及表：
- `ip_pool_status`（投资池当前状态表）：主体池与证券池共用。
- `dict_security_type`（证券类型字典）：`security_type` + `category_type`（完整大类见上；演示数据口径）。主体池查询靠 `category_type='company'` 切分主体记录。
- `ip_investment_pool`（投资池主表）：提供 `pool_name`，并通过递归 CTE 生成 `pool_full_name`。

**核心 SQL**（`CompanyPoolQueryMapper.xml`）：
```sql
SELECT ips.id, ips.security_code, ips.security_short_name, ips.adjuster_name,
       ips.entry_time, ips.target_pool_id, p.pool_name AS target_pool_name
FROM ip_pool_status ips
INNER JOIN dict_security_type dst ON ips.security_type = dst.security_type
                                    AND dst.is_deleted = 0
                                    AND dst.category_type = 'company'
INNER JOIN ip_investment_pool p ON ips.target_pool_id = p.id
                                AND p.is_deleted = 0
WHERE ips.is_deleted = 0
  AND ips.audit_status = '20'
  ...动态条件
ORDER BY ips.entry_time DESC, ips.id DESC
```

要点：
- `INNER JOIN dict_security_type dst` 的 ON 条件同时限定 `dst.is_deleted=0` 和 `dst.category_type='company'`，确保只取有效的主体类型记录。
- `INNER JOIN ip_investment_pool p` 的 ON 条件限定 `p.is_deleted=0`，已删除投资池不进入当前主体池列表；Service 层 `fillPoolFullName` 再覆盖为完整路径名称。
- 无 GROUP BY、无聚合函数，每条 `ip_pool_status` 一行。
- Service 层 `fillPoolFullName` 用 `InvestmentPoolService.queryPoolFullNameMap()`（递归 CTE 拼 `父池名/子池名` 全路径）按 `targetPoolId` 覆盖为全路径名称。

---

## 6. 与证券池查询的区别

| 维度 | 主体池查询 | 证券池查询（SecurityPoolQuery） |
|---|---|---|
| category_type 过滤 | `='company'`（INNER JOIN dict） | 不过滤，全部证券类型 |
| 关联 rrs_securityinfo | 否 | 是（取 issuer/评级/到期/票面/全称等） |
| 字段口径 | `security_short_name`→主体名称 | `security_short_name`→证券简称，另带 `issuer` |
| 证券状态筛选 | 无 | 有（active/matured，按证券主档状态筛选） |
| 发行主体筛选 | 无 | 有（issuer LIKE） |
| 证券类型筛选 | 无 | 有（securityType 精确 + 下拉接口） |
| 「我的」过滤 | 无 | 有（mySecurities + currentUserId，联 my_security_pool） |
| 收藏功能 | 无 | 有 |

核心区别：主体池 = 证券池的「主体子集」视图。两者**共用同一物理表** `ip_pool_status`，区别仅在 SQL 是否 JOIN `dict_security_type` 并限定 `category_type='company'`。主体被当作一类 `security_type='company'` 的伪证券登记入池。主体池是简化版：不联 `rrs_securityinfo`（主体没有到期日/票面利率等债券属性），因此没有证券状态、发行主体、证券类型、收藏等筛选。

## 7. 验收标准

- 主体关键字和投资池组合筛选正确，只返回当前在池（audit_status='20'）的主体。
- 投资池名称显示全路径。
- `CompanyPoolQueryApiTest` 覆盖页面全部接口。

## 8. 关键源码索引

- 前端：`znty-rrs-ui/pages/company_pool_query.html`（`loadPoolTree`/`buildPoolTree`、`loadList`、`handlePoolTreeConfirm`、`openForbiddenPoolAdjustDetail`）
- Controller：`CompanyPoolQueryController.java`、`CommonController.java`
- Service：`CompanyPoolQueryService.java`（`queryCompanyPoolPage`、`fillPoolFullName`）、`InvestmentPoolService.java`（`queryPoolFullNameMap`）
- Mapper：`CompanyPoolQueryMapper.xml`、`CommonMapper.xml`
- 实体：`CompanyPoolQueryReq`、`CompanyPoolQueryDto`、`PoolTreeDto`
- SQL：`sql/rrs_security_pool_adjust_schema.sql`（ip_pool_status）、`sql/rrs_dict_schema.sql`（dict_security_type）、`sql/rrs_pool_init_schema.sql`
