package com.znty.rrs.entity.reportquery;

import com.znty.rrs.common.PageRequest;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 研报查询筛选和分页参数
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ReportQueryReq extends PageRequest {

    /** 当前用户 ID，用于按业务域限制可查看的研报范围 */
    private String currentUserId;

    /** 报告标题关键字，按包含匹配 */
    private String reportTitle;

    /** 作者姓名关键字，按包含匹配 */
    private String authorName;

    /**
     * 报告类型列表，匹配其中任意一个，列表为空时不限报告类型
     *
     * 编码见 {@link com.znty.rrs.common.enums.ReportType}
     */
    private List<String> reportTypes;

    /**
     * 证券类型，按证券大类精确匹配
     *
     * bond=债券、fund=基金、stock=股票、company=主体、other=其他
     */
    private String securityType;

    /** 证券编码前缀 */
    private String securityCode;

    /** 主体编码前缀 */
    private String companyCode;

    /** 创建开始日期（yyyy-MM-dd，含当天） */
    private String crteTimeStart;

    /** 创建结束日期（yyyy-MM-dd，含当天） */
    private String crteTimeEnd;
}
