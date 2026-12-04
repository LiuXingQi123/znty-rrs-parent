package com.znty.rrs.entity.stockpooladjust;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.znty.rrs.entity.bo.StockAdjustLogBo;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 股票调库记录及其流程名称
 */
@Data
@EqualsAndHashCode(callSuper = true)
@JsonIgnoreProperties({"entryTime"})
public class StockAdjustLogDto extends StockAdjustLogBo {

    /** 流程名称 */
    private String flowName;
}
