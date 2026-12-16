package com.znty.rrs.entity.fundpoolexcelimport;

import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import java.math.BigDecimal;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 基金池 Excel 导入请求
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class FundPoolExcelImportReq extends ExcelImportCheckReq {

    /** 导入批次号 */
    private String impId;

    /**
     * 调整方向
     *
     * in=调入、out=调出
     */
    private String direction;

    /** 首先清空目标池，仅调入生效 */
    private Boolean clearTarget;

    /** 允许联动与互斥 */
    private Boolean allowLinkMutex;

    /** 清空出库项统一基金评分 */
    private BigDecimal clearFundScore;

    /** 清空出库项统一基金投资类型 */
    private String clearFundInvestmentType;

    /**
     * 清空出库项统一风管领导审批
     *
     * 0=否、1=是
     */
    private Integer clearNeedRiskLeaderApproval;

    /** 调整原因 */
    private String adjustReason;

    /** 调整建议 */
    private String adjustAdvice;

    /** 当前用户 ID */
    private String currentUserId;

    /** 当前用户名称 */
    private String currentUserName;

    /**
     * 行级校验结果筛选
     *
     * 0=待校验、1=通过、2=失败、3=预检失败、unverified=未校验
     */
    private String chkRslt;

    /** 基金代码或名称关键字 */
    private String keyword;

    /** 客户端流程选择，业务数据以服务端快照为准 */
    private List<FundPoolExcelImportCheckItemDto> checkItems;

    /** 明细勾选基准，eligible 排除失败、passed 仅通过、all 全选、none 全不选 */
    private String itemSelectionMode;

    /** 与勾选基准相反的导入明细主键 */
    private List<Long> itemSelectionIds;

    /** 部分勾选时进入结果页，返回导入明细页后再加载明细 */
    private boolean deferItemPage;
}
