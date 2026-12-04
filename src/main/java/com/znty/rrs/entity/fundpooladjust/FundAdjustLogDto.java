package com.znty.rrs.entity.fundpooladjust;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 基金调库记录及其流程名称
 */
@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties({"auditTime", "entryTime", "isDeleted", "crteTime", "updtTime"})
public class FundAdjustLogDto extends FundAdjustLogBo {

    /** 流程名称 */
    private String flowName;
}
