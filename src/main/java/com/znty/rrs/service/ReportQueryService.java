package com.znty.rrs.service;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.BusinessDomain;
import com.znty.rrs.common.enums.CategoryType;
import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import com.znty.rrs.entity.reportquery.ReportQueryAttachmentDto;
import com.znty.rrs.entity.reportquery.ReportQueryDownloadReq;
import com.znty.rrs.entity.reportquery.ReportQueryReq;
import com.znty.rrs.entity.reportquery.ReportQueryRowDto;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.BusinessPermissionMapper;
import com.znty.rrs.mapper.ReportQueryMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.annotation.Resource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 按附件分页查询内部研报，并下载勾选的文件
 */
@Service
public class ReportQueryService {

    /** 研报查询数据访问组件 */
    @Resource
    private ReportQueryMapper reportQueryMapper;

    /** 页面业务入口查询组件，用于确定当前用户可见的业务范围 */
    @Resource
    private BusinessPermissionMapper businessPermissionMapper;

    /** 系统附件组件，用于定位已选文件 */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /**
     * 分页查询内部研报
     *
     * 每个有效附件占一行，无有效附件的研报保留一行，按用户业务域限制可见证券类型
     *
     * 执行顺序：
     * 1. 按当前用户业务域计算允许查看的证券类型，无权限时直接返回空页
     * 2. 按筛选条件和权限范围查询展开后的一页记录
     * 3. 返回本页记录和展开后的总行数
     *
     * @param req 报告筛选和分页条件
     * @return 本页研报记录及分页信息，未查到或无权限时记录列表为空
     */
    public PageResult<ReportQueryRowDto> queryReportPage(ReportQueryReq req) {
        // 1. 解析当前用户允许查看的证券类型，无任何业务域权限时直接返回空页
        List<String> allowedSecurityTypes = resolveAllowedSecurityTypes(req.getCurrentUserId());
        if (allowedSecurityTypes.isEmpty()) {
            return new PageResult<>(Collections.emptyList(), 0L, req.getPageIndex(), req.getPageSize());
        }
        // 2. 按筛选条件和权限范围查询展开后的一页记录
        PageHelper.startPage(req.getPageIndex(), req.getPageSize());
        List<ReportQueryRowDto> rows = reportQueryMapper.queryReportPage(req, allowedSecurityTypes);
        // 3. 返回按实际显示行计算的分页信息
        return new PageResult<>(rows, new PageInfo<>(rows).getTotal(), req.getPageIndex(), req.getPageSize());
    }

    /**
     * 下载勾选的内部研报附件
     *
     * 执行顺序：
     * 1. 未选附件或含无效 ID 时终止，重复 ID 只处理一次
     * 2. 按当前用户业务域计算允许访问的证券类型，无权限时终止
     * 3. 按 ID 和权限范围查询有效的内部研报附件，任一附件失效或越权时终止
     * 4. 一个附件读取原文件，多个附件打包为 ZIP，读取或打包失败时给出提示
     *
     * @param req 勾选的附件 ID 列表和当前用户 ID
     * @return 原文件或 ZIP 的内容
     */
    public byte[] downloadAttachments(ReportQueryDownloadReq req) {
        // 1. 检查是否选中了有效附件，重复 ID 只保留一个
        List<Long> ids = req.getAttachmentIds();
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BizException("请选择有效的研报附件");
        }
        List<Long> distinctIds = new ArrayList<>(new LinkedHashSet<>(ids));
        // 2. 解析当前用户允许访问的证券类型，无权限时拒绝下载
        List<String> allowedSecurityTypes = resolveAllowedSecurityTypes(req.getCurrentUserId());
        if (allowedSecurityTypes.isEmpty()) {
            throw new BizException("当前用户无权下载所选研报附件");
        }
        // 3. 查询权限内可下载的附件，有附件已失效或无权访问时提示重新选择
        List<ReportQueryAttachmentDto> attachments = reportQueryMapper.queryReportAttachmentsByIds(distinctIds, allowedSecurityTypes);
        if (attachments.size() != distinctIds.size()) {
            throw new BizException("所选研报附件已失效或无权访问，请刷新列表后重新选择");
        }
        // 4. 一个附件读取原文件，多个附件打包为 ZIP
        try {
            if (attachments.size() == 1) {
                // 定位原文件，缺失时提示具体研报和附件
                return Files.readAllBytes(resolveReportDownloadPath(attachments.get(0)));
            }
            // 打包本次选择的所有文件
            return zipAttachments(attachments);
        } catch (IOException e) {
            throw new BizException("研报附件下载失败");
        }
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
     * 定位可供下载的研报附件
     *
     * 执行顺序：
     * 1. 准备报告标题、附件原始文件名和 ID，名称为空时使用「未填写」
     * 2. 查找存储文件，文件缺失时使用上述信息指出具体附件
     *
     * @param attachment 有效的内部研报附件
     * @return 已确认存在的附件文件路径
     */
    private Path resolveReportDownloadPath(ReportQueryAttachmentDto attachment) {
        // 1. 准备缺文件时要显示的报告和附件信息
        String reportTitle = StringUtils.hasText(attachment.getReportTitle()) ? attachment.getReportTitle() : "未填写";
        String attachmentName = StringUtils.hasText(attachment.getOriginalFileName())
                ? attachment.getOriginalFileName() : "未填写";
        String description = "报告标题：" + reportTitle + "，附件名称：" + attachmentName + "，附件 ID：" + attachment.getId();
        // 2. 在附件存储目录内查找文件
        return sysAttachmentService.resolveDownloadPath(attachment.getFileName(), description);
    }

    /**
     * 将选中的文件压缩到同一个 ZIP
     *
     * 执行顺序：
     * 1. 取原始文件名的最后一段，没有可用名称时用附件 ID 命名
     * 2. 同名文件在扩展名前加编号，确保每个文件都能单独解压
     * 3. 逐个查找并写入文件，任何文件缺失时终止，全部写完后返回压缩包
     *
     * @param attachments 有效的内部研报附件
     * @return ZIP 文件内容
     * @throws IOException 文件读取或打包失败
     */
    private byte[] zipAttachments(List<ReportQueryAttachmentDto> attachments) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        Set<String> entryNames = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(content)) {
            for (ReportQueryAttachmentDto attachment : attachments) {
                // 1. 取原始文件名的最后一段，避免把旧数据里的目录写进 ZIP
                String originalName = attachment.getOriginalFileName();
                String name = originalName == null ? "" : StringUtils.getFilename(originalName.replace('\\', '/')).trim();
                if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                    name = "附件-" + attachment.getId();
                }
                // 2. 同名文件在扩展名前加编号，保留各自的文件类型
                int extensionStart = name.lastIndexOf('.');
                String stem = extensionStart > 0 ? name.substring(0, extensionStart) : name;
                String extension = extensionStart > 0 ? name.substring(extensionStart) : "";
                String entryName = name;
                int number = 2;
                while (!entryNames.add(entryName.toLowerCase(Locale.ROOT))) {
                    entryName = stem + " (" + number++ + ")" + extension;
                }
                // 3. 查找当前附件后直接写入 ZIP，缺失时提示具体文件
                Path filePath = resolveReportDownloadPath(attachment);
                zip.putNextEntry(new ZipEntry(entryName));
                Files.copy(filePath, zip);
                zip.closeEntry();
            }
        }
        return content.toByteArray();
    }
}
