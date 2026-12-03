# 股票池调整

页面 `pages/stock_pool_adjust.html`。以债券交互和业务约束为基准，按基金方式使用独立运行表。本页范围为单只股票调入/调出；股票批量调整见 [45](45-batch-stock-pool-adjust.md)。不提供 Excel 导入、临时代码、评级/分管维护。

## 页面与基础信息

股票检索支持代码、名称、行业、市场。选中股票后显示当前所在池和 15 项基础信息：股票简称、股票代码、所属行业、市场、昨收、最高、最低、平均、换手率、交易总量(手)、交易市值(万)、总股本(百万)、总市值(百万)、流通A股(百万)、A股市值(百万)。空值留白，零值显示 0。

沿用债券调入/调出选池、报告材料、校验确认及固定底部提交操作。默认 normalInbound / normalOutbound；可选池配置的 fastInbound / fastOutbound。流程 ID、key、发布版本必须与目标池配置一致，配置缺失/无效明确报错。

## 校验及提交

发起、提交及终审均要求股票主档为上市状态（`security_status = 'L'`）。服务同时校验股票品种、市场、投资池调整权限、容量、当前在池状态、重复申请、来源池、行业、联动/互斥、开放日、冻结期及报告。分管关系只用于查询，不能替代投资池权限。多个来源池采用 OR；当前已生效池和本组计划调入池可作为来源，在其他批次待审不能算已生效来源。

`grade_astrict` 空配置不限制；非空允许列表只接受 buy/overweight/neutral/underweight/sell，按最新有效评级校验，未评级/不匹配禁止调入，未知配置明确报错。提交与最终通过均重新校验。

使用 STOCK 批次：整组保存日志、提交时名称/行业/评级留痕和附件，再推进主项流程。一般流程创建股票待办；快速结束同样整组复核后落池。在事务中锁定股票主档，复核重复提交、目标池和容量。任何一项失败整组回滚。

## POST 接口 /api/v1/stockPoolAdjust

| 方法 | 用途 |
|---|---|
| queryStockPage | 股票分页，pageIndex/pageSize、stockCode/stockName/industryCode/marketCode |
| queryStockTypeList / queryIndustryList | 实际品种/行业选项 |
| queryStockDetail | stockCode，实时基础信息 |
| queryAdjustPoolList | stockCode/currentUserId，用户可调整的池及祖先 |
| queryStockPoolStatus | 当前有效池状态 |
| checkAdjust | stockCode/currentUserId/items，整组校验 |
| addAdjustLog | JSON 提交，stockCode/adjusterId/adjusterName/items |
| addAdjustLogWithFiles | multipart 的 request(JSON)、files、originalFileNameListJson |
| queryAdjustLogList / queryAdjustStepList | 记录/批次上下文 |

统一 ApiResponse；分页为 PageResult。附件分类 stock_report_hand / stock_report_in / stock_report_out，只绑定 `ip_adjust_log_stock`；复制报告校验报告存在、股票代码一致和股票品种，终审再次检查，审批通过后按债券方式沉淀内部报告。

数据脚本见 sql/stock/README.md；审核见 [44](44-stock-pool-adjust-approve-detail.md)。测试：StockPoolIntegrationTest、StockPoolApiTest、前端 tests/stock_pool.test.js。

股票池 Excel 导入为独立模块，四列模板与一般人工流程见 [46 股票池 Excel 导入](46-stock-pool-excel-import.md)。


## 报告与手工文件统一交互

报告库引用按 `sourceReportSource + sourceReportId` 聚合为一份报告入口，不直接铺开报告下的 PDF。点击报告标题在工作台新页签打开 `pages/report_detail.html`，展示元信息及该报告全部有效附件，逐个下载；手工上传文件仍点击直接下载。此规则用于申请、批量、审核与详情的报告/其他材料栏。最近信评报告自动回填携带完整附件列表；修改节点移除报告会删除本日志、本材料栏的全部关联。

`sys_attachment.source_attachment_id` 保存复制来源的报告库附件 ID，附件查询返回 `sourceAttachmentId/sourceReportId/sourceReportSource/sourceReportTitle`；基金代码转正继承关联时保留该来源。新增 `POST /api/v1/reports/queryReportDetail { reportId, source: internal|external }`，非法来源、无效 ID、不存在或已删除报告明确失败。

新环境通过更新后的原始附件 schema 初始化；存量升级使用 `sql/tool_report_source_upgrade.sql`（不加入初始化/重置执行）。仅修复唯一可定位来源，未定位项明确输出供核对，运行时不猜测归属。前端完整说明见 `docs/report-materials.html`。
