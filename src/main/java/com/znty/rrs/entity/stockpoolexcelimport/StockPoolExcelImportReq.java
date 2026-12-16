package com.znty.rrs.entity.stockpoolexcelimport;

import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 股票池 Excel 导入请求
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class StockPoolExcelImportReq extends ExcelImportCheckReq {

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

    /** 股票代码或名称关键字 */
    private String keyword;

    /** 客户端流程选择，业务数据以服务端快照为准 */
    private List<StockPoolExcelImportCheckItemDto> checkItems;

    /**
     * 校验前勾选的导入明细基准模式
     *
     * all=全选 / eligible=非失败 / passed=已通过 / none=全不选
     */
    private String itemSelectionMode;

    /** 逐项勾选或全选排除对应的导入明细主键列表 */
    private List<Long> itemSelectionIds;

    /** 校验完成后是否延迟加载导入明细首屏 */
    private boolean deferItemPage;
}
