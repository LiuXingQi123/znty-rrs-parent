package com.znty.rrs.entity.investmentpool;


import com.znty.rrs.entity.bo.PoolPermissionBo;
import com.znty.rrs.entity.flow.FlowOptionDto;
import java.util.List;
import java.util.Map;
import lombok.Data;

/**
 * 投资池新增、编辑请求对象，携带投资池配置、关联流程、自动规则及权限信息
 */
@Data
public class InvestmentPoolReq {

    /** 投资池 ID */
    private Long id;

    /** 父级投资池 ID */
    private Long parentId;

    /** 投资池名称 */
    private String poolName;

    /**
     * 投资池编码（系统内部识别，如 credit_bond_root、credit_bond_level_1）
     * 新增顶级、子池时必填；编辑基础配置时可修改
     */
    private String poolCode;

    /** 投资池类型 */
    private String poolType;

    /**
     * 投资池大类（归属条线）
     *
     * bond=债券、stock=股票、fund=基金
     */
    private String poolCategory;

    /**
     * 投资市场编码列表
     *
     * SSE=上海证券交易所、SZSE=深圳证券交易所、NIB=银行间市场、BSE=北京证券交易所、COMPANY=主体、OTC=场外市场、
     * HKEX=香港交易所、QDII=其他 QDII 市场、JWCW=JWCW 市场、UNKNOWN=未知、OTHER=其他
     * 保存时逐项按 MarketCode 校验；未传或空列表保存为 []
     */
    private List<String> marketCodes;

    /**
     * 投资品种编码列表（dict_security_type.category_type）
     *
     * bond=债券、stock=股票、fund=基金、company=公司主体、index=指数、warrant=权证、trust=信托、private_wealth=私募理财、unknown=未知
     */
    private List<String> varietyCodes;

    /** 恒生池名称 */
    private String hsPoolName;

    /** 标准调入流程 */
    private FlowOptionDto inFlow;

    /** 标准调出流程 */
    private FlowOptionDto outFlow;

    /** 简易调入流程 */
    private FlowOptionDto simpleInFlow;

    /** 简易调出流程 */
    private FlowOptionDto simpleOutFlow;

    /** 批量调入流程 */
    private FlowOptionDto batchInFlow;

    /** 批量调出流程 */
    private FlowOptionDto batchOutFlow;

    /** 调入研报限制 */
    private String inReportRestriction;

    /** 调出研报限制 */
    private String outReportRestriction;

    /** 调入其他材料限制 */
    private String inMaterialRestriction;

    /** 调出其他材料限制 */
    private String outMaterialRestriction;

    /** 最大上限数量 */
    private Long maxCapacity;

    /**
     * 池锁定标志
     *
     * 0=未锁定、1=已锁定
     */
    private Integer lockFlag;

    /** 调入冻结期天数：空或 0 表示不限制 */
    private Integer frozenPeriodIn;

    /** 投资池外部排序 */
    private Integer outerSort;

    /** 投资池内部排序 */
    private Integer innerSort;

    /** 投资池描述 */
    private String description;

    /** 关系类型到投资池 ID 列表映射 */
    private Map<String, List<Long>> relationPoolIds;

    /** 自动调入定时任务 ID 列表（sys_scheduled_task.id） */
    private List<Long> autoInRuleIds;

    /** 自动调入定时任务名称快照 */
    private List<String> autoInRuleDescs;

    /** 自动调出定时任务 ID 列表（sys_scheduled_task.id） */
    private List<Long> autoOutRuleIds;

    /** 自动调出定时任务名称快照 */
    private List<String> autoOutRuleDescs;

    /** 是否继承父级配置 */
    private Boolean inheritParentConfig;

    /** 模板投资池 ID */
    private Long templatePoolId;

    /** 权限配置列表 */
    private List<PoolPermissionBo> permissions;

    /** 角色 ID（人员查询用） */
    private Long roleId;

    /** 搜索关键词（人员查询用） */
    private String keyword;

    /** 经办人 ID */
    private String operatorId;

    /** 当前登录用户 ID（用于业务域权限控制） */
    private String currentUserId;
}
