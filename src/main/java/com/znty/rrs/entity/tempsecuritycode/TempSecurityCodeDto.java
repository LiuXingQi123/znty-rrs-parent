package com.znty.rrs.entity.tempsecuritycode;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import lombok.Data;

/**
 * 临时代码管理返回对象，承载列表记录、主体选项和证券类型选项
 */
@Data
public class TempSecurityCodeDto {

    /** 主键 ID */
    private Long id;

    /** 临时证券全称 */
    private String tempSecurityFullName;

    /** 临时证券简称 */
    private String tempSecurityShortName;

    /** 临时证券代码 */
    private String tempSecurityCode;

    /** 临时证券市场 */
    private String tempSecurityMarket;

    /** 临时证券类型 */
    private String tempSecurityType;

    /** 临时证券类型名称 */
    private String tempSecurityTypeName;

    /** 临时缓释凭证代码 */
    private String tempMitigationCode;

    /** 临时关联主体代码 */
    private String tempCompanyCode;

    /** 临时关联主体名称快照 */
    private String tempCompanyNameSnapshot;

    /** 临时 ABS 实际发行人代码 */
    private String tempAbsIssuerCode;

    /** 临时 ABS 实际发行人名称快照 */
    private String tempAbsIssuer;

    /** 临时 ABS 权益人代码 */
    private String tempRightsHolderCode;

    /** 临时 ABS 权益人名称快照 */
    private String tempRightsHolder;

    /** 临时发行日期 */
    @JsonFormat(pattern = "yyyy-MM-dd", timezone = "GMT+8")
    private Date tempIssueDate;

    /** 临时到期日期 */
    @JsonFormat(pattern = "yyyy-MM-dd", timezone = "GMT+8")
    private Date tempMaturityDate;

    /**
     * 是否担保
     *
     * 0=否、1=是
     */
    private Integer guarantFlag;

    /** 担保人主体代码 */
    private String guarantorId;

    /** 担保人名称快照 */
    private String guarantor;

    /**
     * 是否永续
     *
     * 0=否、1=是
     */
    private Integer yxFlag;

    /**
     * 是否次级
     *
     * 0=否、1=是
     */
    private Integer cjFlag;

    /**
     * 是否私募
     *
     * 0=否、1=是
     */
    private Integer privateFlag;

    /**
     * 是否含权
     *
     * 0=否、1=是
     */
    private Integer inrightFlag;

    /**
     * 是否回售
     *
     * 0=否、1=是
     */
    private Integer repurchaseFlag;

    /**
     * 是否赎回
     *
     * 0=否、1=是
     */
    private Integer redemptionFlag;

    /**
     * 是否标准信用债
     *
     * 0=否、1=是
     */
    private Integer stdCreditFlag;

    /** 正式证券名称 */
    private String securityName;

    /** 正式证券代码 */
    private String securityCode;

    /**
     * 证券市场
     *
     * 例如 SSE=上海证券交易所、SZSE=深圳证券交易所、NIB=银行间市场、BSE=北京证券交易所、OTHER=其他
     */
    private String securityMarket;

    /** 正式证券类型 */
    private String securityType;

    /** 正式证券类型名称 */
    private String securityTypeName;

    /** 业务更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updateTime;

    /** 状态 */
    private String status;

    /**
     * 操作来源
     *
     * manual=人工、job=定时任务、other=其他
     */
    private String oprtSource;

    /** 备注 */
    private String memo;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date crteTime;

    /** 更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private Date updtTime;

    /**
     * 发行主体下拉选项
     */
    @Data
    public static class CompanyOption {

        /** 主体编码（s_info_compcode） */
        private String companyCode;

        /** 主体全称 */
        private String fullName;

        /** 主体简称 */
        private String shortName;
    }

    /**
     * 发行主体弹窗选项
     */
    @Data
    public static class IssuerOption {

        /** 主体代码 */
        private String companyCode;

        /** 主体全称 */
        private String companyFullName;

        /** 主体简称 */
        private String companyShortName;

        /** 统一社会信用代码 */
        private String registerNumber;
    }

    /**
     * 证券类型下拉选项
     */
    @Data
    public static class SecurityTypeOption {

        /** 证券类型编码 */
        private String securityType;

        /** 证券类型名称 */
        private String securityTypeName;

        /** 大类编码 */
        private String categoryType;

        /** 大类名称 */
        private String categoryTypeName;
    }

    /**
     * 正式证券远程搜索选项（转正时选择，代码、名称可搜）
     */
    @Data
    public static class FormalSecurityOption {

        /** 证券代码（wind_code） */
        private String securityCode;

        /** 证券名称（优先简称） */
        private String securityName;

        /**
         * 证券市场
         *
         * 例如 SSE=上海证券交易所、SZSE=深圳证券交易所、NIB=银行间市场、BSE=北京证券交易所、OTHER=其他
         */
        private String securityMarket;

        /** 证券类型编码 */
        private String securityType;

        /** 证券类型名称 */
        private String securityTypeName;
    }

    /**
     * 下拉选项聚合对象
     */
    @Data
    public static class OptionBundle {

        /** 发行主体选项 */
        private List<CompanyOption> companies = new ArrayList<>();

        /** 证券类型选项 */
        private List<SecurityTypeOption> securityTypes = new ArrayList<>();
    }
}
