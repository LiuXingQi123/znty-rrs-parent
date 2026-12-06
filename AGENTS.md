# 后端开发规范（AGENTS.md）

> 适用项目：Spring Boot 2.7.x 后端项目（`znty-rrs-parent`）  
> 说明：本目录 `CLAUDE.md` 与 `AGENTS.md` 内容同步（仅文件名不同），修改时须两边同时更新。

> 仓库级总览（业务模块表、调库三链路、`audit_status` 状态机、常用命令、前端页面 ↔ 需求 ↔ 测试对照表）见上级 `../CLAUDE.md` / `../AGENTS.md`；数据库表设计与 SQL 生成规范见本目录 `CLAUDE_mysql.md` / `AGENTS_mysql.md`（与根目录同名文件应保持同步）。本文件聚焦后端编码约定与本工程内需跨多文件才能厘清的架构要点，不重复上级文档已有内容。

---

## 后端架构要点

### 包结构

- 根包 `com.znty.rrs`，子包：`controller` / `service` / `mapper` / `entity` / `common` / `exception`
- `entity/bo`：所有与表一一对应的 `Bo` **集中存放**（不按模块拆分）
- `Bo` 字段与对应数据库表字段一一对应，声明顺序与建表字段顺序保持一致；联表展示、计算结果等非表字段放在 `Dto`，不混入 `Bo`
- `entity/<模块>/`：`Dto` / `Req` 按业务模块分子包（如 `entity.flow`、`entity.scripttool`、`entity.securitypooladjust`）
- `common`：`ApiResponse` / `PageRequest` / `PageResult` + `enums/`（纯 code 风格 `getCode()`，不放中文 label；业务代码用 `枚举.XXX.getCode()` 替代字面量）
- Mapper XML 集中在 `src/main/resources/mapper/*.xml`（**扁平命名**，不按包拆分），由 `mybatis.mapper-locations: classpath*:mapper/**/*.xml` 扫描

### 异常 → 响应契约

- 业务错误一律抛 `BizException(message)`（`exception.BizException`，默认 code=400）
- `exception.ExceptionConfig`（`@RestControllerAdvice`）捕获后转 `ApiResponse.fail(message)`；`code` **仅写日志，不进入响应体**
- 系统异常统一返回 `系统繁忙，请稍后重试`
- 因此 Controller **无需 try/catch**，业务失败由 Service 抛 `BizException` 即可，前端按 `success=false` + `message` 处理

### ScriptTool 模块（开发演示环境工具，刻意例外）

`ScriptToolController` / `ScriptToolService`（`/api/v1/scriptTool/*`）用于在线执行建表 / Demo / 清空脚本，**故意不遵循「每模块三类 + 走 Mapper」约定**，改动时须意识到这是设计上的例外：

- Service 直接注入 `javax.sql.DataSource` 执行白名单 SQL 文件，**无 Mapper / 无 XML** —— 不要以「补齐分层」为由改造
- 仅执行 `sql/` 目录下固定文件名白名单（`querySchemaFiles()` / `queryDemoFiles()`）和固定 `TRUNCATE` 语句，**绝不**接收前端传入的任意 SQL
- 用 `AtomicBoolean running` 做互斥，禁止并发执行
- 危险操作需前端回传与 `taskCode` 一致的 `confirmText` 二次确认
- SQL 文件有固定执行顺序（schema 先于 demo），改 `sql/` 目录文件名时**必须同步** `ScriptToolService` 内的白名单
- 数据初始化任务：`INIT_SCHEMA` / `INIT_DEMO` / `RESET_ALL` 仅主库业务脚本（排除 AIS 与外部导入表）；外部导入表走 `INIT_EXTERNAL_IMPORT_SCHEMA` / `INIT_EXTERNAL_IMPORT_DEMO`；AIS 走 `INIT_AIS_SCHEMA` / `INIT_AIS_DEMO`
- 分类批量初始化：`INIT_BOND_SCHEMA` / `INIT_BOND_DEMO` 包含通用业务与外部证券基础信息，排除 AIS、基金和股票专属脚本；基金/股票沿用各自独立任务。`INIT_ALL_SCHEMA` / `INIT_ALL_DEMO` 覆盖三个库全部注册脚本，公共脚本先于基金和股票，避免股票附件表缺失或自选数据被覆盖；不改变旧批次范围。
- 调库信息快照：`rrs_adjust_snapshot_schema.sql`（`ip_adjust_security_snapshot` / `_crmw`）须注册进 schema 清单、可清空组与 `CLEAR_ADJUST_FLOW`；两类快照随 `rrs_security_pool_adjust_demo_data.sql` 逐笔灌入，不再属于 unseeded
- 写操作审计：`rrs_script_tool_schema.sql` → `sys_script_tool_run_log`；执行类接口结束后尽力落库；`queryScriptToolRunLogList` 供前端「执行审计」页
- 配置项：`rrs.script.sql-path`（默认 `sql`，相对 `user.dir`）；`rrs.script.enabled`（默认 `true`，生产请设 `false` 或 `RRS_SCRIPT_ENABLED=false`，写操作全部拒绝；前端工作台可整组隐藏脚本工具菜单）

### 数据库与 SQL 脚本

- 主库 `znty_rrs`，另有独立库 `ais_inv_analysis`（AIS 投资分析：用户 / 角色 / 主体评级，ScriptTool 同时管理）与 `ais_inv_ods`（Wind 外部源只读：发行人 `wind_cbondissuer` / 主体评级 `wind_cbondissuerrating`，评级下调校验跨库查询）
- `sql/` 下按模块成对存放 `rrs_<模块>_schema.sql`（建表）+ `rrs_<模块>_demo_data.sql`（演示数据）
- **外部导入表**（当前含 `rrs_securityinfo`）：`rrs_external_import_schema.sql` / `rrs_external_import_demo_data.sql`，与调库运行态脚本解耦，不随主库批量初始化执行
- AIS 库：`ais_inv_analysis_*`、`ais_inv_ods_*` 前缀
- AIS 表的表名、字段名及结构严格沿用用户对应截图与明确补充要求；除非用户主动要求，禁止额外补充任何字段（含 `id`、创建时间、修改时间），亦不擅自增加主键、索引或事件表；优先适用 mysql 专项规范中的「AIS 外部源表例外」。
- 建表 / 写 SQL 前先查本目录 `CLAUDE_mysql.md` / `AGENTS_mysql.md`（数据库表设计规范，二者同步；与根目录同名文件应一并更新）

---

## 技术栈

| 技术 | 版本 |
|------|------|
| Spring Boot | 2.7.18 |
| Java | 1.8 |
| Maven | — |
| MyBatis（mybatis-spring-boot-starter） | 2.3.2 |
| MySQL（mysql-connector-j） | 由 Spring Boot 管理 |
| PageHelper（pagehelper-spring-boot-starter） | 1.4.7 |
| H2 | 2.3.232（test） |
| Lombok | 1.18.38 |
| QLExpress | 3.3.4 |

> ⚠️ 如需引入上述以外的第三方库，须主动询问用户并经确认后方可使用，**不得擅自引入**。

---

## 接口规范

- 统一使用 `POST`，禁止使用 GET / PUT / DELETE
- 路径前缀：`/api/v1/`
- URL 路径段使用 camelCase（如 `/api/v1/testCases`），禁止 kebab-case（如 `/api/v1/test-cases`）
- 入参统一用 `@RequestBody XxxReq req`，禁止使用 `@RequestParam` / `@PathVariable`
- 所有接口统一返回 `ApiResponse<T>`，分页接口数据字段使用 `PageResult<T>`

---

## 工程分层

- 依赖注入统一使用 `@Resource`（`import javax.annotation.Resource;`），不使用 `@Autowired`

每个业务模块只允许创建三个类：

```
Controller   ── 接收请求，调用 Service，返回响应，不写业务逻辑
Service      ── 业务逻辑处理，调用 Mapper
Mapper       ── 数据库操作接口，对应 XML
```

实体后缀规则：

| 后缀 | 用途 |
|------|------|
| `Bo` | 与数据库表一一对应的实体 |
| `Dto` | 返回给前端的数据传输对象（1~3 个） |
| `Req` | 接收前端请求参数的对象（1~3 个） |

---

## 命名规范

**方法名 = 动词前缀 + 功能描述**，禁止单独使用前缀。

| 场景 | 前缀 | 结尾要求 | 示例 |
|------|------|----------|------|
| 分页查询 | `query` | `Page` | `queryFlowPage` |
| 列表查询 | `query` | `List` | `queryFlowList` |
| 新增 | `add` | 功能描述 | `addFlow` |
| 编辑 | `edit` | 功能描述 | `editFlow` |
| 删除 | `delete` | 功能描述 | `deleteFlow` |

- 禁止 `PageList` / `ListPage` 混合写法
- 禁止 `add()`、`query()` 等无功能描述的命名
- 主键字段统一使用 `Long` 类型
- 时间字段统一使用 `Date`；显式标注时使用 `@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")`
- 类名使用 PascalCase + 后缀（`FlowBo`、`FlowDto`、`FlowReq`）
- 方法名、字段名使用 camelCase
- **禁止正文写全限定类名**：类型引用统一文件顶部 `import` + 简单类名（如 `BigDecimal`、`AdjustSharedData`），禁止在方法体/签名中写 `java.math.BigDecimal`、`com.znty.rrs.entity.xxx.Foo` 等。同名类冲突时优先拆到不同类/测试文件各自 import；确需同文件并存时才允许其中一方保留全限定名。反射用字符串类名、`package`/`import` 语句、JavaDoc `{@link}` 除外

---

## 注释规范

- **表达**：使用中文大白话，简单易懂，讲清楚做什么、为什么这样做，不堆术语
- **编号**：多步骤说明按实际执行顺序使用 `1.`、`2.`、`3.`、`4.`… 连续编号，一条说明一个步骤；方法内部的多步骤注释也按此编号，不为凑数量拆分步骤
- **标点**：注释正文、步骤及 `@param` / `@return` 说明末尾不加句号
- **Javadoc 排版**：用空行分隔用途、业务说明、执行顺序和标签。步骤用连续编号，正文用普通段落。禁用 `<p>`、`<br>`、`<ol>`、`<ul>`、`<li>`、`<b>` 等排版标签及以 `-` 开头的项目符号
- **类**：首行说明类的主要职责。Controller 类、实体类（含内部类）和 Mapper 接口使用多行 Javadoc，只有一句说明时也将 `/**`、正文和 `*/` 分行书写。Service 及同包辅助类见下方模板
- **字段**：`/** 字段说明 */`，**必须保留**（如 `/** 证券池批量调整数据访问组件 */` 紧邻 `private BatchSecurityPoolAdjustMapper batchSecurityPoolAdjustMapper;`），禁止以“字面翻译型注释”为由删除；判断特征：注释描述的是该字段的用途/类型/职责，与下一行字段声明直接对应。两个相邻字段之间空一行，后一字段的 Javadoc 紧贴其声明或注解
- 实体类字段、枚举项和枚举字段的 Javadoc **只有一句说明时写成单行**，如 `/** 调入 */`。业务条件和取值约定需要分段说明时使用多行 Javadoc，保留原有细节。注释紧贴声明或注解上方。实体类（含内部类）和枚举声明的左大括号后留一个空行
- 字段需要说明多个约定取值时使用多行 Javadoc，先写字段含义和必要的业务条件，再空一行列出取值。编码按 `值=含义` 书写，并列取值用 `、` 分隔
- 字段注释沿用数据库字段备注中的业务名称。单位、展示格式等原有补充说明留在括号内，例如 `证券期限（展示串）`
- **Controller 方法**：使用多行 Javadoc，首行简洁说明接口用途，再空一行写 `@param` 和 `@return`。无参数或无返回值时省略对应标签
- **Mapper 方法**：使用多行 Javadoc，说明数据库操作、参数和返回值，格式见下文「Mapper 方法注释模板」
- **Service 方法**：使用下方多行 Javadoc 模板，适用于私有方法、同包辅助类方法、具名内部类方法和匿名内部类回调
- **其他方法**：Javadoc，说明用途，关键参数加 `@param`
- **方法内部**：在关键步骤上方写简洁的单行注释。多个按顺序执行的关键步骤用 `// 1.`、`// 2.` 连续编号。调用其他私有方法时必须在调用行上方用 `//` 说明调用目的。紧贴调用行的编号注释已经说明调用目的时，用同一条即可
- **XML**：每个 `<select>` / `<insert>` / `<update>` / `<delete>` 上方添加注释

枚举项示例

```java
public enum AdjustMode {

    /** 调入 */
    IN("调入"),
```

枚举字段示例

```java
/** 附件分类编码 */
private final String code;
```

实体字段示例

```java
/** 调库校验结果列表 */
private List<CheckResultItem> items = new ArrayList<>();

/** 本次提交涉及的主组合数量 */
private Integer securityCount;
```

字段取值示例

```java
/**
 * 市场编码
 *
 * SSE=上海证券交易所、SZSE=深圳证券交易所
 */
private String marketCode;
```

### Service 类注释模板

- **普通 Service**：使用多行 Javadoc。首行用一句话说明类负责什么，空一行后按需补充调用场景、业务边界或协作关系。引用其他类或方法有助于定位协作逻辑时使用 `{@link}`，同时写明被引用的类或方法负责什么
- **辅助类或其他组件**：首行仍写职责。需要说明角色时，把角色和用途合在同一句，例如「本类是自动调库辅助类，供到期出池、旗下债券同步和 ABS 对账读取池关系、在池状态及在途流程」
- **定时任务类**：首行与任务定义中的名称一致，保留「仅主体」「仅债券」等名称后缀。空一行后用「执行顺序」概括任务的主要步骤

普通 Service 示例

```java
/**
 * 处理 ABS 债券随主体入池和出池的联动校验
 *
 * 定时任务 {@link CompanyAbsBondAutoInService} 在实际调库前调用本类，判断 ABS 能否自动跟随主体进出池
 * 已确认主体的 ABS 只跟随该主体，在库或在途的身份冲突由 {@link AbsIdentityService#validateIdentity(String, String)} 校验
 * 未确认主体的 ABS 触发入池时，只生成规则提醒和待确认日志，等研究员确认主体
 */
```

定时任务类示例

```java
/**
 * Wind代码变更同步（仅债券）
 *
 * 执行顺序：
 * 1. 按扫描天数查询 Wind 代码变更记录
 * 2. 按 SEC_ID 合并同一证券的最新变更
 * 3. 校验最新记录并调用换码业务处理
 * 4. 汇总成功、跳过和失败数量
 */
```

### Service 方法注释模板

- **结构**：先写用途，再按需补充业务原因或限制，接着用「执行顺序」列出编号步骤，最后写 `@param` 和 `@return`
- **执行步骤**：按代码顺序说明有业务意义的提前返回、校验失败和成功路径。拒绝条件按实际触发情况写，例如「未选择基金时终止处理」。简单方法可以只写一步，说明实际判断、默认值或回退行为，避免照抄用途首行。抽象方法写清约定，执行步骤由实现方法说明
- **参数和返回值**：按签名顺序写各参数的用途，无参数时省略 `@param`，返回 `void` 时省略 `@return`。返回值有空集合、空字符串或 `null` 等有业务意义的分支时，说明触发条件和具体返回值
- **布尔返回值**：统一写成 `@return true=对应的业务含义，false=对应的业务含义`，用中文逗号分隔两种结果

```java
/**
 * 按 Excel 导入行批量提交，每行使用各自选择的评级主体，并保存提交时的证券信息
 *
 * 先检查所有行是否已有未结束的流程，再创建新流程，避免同一证券代码的多行数据互相阻挡
 * 每行沿用单只证券的提交步骤，提交时仍要重新检查池状态和容量
 *
 * 执行顺序：
 * 1. 请求列表为空时返回空结果，否则准备整批共用的批次号信息
 * 2. 创建流程前，逐行检查参数、重复提交、已有未结束流程，以及需要配套调出的互斥池记录
 * 3. 分别保留每行的提交信息，用后端核实的证券和该行选择的主体生成证券快照
 * 4. 准备整批共用且不含上传文件的附件信息，再按请求顺序逐行提交调库
 * 5. 返回每行的提交结果，同一证券代码的各行使用各自选择的主体，任一行提交失败则整批事务回滚
 *
 * @param requests 按来源导入行分组的提交请求
 * @return 每个导入行产生的提交结果
 */
```

布尔返回值示例

```java
/**
 * 判断调库是否由研究员发起
 *
 * 执行顺序：
 * 1. 核对调库类型是否为人工单券、人工批量或 Excel 导入
 *
 * @param adjustType 调库类型代码
 * @return true=人工发起，false=非人工发起
 */
```

模板中的业务内容仅为示例，实际注释必须与当前方法的真实处理步骤一致

---

## Controller 规范

- 类和方法使用多行 Javadoc。类注释说明职责，方法注释说明接口用途、参数和返回值，末尾不加句号
- Controller 类声明的左大括号后留一个空行，字段注释紧贴注解或声明
- 只负责接收请求和返回响应，不写业务逻辑
- 只调用 Service，禁止直接操作 Mapper
- 类级别 `@RequestMapping` 必须使用完整资源路径（如 `/api/v1/flows`），禁止只写 `/api/v1`
- 统一使用 `@PostMapping`
- 返回类型统一为 `ApiResponse<XxxDto>`，禁止返回 `ApiResponse<?>` 或 `ApiResponse<Void>`

```java
/**
 * 流程管理控制器
 */
@RestController
@RequestMapping("/api/v1/flow")
public class FlowController {

    /** 流程服务 */
    @Resource
    private FlowService flowService;

    /**
     * 分页查询流程列表
     *
     * @param req 流程筛选和分页条件
     * @return 符合条件的流程分页结果
     */
    @PostMapping("/queryFlowPage")
    public ApiResponse<PageResult<FlowDto>> queryFlowPage(@RequestBody FlowReq req) {
        return ApiResponse.success(flowService.queryFlowPage(req));
    }

    /**
     * 新增流程
     *
     * @param req 待新增的流程信息
     * @return 新增后的流程信息
     */
    @PostMapping("/addFlow")
    public ApiResponse<FlowDto> addFlow(@RequestBody FlowReq req) {
        return ApiResponse.success(flowService.addFlow(req));
    }
}
```

---

## Service 规范

- 类和方法的 Javadoc 按上文「Service 类注释模板」和「Service 方法注释模板」编写
- 所有业务逻辑写在 Service 中
- 分页统一用 `PageHelper.startPage()` 开启，紧接着调用 Mapper

```java
/**
 * 分页查询流程列表
 *
 * 执行顺序：
 * 1. 按请求中的页码和每页条数开启分页，再查询流程列表
 * 2. 获取总条数，并将列表和分页信息一起返回
 *
 * @param req 流程查询条件和分页参数
 * @return 流程列表和分页信息
 */
public PageResult<FlowDto> queryFlowPage(FlowReq req) {
    // 1. 开启分页后立即查询流程列表
    PageHelper.startPage(req.getPageIndex(), req.getPageSize());
    List<FlowDto> list = flowMapper.queryFlowPage(req);
    // 2. 获取总条数并返回分页结果
    PageInfo<FlowDto> pageInfo = new PageInfo<>(list);
    return new PageResult<>(list, pageInfo.getTotal(), req.getPageIndex(), req.getPageSize());
}
```

---

## Mapper 规范

- 接口使用多行 Javadoc，说明负责的数据对象和主要职责
- 方法使用多行 Javadoc，首行概括数据库操作的用途，按实际行为补充影响调用的筛选条件、空结果含义、回填字段或锁定行为
- 按方法声明顺序为每个参数写 `@param`，参数名使用 Java 签名中的名称。非 `void` 方法写 `@return`，说明返回数据的含义。写操作返回行数时，说明是受影响的行数
- 无参数时省略 `@param`，返回 `void` 时省略 `@return`。注释正文和标签说明末尾不加句号
- 只定义接口，SQL 在对应 XML 中编写

### Mapper 方法注释模板

```java
/**
 * 统计指定流程 Key 下未删除的流程定义，用于校验 Key 是否重复
 *
 * @param flowKey 待校验的流程 Key
 * @param excludeId 编辑时排除的流程定义 ID，为 null 时不排除记录
 * @return 符合条件的流程定义数量
 */
int countByFlowKey(@Param("flowKey") String flowKey, @Param("excludeId") Long excludeId);
```

---

## XML 规范

### SQL 格式

- **大于号**：SQL 正文及 XML 属性（如 `<if test="count > 0">`）中的大于号直接写 `>`、`>=`，不使用 `&gt;`、`&gt;=`；小于号等仍按 XML 语法要求处理
- 每个 SQL 标签上方添加注释
- **复杂 SQL 的 CTE 别名分段必须加注释**：对 `WITH rated AS (...)`、`, old_pick AS (...)`、`, recent_pick AS (...)` 等有业务含义的 CTE，在定义上方使用 `<!-- ... -->` 说明该段用途、数据来源及关键筛选/聚合/排序口径；最终查询前也应说明候选筛选目标。普通字段映射或计算列的 `AS` 别名无需逐字段添加注释。
- 禁止使用 `<sql>` + `<include>` 抽取公共片段
- 禁止手动拼 `WHERE 1=1`，统一使用 `<where>` + `<if>`
- **子句与条件逐行换行**：`SELECT`、`FROM`、`WHERE`、`ORDER BY` 等主要子句各自独立成行，禁止把 `SELECT ... FROM ... WHERE ...` 挤在同一行；`WHERE`、`<where>` 以及 `JOIN ... ON` 中的多个 `AND` 条件须逐行拆分对齐（每行一个条件，如首行 `WHERE audit_status = '20'`，次行 `  AND is_deleted = 0`），禁止同行连续拼接多个 `AND`
- **逗号前置**：多行 SQL 在续行开头写逗号，逗号后加一个空格
  - SELECT 列表、UPDATE SET 和 ORDER BY 使用逐项前置逗号的写法，第一项不加逗号
  - Mapper XML 的 `INSERT INTO` 目标列名和每组 `VALUES` 分组书写，通常每行 5–6 项。首行直接写第一组，续行以 `, ` 开头，行内各项也用 `, ` 分隔
  - `INSERT ... SELECT` 的目标列名按同样方式分组，SELECT 部分遵循查询排版。批量插入的每组 `VALUES` 同样分组，保留原有的 `<foreach>` 和参数顺序
- **禁止冗余 AS 别名**：已配置 `map-underscore-to-camel-case: true`，`column_name` 会自动映射为 `columnName`，无需 `AS columnName`
  - 仅以下情况保留 AS：① 计算表达式（COALESCE、COUNT、GROUP_CONCAT 等）② 字面量（如 `'在池' AS status`）③ 返回字段名与数据库列名不一致（如 `id AS flowId`、`b_info_issuer AS issuer`）
- 演示/初始化 SQL 中新增测试数据字段时，应优先在原始 `INSERT INTO` 数据中补全；不要用后置 `UPDATE` 修补初始化数据，除非是明确的数据迁移脚本或用户特别要求。

```xml
<!-- 分页查询流程列表 -->
<select id="queryFlowPage" resultType="com.example.dto.FlowDto">
    SELECT d.*
           , COALESCE(...) AS current_ver
           , EXISTS(...) AS has_published_version
    FROM wf_flow_definition d
    <where>
        <if test="flowName != null and flowName != ''">
            AND d.name LIKE CONCAT('%', #{flowName}, '%')
        </if>
    </where>
    ORDER BY d.updt_time DESC
             , d.id DESC
</select>

<!-- 添加个人自选证券 -->
<insert id="addSecurityToMyPool" useGeneratedKeys="true" keyProperty="id">
    INSERT INTO my_security_pool (
        security_code, security_type, market, user_id, status, remark
        , create_time, update_time
    ) VALUES (
        #{securityCode}, #{securityType}, #{market}, #{userId}, 'use', #{remark}
        , NOW(), NOW()
    )
</insert>
```

---

## 字典转换

- 后端只返回原始 code，禁止在后端做 code → name 的中文转换
- 所有 code → 中文名称的映射由前端维护字典完成
- 下拉选项接口只返回 code 列表，中文 label 由前端映射
- 例外：从数据库查出的名称字段（如角色表 `name`）不属于硬编码字典，可直接返回

---

## Excel 导入导出模板规范

适用于导入模板和导出文件；业务有明确特殊要求时，以对应需求为准。

| 项目 | 规范 |
|------|------|
| 表头 | 第 1 行，楷体、11 磅、加粗，浅蓝底 `#99CCFF` |
| 数据字体 | 楷体、11 磅、不加粗 |
| 行高 | 表头及所有数据行均为 20 磅 |
| 列宽 | 统一为 18（Excel 列宽单位） |
| 对齐 | 垂直居中，水平常规对齐 |
| 边框 | 无显式边框，保留默认网格线 |
| 换行 | 不开启自动换行 |
| 数字格式 | 默认常规格式，代码按文本处理，日期按业务约定 |
| 其他 | 不设置冻结窗格、自动筛选、合并单元格或隔行底色 |

- 代码保留前导零和完整内容；空值留白，零值保留，不截断数据。
- 表头、列顺序与字段映射一致；生成行继承数据样式，不残留模板占位符。
- 修改模板时同步相关映射、测试及业务文档；检查空数据、单条、多条导出结果。

---

## 前端显示约定

- 接口返回空值时保持 `null` 或空字符串，不要为了前端展示额外返回 `-`；前端字段、表格单元格、详情项为空时直接显示空白，不使用 `-`、`--` 等占位符。

---

## 错误数据处理

- 禁止为错误、残缺或不一致的数据增加推断、回退查询、默认值填充或静默兜底
- 数据不满足当前业务约束时，应直接抛出包含明确原因和定位信息的异常
- 发现历史错误数据时，应修复数据源或通过专项数据脚本治理，不得在业务代码中长期兼容
- 如确需兼容历史数据，必须由用户明确提出并确认兼容范围

---

## 禁止事项

| # | 禁止行为 |
|---|----------|
| 1 | Controller 中编写业务逻辑 |
| 2 | Controller 直接调用 Mapper |
| 3 | 使用 `@GetMapping` 等非 POST 注解 |
| 4 | 使用 `@RequestParam` / `@PathVariable` 接收参数 |
| 5 | XML 中使用 `<sql>` + `<include>` |
| 6 | 手动拼接 `WHERE 1=1` |
| 7 | 方法名只用前缀不加功能描述（如 `add()`） |
| 8 | 分页与列表后缀混用（如 `PageList`） |
| 9 | 主键使用 `Integer` 类型 |
| 10 | Controller 方法返回 `ApiResponse<?>` 或 `ApiResponse<Void>` |
| 11 | 未经确认引入新的第三方库 |
| 12 | 类、方法、字段缺少注释 |
| 13 | SELECT 列表中写可自动映射的 AS 别名（如 `column_name AS columnName`） |
| 14 | SQL 换行处的逗号留在上一行行尾，或逗号后未保留一个空格 |
| 15 | 后端做 code → name 的中文字典映射（应由前端维护） |
| 16 | `@RequestMapping` 类级别只写 `/api/v1`（应写完整路径） |
| 17 | URL 路径使用 kebab-case（统一 camelCase） |
| 18 | 方法内部调用私有方法时，调用行上方缺少 `//` 注释说明调用目的 |
| 19 | 在 Java 正文中写全限定类名（应 `import` 后用简单类名；同名冲突优先拆文件） |
| 20 | Mapper XML 中将多个 `AND` 条件（`WHERE` / `JOIN ... ON`）或 `SELECT ... FROM ... WHERE ...` 挤在同一行不换行 |

---

## 编码与乱码防护

- 所有包含中文的 Java、XML、SQL、Markdown 文件统一按 UTF-8 读取和写入，禁止用不明确编码的脚本批量改写文件。
- Windows PowerShell/终端可能因为 GBK 控制台把 UTF-8 中文显示成乱码；判断文件是否乱码时，必须用 UTF-8 方式读取文件或用编辑器确认，不能只依据终端显示。
- 修改中文注释、SQL 注释、演示数据中文文案后，必须扫描典型乱码特征，例如 `瀹`、`鐎`、`閰`、`鍙`、`鏉`、`涓`、`�`、`???`。
- 如发现乱码，优先从 Git 中恢复原始可读内容，再重新做最小范围业务修改；不要继续在乱码文本上猜测替换。
- 用脚本处理中文文件时，显式指定 `encoding='utf-8-sig'` 读取、`encoding='utf-8'` 写入，并避免经过会改变编码的控制台管道。
