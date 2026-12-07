package com.znty.rrs.service;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.BusinessDomain;
import com.znty.rrs.common.enums.CategoryType;
import com.znty.rrs.common.enums.ReportType;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.bo.IpAdjustLogBo;
import com.znty.rrs.entity.bo.StockAdjustLogBo;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.entity.bo.SecurityInfoBo;
import com.znty.rrs.entity.bo.SysAttachmentBo;
import com.znty.rrs.mapper.BusinessPermissionMapper;
import com.znty.rrs.mapper.ReportMapper;
import com.znty.rrs.entity.report.ReportDto;
import com.znty.rrs.entity.bo.ReportInBo;
import com.znty.rrs.entity.report.ReportReq;
import com.znty.rrs.entity.sysattachment.SysAttachmentDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 查询报告库并为已完成的调库生成内部报告
 *
 * 处理入库、出库报告的列表和详情查询，维护报告及其附件关联
 * 调库完成后按对应业务生成内部报告，已有报告附件通过 {@link SysAttachmentService} 关联或复制
 */
@Service
public class ReportService {

    /** 报告库数据访问组件 */
    @Resource
    private ReportMapper reportMapper;

    /** 页面业务入口查询组件，用于确定当前用户可见的业务范围 */
    @Resource
    private BusinessPermissionMapper businessPermissionMapper;

    /** 系统附件服务，用于查询手工信评附件及绑定内部报告库附件 */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /** 投资池服务，用于查询投资池全路径名称 */
    @Resource
    private InvestmentPoolService investmentPoolService;

    /**
     * 按来源与主键查询报告，完整返回该报告的所有有效附件
     *
     * 执行顺序：
     * 1. 一次读取该报告的全部附件，不以调库关联文件数量限制详情
     *
     * @param req 报告
     * @return 报告
     */
    public ReportDto queryReportDetail(ReportReq req) {
        if (req == null || req.getReportId() == null || req.getReportId() <= 0
                || !("internal".equals(req.getSource()) || "external".equals(req.getSource()))) {
            throw new BizException("报告详情查询失败：必须提供有效的报告 ID 和来源 internal/external");
        }
        ReportDto report = reportMapper.queryReportDetail(req);
        if (report == null) {
            throw new BizException("报告不存在或已删除，来源：" + req.getSource() + "，报告 ID：" + req.getReportId());
        }
        // 一次读取该报告的全部附件，不以调库关联文件数量限制详情
        fillReportAttachments(Collections.singletonList(report), "internal".equals(req.getSource()));
        return report;
    }

    /**
     * 分页查询内部报告库列表
     *
     * 按当前用户业务域权限限制可见证券类型，无权限时直接返回空页
     *
     * 执行顺序：
     * 1. 按当前用户业务域计算允许查看的证券类型，无权限时直接返回空页
     * 2. 按请求的页码和每页条数开启分页，并用筛选条件和权限范围查询记录
     * 3. 回填内部报告附件
     * 4. 将本页记录和查询总条数一起返回
     *
     * @param req 报告筛选和分页条件
     * @return 报告及分页信息，未查到或无权限时记录列表为空
     */
    public PageResult<ReportDto> queryInReportPage(ReportReq req) {
        // 1. 解析当前用户允许查看的证券类型，无权限时直接返回空页
        List<String> allowedSecurityTypes = resolveAllowedSecurityTypes(req.getCurrentUserId());
        if (allowedSecurityTypes.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), 0L, req.getPageIndex(), req.getPageSize());
        }
        // 2. 开启分页并按权限范围查询内部报告列表
        PageHelper.startPage(req.getPageIndex(), req.getPageSize());
        List<ReportDto> list = reportMapper.queryInReportPage(req, allowedSecurityTypes);
        // 3. 回填内部报告附件
        fillReportAttachments(list, true);
        // 4. 返回本页记录与总条数
        PageInfo<ReportDto> pageInfo = new PageInfo<>(list);
        return new PageResult<>(list, pageInfo.getTotal(), req.getPageIndex(), req.getPageSize());
    }

    /**
     * 分页查询外部报告库列表
     *
     * 按当前用户业务域权限限制可见证券类型，无权限时直接返回空页
     *
     * 执行顺序：
     * 1. 按当前用户业务域计算允许查看的证券类型，无权限时直接返回空页
     * 2. 按请求的页码和每页条数开启分页，并用筛选条件和权限范围查询记录
     * 3. 回填外部报告附件
     * 4. 将本页记录和查询总条数一起返回
     *
     * @param req 报告筛选和分页条件
     * @return 报告及分页信息，未查到或无权限时记录列表为空
     */
    public PageResult<ReportDto> queryOutReportPage(ReportReq req) {
        // 1. 解析当前用户允许查看的证券类型，无权限时直接返回空页
        List<String> allowedSecurityTypes = resolveAllowedSecurityTypes(req.getCurrentUserId());
        if (allowedSecurityTypes.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), 0L, req.getPageIndex(), req.getPageSize());
        }
        // 2. 开启分页并按权限范围查询外部报告列表
        PageHelper.startPage(req.getPageIndex(), req.getPageSize());
        List<ReportDto> list = reportMapper.queryOutReportPage(req, allowedSecurityTypes);
        // 3. 回填外部报告附件
        fillReportAttachments(list, false);
        // 4. 返回本页记录与总条数
        PageInfo<ReportDto> pageInfo = new PageInfo<>(list);
        return new PageResult<>(list, pageInfo.getTotal(), req.getPageIndex(), req.getPageSize());
    }

    /**
     * 按当前用户业务域解析允许访问的证券类型列表
     *
     * bond 对应 bond/company/other，fund 对应 fund/other，stock 对应 stock/other，多业务域取并集
     *
     * 执行顺序：
     * 1. 校验并转换当前用户 ID，无效时终止处理
     * 2. 查询用户可访问的业务域列表
     * 3. 按业务域映射为去重后的证券类型列表
     *
     * @param currentUserId 当前用户 ID
     * @return 允许访问的证券类型编码列表，无权限时为空列表
     */
    private List<String> resolveAllowedSecurityTypes(String currentUserId) {
        // 1. 校验并解析当前用户 ID
        if (currentUserId == null || !currentUserId.matches("[1-9][0-9]*")) {
            throw new BizException("当前用户 ID 无效");
        }
        Long userId;
        try {
            userId = Long.valueOf(currentUserId);
        } catch (NumberFormatException e) {
            throw new BizException("当前用户 ID 无效");
        }
        // 2. 查询当前用户拥有的业务域权限
        List<BusinessDomainDto> domains = businessPermissionMapper.queryBusinessDomainList(userId);
        if (domains == null || domains.isEmpty()) {
            return Collections.emptyList();
        }
        // 3. 将业务域映射为可见的证券类型并去重
        Set<String> allowed = new LinkedHashSet<>();
        for (BusinessDomainDto domain : domains) {
            String code = domain == null ? null : domain.getBusinessDomain();
            if (BusinessDomain.BOND.getCode().equals(code)) {
                allowed.add(CategoryType.BOND.getCode());
                allowed.add(CategoryType.COMPANY.getCode());
                allowed.add("other");
            } else if (BusinessDomain.FUND.getCode().equals(code)) {
                allowed.add(CategoryType.FUND.getCode());
                allowed.add("other");
            } else if (BusinessDomain.STOCK.getCode().equals(code)) {
                allowed.add(CategoryType.STOCK.getCode());
                allowed.add("other");
            }
        }
        return new ArrayList<>(allowed);
    }

    /**
     * 回填报告附件列表
     *
     * 执行顺序：
     * 1. 初始化每条报告的附件列表，并收集可查询的报告 ID
     * 2. 根据内部库或外部库类型批量查询附件
     * 3. 按报告 ID 归集附件并回填到各条报告
     *
     * @param list 报告列表
     * @param internal true=内部报告库，false=外部报告库
     */
    private void fillReportAttachments(List<ReportDto> list, boolean internal) {
        if (list.isEmpty()) {
            return;
        }
        // 1. 初始化每条报告的附件列表，并收集可查询的报告 ID
        List<Long> reportIds = new ArrayList<>();
        for (ReportDto report : list) {
            report.setAttachments(Collections.<SysAttachmentDto>emptyList());
            if (report.getId() != null) {
                reportIds.add(report.getId());
            }
        }
        if (reportIds.isEmpty()) {
            return;
        }
        // 2. 根据内部库或外部库类型批量查询附件
        List<SysAttachmentDto> attachments = internal
                ? reportMapper.queryInReportAttachmentList(reportIds)
                : reportMapper.queryOutReportAttachmentList(reportIds);
        // 3. 按报告 ID 归集附件并回填到各条报告
        Map<Long, List<SysAttachmentDto>> attachmentMap = new HashMap<>();
        for (SysAttachmentDto attachment : attachments) {
            Long mainId = attachment.getMainId();
            if (mainId == null) {
                continue;
            }
            if (!attachmentMap.containsKey(mainId)) {
                attachmentMap.put(mainId, new ArrayList<>());
            }
            attachmentMap.get(mainId).add(attachment);
        }
        for (ReportDto report : list) {
            List<SysAttachmentDto> reportAttachments = attachmentMap.get(report.getId());
            if (reportAttachments != null) {
                report.setAttachments(reportAttachments);
            }
        }
    }

    /**
     * 证券、主体或 CRMW 调库直通或正常审批通过后，逐条调库记录将手工上传的信评报告附件沉淀为内部报告库记录
     * 每条调库记录生成 1 条 rrs_report_in，其下所有手工上传信评报告附件复制为该报告的 report_in 附件
     * 无手工上传信评报告附件的调库记录跳过
     *
     * 执行顺序：
     * 1. 逐项查询指定调库记录下手工上传的信评报告附件
     * 2. 查询全部投资池 ID → 全路径名称映射
     *
     * @param logList 已通过最终复核并落池的调库记录列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void addInternalReportsOnFinish(List<IpAdjustLogBo> logList) {
        if (logList == null || logList.isEmpty()) {
            return;
        }
        Map<Long, String> poolFullNameMap = null;
        for (IpAdjustLogBo log : logList) {
            // 查询该调库记录下手工上传的信评报告附件
            List<SysAttachmentBo> handAttachments = sysAttachmentService.queryHandCreditReportAttachments(log.getId());
            if (handAttachments == null || handAttachments.isEmpty()) {
                continue;
            }
            if (poolFullNameMap == null) {
                // 存在手工信评附件时，整批只查一次投资池全路径映射
                poolFullNameMap = investmentPoolService.queryPoolFullNameMap();
            }
            // 查询证券基础信息，取证券全称与主体编码
            SecurityInfoBo securityInfo = reportMapper.querySecurityBoByCode(log.getSecurityCode());
            // 查询证券所属大类，用于映射报告类型
            String categoryType = reportMapper.queryCategoryTypeBySecurityType(log.getSecurityType());
            // 组装报告标题：证券全称 + 调入/调出 + 投资池全路径名称 + 报告
            String securityFullName = securityInfo != null && securityInfo.getFullName() != null
                    ? securityInfo.getFullName() : log.getSecurityShortName();
            String poolFullName = poolFullNameMap.get(log.getTargetPoolId());
            if (poolFullName == null || poolFullName.isEmpty()) {
                poolFullName = log.getTargetPoolName();
            }
            String reportTitle = securityFullName + log.getAdjustMode() + poolFullName + "报告";
            // 构建内部报告记录
            ReportInBo reportInBo = new ReportInBo();
            reportInBo.setAuthorName(log.getAdjusterName());
            reportInBo.setReportTitle(reportTitle);
            // 按证券大类和调整方向确定报告类型
            reportInBo.setReportType(resolveReportType(categoryType, log.getAdjustMode()));
            reportInBo.setSecurityCode(log.getSecurityCode());
            // 主体调库直接使用主体代码，证券及 CRMW 使用证券发行主体代码
            reportInBo.setCompanyCode(CategoryType.COMPANY.getCode().equals(categoryType)
                    ? log.getSecurityCode() : (securityInfo != null ? securityInfo.getIssuerCode() : null));
            // 按证券大类确定内部报告的证券类型
            reportInBo.setSecurityType(resolveReportSecurityType(categoryType));
            reportInBo.setDataSource("uploaded");
            // 写入内部报告并回填主键 ID
            Long reportId = addInReport(reportInBo);
            // 将手工上传信评报告附件复制为该内部报告的附件
            sysAttachmentService.bindReportFileAttachments(reportId, handAttachments);
        }
    }

    /**
     * 股票整组终审落池后，按各日志的手工报告附件生成内部股票报告
     *
     * 执行顺序：
     * 1. 逐项查询股票日志手工报告，完整限定业务表和附件分类
     * 2. 查询全部投资池 ID → 全路径名称映射
     *
     * @param logList 日志列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void addInternalStockReportsOnFinish(List<StockAdjustLogBo> logList) {
        if (logList == null || logList.isEmpty()) {
            return;
        }
        Map<Long, String> paths = null;
        for (StockAdjustLogBo log : logList) {
            if (!AuditStatus.APPROVED.getCode().equals(log.getAuditStatus())) {
                throw new BizException("股票报告沉淀失败：调整尚未审批通过");
            }
            List<SysAttachmentBo> attachments = sysAttachmentService.queryHandStockReportAttachments(log.getId());
            if (attachments == null || attachments.isEmpty()) {
                continue;
            }
            if (paths == null) {
                paths = investmentPoolService.queryPoolFullNameMap();
            }
            String path = paths.get(log.getTargetPoolId());
            if (path == null || log.getStockName() == null) {
                throw new BizException("股票报告沉淀失败：投资池或股票名称无效");
            }
            ReportInBo report = new ReportInBo();
            report.setAuthorName(log.getAdjusterName());
            report.setReportTitle(log.getStockName() + log.getAdjustMode() + path + "报告");
            // 复用已有股票报告方向及类型字典
            report.setReportType(resolveReportType(CategoryType.STOCK.getCode(), log.getAdjustMode()));
            report.setSecurityCode(log.getStockCode());
            report.setSecurityType(CategoryType.STOCK.getCode());
            report.setDataSource("uploaded");
            Long reportId = addInReport(report);
            if (reportId == null) {
                throw new BizException("股票报告沉淀失败：内部报告写入失败");
            }
            sysAttachmentService.bindReportFileAttachments(reportId, attachments);
        }
    }

    /**
     * 基金整组终审落池后，按各日志的手工报告附件生成内部基金报告
     *
     * 执行顺序：
     * 1. 逐项校验日志已审批通过并查询未删除的手工基金报告附件
     * 2. 查询投资池全路径并写入内部报告，复用手工上传的物理附件
     *
     * @param logList 审批通过的基金调库日志列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void addInternalFundReportsOnFinish(List<FundAdjustLogBo> logList) {
        if (logList == null || logList.isEmpty()) {
            return;
        }
        Map<Long, String> paths = null;
        for (FundAdjustLogBo log : logList) {
            if (!AuditStatus.APPROVED.getCode().equals(log.getAuditStatus())) {
                throw new BizException("基金报告沉淀失败：调整尚未审批通过");
            }
            List<SysAttachmentBo> attachments = sysAttachmentService.queryHandFundReportAttachments(log.getId());
            if (attachments == null || attachments.isEmpty()) {
                continue;
            }
            if (paths == null) {
                paths = investmentPoolService.queryPoolFullNameMap();
            }
            String path = paths.get(log.getTargetPoolId());
            if (path == null || path.trim().isEmpty()) {
                path = log.getTargetPoolName();
            }
            String fundDisplayName = log.getFundName() != null && !log.getFundName().trim().isEmpty()
                    ? log.getFundName() : log.getFundShortName();
            if (path == null || fundDisplayName == null) {
                throw new BizException("基金报告沉淀失败：投资池或基金名称无效");
            }
            ReportInBo report = new ReportInBo();
            report.setAuthorName(log.getAdjusterName());
            report.setReportTitle(fundDisplayName + log.getAdjustMode() + path + "报告");
            // 按基金品种与调入调出方向确定内部报告类型
            report.setReportType(resolveReportType(CategoryType.FUND.getCode(), log.getAdjustMode()));
            report.setSecurityCode(log.getFundCode());
            report.setSecurityType(CategoryType.FUND.getCode());
            report.setDataSource("uploaded");
            Long reportId = addInReport(report);
            if (reportId == null) {
                throw new BizException("基金报告沉淀失败：内部报告写入失败");
            }
            sysAttachmentService.bindReportFileAttachments(reportId, attachments);
        }
    }

    /**
     * 根据证券大类与调入/调出方向映射内部报告类型
     *
     * 执行顺序：
     * 1. 先区分调入与调出
     * 2. 债券、基金和股票分别使用对应方向的报告类型，其余品种使用通用类型
     *
     * @param categoryType 证券大类（bond/fund/stock/company 等）
     * @param adjustMode 调整方向（调入/调出）
     * @return 报告类型
     */
    private String resolveReportType(String categoryType, String adjustMode) {
        boolean outbound = AdjustMode.OUT.getCode().equals(adjustMode);
        if (CategoryType.BOND.getCode().equals(categoryType)) {
            return outbound ? ReportType.BOND_OUT_REPORT.getCode() : ReportType.BOND_IN_REPORT.getCode();
        }
        if (CategoryType.FUND.getCode().equals(categoryType)) {
            return outbound ? ReportType.FUND_OUT_REPORT.getCode() : ReportType.FUND_IN_REPORT.getCode();
        }
        if (CategoryType.STOCK.getCode().equals(categoryType)) {
            return outbound ? ReportType.STOCK_OUT_REPORT.getCode() : ReportType.STOCK_IN_REPORT.getCode();
        }
        return ReportType.OTHER_REPORT.getCode();
    }

    /**
     * 根据证券大类映射内部报告证券类型，未匹配归为其他
     *
     * 执行顺序：
     * 1. 债券、基金、股票和主体沿用各自分类编码，其余分类返回 other
     *
     * @param categoryType 证券大类（bond/fund/stock/company 等）
     * @return 报告证券类型
     */
    private String resolveReportSecurityType(String categoryType) {
        if (CategoryType.BOND.getCode().equals(categoryType) || CategoryType.FUND.getCode().equals(categoryType)
                || CategoryType.STOCK.getCode().equals(categoryType) || CategoryType.COMPANY.getCode().equals(categoryType)) {
            return categoryType;
        }
        return "other";
    }

    /**
     * 新增内部报告记录，返回回填的主键 ID
     *
     * 执行顺序：
     * 1. 调用 Mapper 写入内部报告，再从保存对象读取回填的 ID
     *
     * @param bo 内部报告记录
     * @return 调入报告
     */
    public Long addInReport(ReportInBo bo) {
        reportMapper.addInReport(bo);
        return bo.getId();
    }
}
