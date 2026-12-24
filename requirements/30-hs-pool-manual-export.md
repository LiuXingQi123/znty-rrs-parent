# 30 恒生格式手动导出

## 页面位置

- 菜单：研究管理 → 债券研究 → 恒生格式手动导出。
- 位于“临时代码管理”之后。
- 前端页面：`pages/hs_pool_manual_export.html`。

## 导出条件

| 字段 | 必填 | 说明 |
|---|---|---|
| 投资池 | 否 | 使用投资池树多选，树默认收起，仅可选择叶子池；未选择时导出全部叶子池 |
| 开始时间 | 是 | 精确到秒，格式 `yyyy-MM-dd HH:mm:ss`；增量模式作为时间窗口下界 |
| 结束时间 | 否 | 精确到秒；未填写时使用点击导出时的服务器当前时间 |
| 导出模式 | 是 | `increment`=增量，`full`=全量 |
| 仅未导出 | 否 | `onlyUnexported`，仅增量模式生效，默认 `false`；开启时主查询追加 `export_flag IS NULL OR export_flag <> 1` |
| 重复导出天数 | 否 | `repeatExportDays`，仅增量模式生效，默认 `14`；`>= 0` 时叠加近 N 天临时代码转正变动、新发债上市及 CRMW 在池记录，填负数关闭 |

结束时间不得早于开始时间。全量模式为保持页面条件统一仍要求开始时间，但数据范围以当前在池状态为准，不按时间过滤。

## 导出逻辑

- 全量模式复用 `HsPoolFullExcelExportService`：导出当前已生效的非主体证券和 CRMW；普通证券仅按主档状态判断到期并排除 `security_status = 'D'` 的记录；独立 CRMW 组合沿用原导出范围。
- 增量模式复用 `HsPoolIncrementExcelExportService` 的「1 主 + 3 重复导出」查询和工作簿格式：主查询按页面时间窗口 `[开始时间, 结束时间]` 过滤，并按 `onlyUnexported`（默认 `false`）决定是否追加 `export_flag IS NULL OR export_flag <> 1`；当 `repeatExportDays >= 0`（默认 `14`）时叠加临时代码转正变动、新发债上市（`list_date >= 今天-N天`）及 CRMW 在池记录并去重。**手动导出固定不修改 `export_flag`**。
- Sheet、表头、恒生市场编码、按实际代码市场输出、同名 Sheet 合并等规则与恒生池定时任务一致；市场名称列先按 `HsMarketCode` 映射基础市场编码，再按老系统恒生导出规则转为最终写入值：沪市 `1`、深市 `2`、港交所 `o`（`3 --> o`）、银行间 `5`（`4 --> 5`）、场外 `6`（`5 --> 6`）、北交所 `r`（`6 --> r`）、境外债 `400`、QDII 及其他市场 `99999`，市场缺失或未知时兜底输出 `0`、不阻断整份导出；证券代码去掉首个 `.` 及其后的市场后缀。
- 页面下载直接返回 Base64 `.xlsx`，不写服务器导出目录、不生成备份、不上传 FTP。

## 接口

`POST /api/v1/hsPoolManualExport/exportHsPoolExcel`

请求示例：

```json
{
  "poolIds": [15, 16],
  "startTime": "2026-08-01 00:00:00",
  "endTime": "2026-08-31 23:59:59",
  "exportMode": "increment"
}
```

返回 `CommonFileDto`：文件名、MIME 类型、文件大小和 Base64 文件内容。

恒生导出共用统一市场查询，正式证券直接读取主档 `market`（与 Wind `EXCHMARKET` 一致，银行间使用 NIB），临时代码读取登记市场；按实际状态/日志代码批量查询所属市场，不按同 ISIN 扩行；映射缺失、重复或不支持时报告具体代码。保留现有表头、恒生编码、去市场后缀和时间窗口规则。
