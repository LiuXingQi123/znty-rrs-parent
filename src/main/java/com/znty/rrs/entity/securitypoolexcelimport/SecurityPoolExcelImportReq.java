package com.znty.rrs.entity.securitypoolexcelimport;

import com.znty.rrs.entity.excelimport.ExcelImportCheckReq;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 证券、主体 Excel 导入请求
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class SecurityPoolExcelImportReq extends ExcelImportCheckReq {

    /** 导入批次号 */
    private String impId;

    /**
     * 导入对象类型
     *
     * security=证券、company=主体
     */
    private String importType;

    /** 目标池 ID */
    private Long targetPoolId;

    /**
     * 调整方向
     *
     * in=调入、out=调出
     */
    private String direction;

    /** 清空目标池选中的池 ID */
    private List<Long> poolIds;

    /**
     * 是否跳过校验直接清库
     *
     * true=跳过校验直接清库、false=按原规则校验后清库（默认）
     */
    private Boolean skipValidation;

    /** 是否允许联动与互斥调整 */
    private Boolean allowLinkMutex;

    /** 调整建议（提交弹窗） */
    private String adjustAdvice;

    /** 提交时必填，包含逐条勾选的调整项及所选手工项的流程选择 */
    private List<SecurityPoolExcelImportCheckItemDto> checkItems;

    /** 调整原因 */
    private String adjustReason;

    /** 当前用户 ID */
    private String currentUserId;

    /** 当前用户名称 */
    private String currentUserName;

    /**
     * 校验结果筛选
     *
     * 0=待校验、1=通过、2=失败、3=预检失败、unverified=未校验
     */
    private String chkRslt;

    /** 证券代码关键字 */
    private String keyword;

    /** 债券类型，guaranteed 为担保债，abs 为 ABS 债 */
    private String bondType;

    /** 明细勾选基准，eligible 排除失败、passed 仅通过、all 全选、none 全不选 */
    private String itemSelectionMode;

    /** 与勾选基准相反的导入明细主键 */
    private List<Long> itemSelectionIds;

    /** 部分勾选时进入结果页，返回导入明细页后再加载明细 */
    private boolean deferItemPage;

    /** 修改评级主体的导入明细 ID */
    private Long itemId;

    /** 保存后仅回传本行，旧页面仍可请求整页 */
    private boolean returnEditedItemOnly;

    /** 页面选中的关联担保人或权益人代码，空字符串表示清除 */
    private String relatedCompanyCode;

    /** ABS 担保债独立选择的担保人代码 */
    private String guarantorCode;

    /** 页面选中的 ABS 自选权益人代码，空字符串表示清除 */
    private String selfSelectedRightsHolderCode;
}
