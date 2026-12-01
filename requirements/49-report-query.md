# 49 研报查询

## 页面与数据

- 入口为「债券研究 → 研报查询」，对应 `pages/report_query.html`
- 默认查询 `rrs_report_in` 的所有有效记录。筛选顺序为报告标题、作者、报告类型、证券类型、证券代码、主体代码、创建日期。报告标题和作者按包含匹配，报告类型可多选并匹配任意一个，证券类型按证券大类单选并精确匹配，证券代码和主体代码按前缀匹配，创建日期按范围筛选
- 报告类型默认显示债券入库报告、债券出库报告和其他报告。证券类型默认显示债券、主体和其他。两套字典均以每一项的 `showInFilter` 控制是否显示在筛选框，表格使用完整字典
- 通过 `sys_attachment.main_id` 关联报告 ID，读取 `table_name=rrs_report_in` 且未删除的全部附件，覆盖手工上传后关联到研报的附件
- 每个有效附件展开为一行，分页和总数按展开后的行计算。无有效附件的研报保留一行，附件字段为空
- 按报告创建时间倒序、报告 ID 倒序、同报告下的附件 ID 正序展示

## 下载

- 有附件的行可勾选，翻页保留已选附件，重新查询或重置后清空
- 点击附件名称可直接下载该文件。勾选后可点击「重置」右侧的「下载附件」
- 一个附件下载原文件，多个附件下载为 `研报附件_yyyyMMdd.zip`，日期取北京时间的下载当天。ZIP 中的同名附件在扩展名前加编号
- 下载时按附件 ID 重新校验有效性。任一所选附件失效或文件读取失败时，返回失败提示
- 附件记录存在但文件缺失时，提示报告标题、附件名称和附件 ID。批量下载会指出缺失的具体附件

## 接口

| 路径 | 请求 | 响应 |
|---|---|---|
| `POST /api/v1/reportQuery/queryReportPage` | `reportTitle`、`authorName`、`reportTypes`（类型编码列表）、`securityType`（证券大类编码）、`securityCode`、`companyCode`、`crteTimeStart`、`crteTimeEnd`、`pageIndex`、`pageSize` | `PageResult<ReportQueryRowDto>`，每行返回报告信息和对应附件字段 |
| `POST /api/v1/reportQuery/downloadAttachments` | `attachmentIds`，选中的附件 ID 列表 | 单文件或 ZIP 的 Base64 字符串 |

日期条件使用 `yyyy-MM-dd`，包含开始和结束日期。
