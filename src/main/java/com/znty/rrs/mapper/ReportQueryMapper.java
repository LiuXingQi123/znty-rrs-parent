package com.znty.rrs.mapper;

import com.znty.rrs.entity.reportquery.ReportQueryAttachmentDto;
import com.znty.rrs.entity.reportquery.ReportQueryReq;
import com.znty.rrs.entity.reportquery.ReportQueryRowDto;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 查询内部研报和可供下载的附件
 */
@Mapper
public interface ReportQueryMapper {

    /**
     * 分页查询内部研报及其附件行，保留无有效附件的报告
     *
     * @param req 报告筛选和分页条件
     * @param allowedSecurityTypes 当前用户允许查看的证券类型列表
     * @return 符合条件的研报行
     */
    List<ReportQueryRowDto> queryReportPage(@Param("req") ReportQueryReq req,
                                            @Param("allowedSecurityTypes") List<String> allowedSecurityTypes);

    /**
     * 按附件 ID 查询可下载的内部研报附件
     *
     * @param attachmentIds 勾选的附件 ID 列表
     * @param allowedSecurityTypes 当前用户允许访问的证券类型列表
     * @return 有效附件的文件信息和所属报告标题
     */
    List<ReportQueryAttachmentDto> queryReportAttachmentsByIds(@Param("attachmentIds") List<Long> attachmentIds,
                                                               @Param("allowedSecurityTypes") List<String> allowedSecurityTypes);
}
