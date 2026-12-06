# 49 研报查询

## 页面与数据

- 入口为「债券研究 → 研报查询」，对应 `pages/report_query.html`
- 查询 `rrs_report_in` 的有效记录，并按当前用户业务域权限（复用 `BusinessPermissionMapper.queryBusinessDomainList`）限制可见证券类型：
  - `bond`：债券（`bond`）、主体（`company`）、其他（`other`）
  - `fund`：基金（`fund`）、其他（`other`）
  - `stock`：股票（`stock`）、其他（`other`）
  - 管理员（用户 1）保留全部 3 个业务域，多业务域取并集，无业务域权限的用户返回空列表
- 筛选顺序为报告标题、作者、报告类型、证券类型、证券代码、主体代码、创建日期。报告标题和作者按包含匹配，报告类型可多选并匹配任意一个，证券类型按证券大类单选并精确匹配，证券代码和主体代码按前缀匹配，创建日期按范围筛选
- 页面初始化调用 `/api/v1/myMatters/queryBusinessDomainList` 获取用户业务域，动态联动「报告类型」和「证券类型」筛选下拉选项（仅展示有权限业务域对应的类型及其他），表格使用完整字典展示
- 通过 `sys_attachment.main_id` 关联报告 ID，读取 `table_name=rrs_report_in` 且未删除的全部附件，覆盖手工上传后关联到研报的附件
- 每个有效附件展开为一行，分页和总数按展开后的行计算。无有效附件的研报保留一行，附件字段为空
- 按报告创建时间倒序、报告 ID 倒序、同报告下的附件 ID 正序展示

## 下载

- 有附件的行可勾选，翻页保留已选附件，重新查询或重置后清空
- 点击附件名称可直接下载该文件。勾选后可点击「重置」右侧的「下载附件」
- 一个附件下载原文件，多个附件下载为 `研报附件_yyyyMMdd.zip`，日期取北京时间的下载当天。ZIP 中的同名附件在扩展名前加编号
- 下载时按当前用户业务域权限和附件 ID 重新校验有效性。无权限、任一所选附件失效、越权或文件读取失败时，返回失败提示
- 附件记录存在但文件缺失时，提示报告标题、附件名称和附件 ID。批量下载会指出缺失的具体附件

## 接口

| 路径 | 请求 | 响应 |
|---|---|---|
| `POST /api/v1/reportQuery/queryReportPage` | `currentUserId`、`reportTitle`、`authorName`、`reportTypes`（类型编码列表）、`securityType`（证券大类编码）、`securityCode`、`companyCode`、`crteTimeStart`、`crteTimeEnd`、`pageIndex`、`pageSize` | `PageResult<ReportQueryRowDto>`，每行返回报告信息和对应附件字段 |
| `POST /api/v1/reportQuery/downloadAttachments` | `currentUserId`、`attachmentIds`（选中的附件 ID 列表） | 单文件或 ZIP 的 Base64 字符串 |

日期条件使用 `yyyy-MM-dd`，包含开始和结束日期。
