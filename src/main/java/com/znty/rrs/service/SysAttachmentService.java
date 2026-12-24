package com.znty.rrs.service;

import com.znty.rrs.common.enums.BusinessDomain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.znty.rrs.common.enums.AttachmentPurpose;
import com.znty.rrs.common.enums.AttachmentCategory;
import com.znty.rrs.common.enums.AuditStatus;

import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.SysAttachmentMapper;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.SysAttachmentBo;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.sysattachment.SysAttachmentDto;
import com.znty.rrs.entity.sysattachment.SysAttachmentReq;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理调库申请和报告使用的系统附件
 *
 * 保存上传文件，并按提交项引用的文件索引将报告和材料绑定到对应调库日志
 * 支持复用已存在的报告库附件及修改时取消绑定，页面下载时读取附件记录和对应文件
 */
@Service
public class SysAttachmentService {

    /** 调库日志表名称 */
    private static final String ADJUST_LOG_TABLE = "ip_adjust_log";

    /** 基金调库日志关联表 */
    private static final String FUND_ADJUST_LOG_TABLE = "ip_adjust_log_fund";

    /** 股票调库日志关联表 */
    private static final String STOCK_ADJUST_LOG_TABLE = "ip_adjust_log_stock";

    /** 基金日志允许继承的报告和材料附件分类 */
    private static final Set<String> FUND_ATTACHMENT_CATEGORIES = new HashSet<>(Arrays.asList(
            AttachmentCategory.FUND_REPORT_HAND.getCode(), AttachmentCategory.FUND_REPORT_IN.getCode(),
            AttachmentCategory.FUND_REPORT_OUT.getCode(), AttachmentCategory.FUND_MATERIAL_HAND.getCode(),
            AttachmentCategory.FUND_MATERIAL_IN.getCode(), AttachmentCategory.FUND_MATERIAL_OUT.getCode()));

    /** 内部报告库附件分类 */
    private static final String CATEGORY_REPORT_IN = "report_in";

    /** 外部报告库附件分类 */
    private static final String CATEGORY_REPORT_OUT = "report_out";

    /** 支持的文件扩展名 */
    private static final Set<String> ALLOWED_FILE_TYPES =
            new HashSet<>(Arrays.asList("xls", "xlsx", "pdf", "doc", "docx", "json"));

    /** 日期目录格式 */
    private static final DateTimeFormatter DATE_DIRECTORY_FORMATTER = DateTimeFormatter.BASIC_ISO_DATE;

    /** 附件文件名时间格式 */
    private static final DateTimeFormatter FILE_NAME_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /** 解析前端传入的原始文件名 JSON 数组 */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** 附件数据访问组件 */
    @Resource
    private SysAttachmentMapper sysAttachmentMapper;

    /** 附件存储根目录 */
    @Value("${rrs.attachment.storage-path:D:/uploads/znty_rrs}")
    private String storagePath;

    /**
     * 初始化附件存储目录
     *
     * 执行顺序：
     * 1. 默认 Windows 路径在 Linux 上运行时自动切换为 Linux 路径（环境变量覆盖时不切换）
     * 2. 获取正式文件目录
     */
    @PostConstruct
    public void initializeStorage() {
        // 默认 Windows 路径在 Linux 上运行时自动切换为 Linux 路径（环境变量覆盖时不切换）
        if ("D:/uploads/znty_rrs".equals(storagePath)
                && !System.getProperty("os.name", "").toLowerCase().contains("win")) {
            storagePath = "/app/uploads/znty_rrs";
        }
        try {
            // 创建正式文件目录，供后续附件保存使用
            Files.createDirectories(resolveFileRoot());
        } catch (IOException e) {
            throw new IllegalStateException("初始化附件存储目录失败：" + storagePath, e);
        }
    }

    /**
     * 创建本次提交的文件上下文（无前端原始文件名列表）
     *
     * 执行顺序：
     * 1. 带入上传文件和上传人，原始文件名列表留空并按默认口径创建附件上下文
     *
     * @param files 本次提交的文件列表
     * @param uploaderId 上传人 ID
     * @return 本次提交的文件上下文
     */
    public SubmissionFiles createSubmissionFiles(List<MultipartFile> files, String uploaderId) {
        // 复用支持前端原始文件名的提交入口
        return createSubmissionFiles(files, uploaderId, null);
    }

    /**
     * 创建本次提交的文件上下文
     *
     * {@code originalFileNameList} 与 {@code files} 同序；公司环境 multipart 中文名可能乱码，
     * 优先用前端显式传入的原始名落库
     *
     * 执行顺序：
     * 1. 检查上传人 ID 不能为空
     * 2. 核对前端原始文件名与本次提交文件的数量
     * 3. 逐项校验提交文件及已解析的原始文件名
     * 4. 按下标取原始文件名：列表有效值优先，否则回退 multipart 自带文件名
     *
     * @param files 本次提交的文件列表
     * @param uploaderId 上传人 ID
     * @param originalFileNameList 与文件列表同序的前端原始文件名
     * @return 本次提交的文件上下文
     */
    public SubmissionFiles createSubmissionFiles(List<MultipartFile> files, String uploaderId,
                                                 List<String> originalFileNameList) {
        if (uploaderId == null || uploaderId.trim().isEmpty()) {
            throw new BizException("上传人 ID 不能为空");
        }
        List<MultipartFile> fileList = files == null ? new ArrayList<MultipartFile>() : files;
        // 核对前端原始文件名与本次提交文件的数量
        List<String> nameList = normalizeOriginalFileNameList(originalFileNameList, fileList.size());
        for (int i = 0; i < fileList.size(); i++) {
            // 校验单个提交文件（优先用前端原始名）
            validateFile(fileList.get(i), resolveOriginalFileName(fileList.get(i), nameList, i));
        }
        return new SubmissionFiles(fileList, uploaderId, nameList);
    }

    /**
     * 创建整批共享物理文件的提交上下文，各业务记录仍独立绑定附件
     *
     * 执行顺序：
     * 1. 复用普通提交的文件类型、上传人和原始文件名校验
     *
     * @param files 本次提交的文件列表
     * @param uploaderId 上传人 ID
     * @param originalFileNameList 与文件列表同序的前端原始文件名
     * @return 跨业务记录复用物理文件的提交上下文
     */
    public SubmissionFiles createSharedSubmissionFiles(List<MultipartFile> files, String uploaderId,
                                                       List<String> originalFileNameList) {
        // 复用普通提交的文件类型、上传人和原始文件名校验
        SubmissionFiles submissionFiles = createSubmissionFiles(files, uploaderId, originalFileNameList);
        submissionFiles.shareAcrossRecords = true;
        return submissionFiles;
    }

    /**
     * 在写业务日志前校验上传索引，只读取上下文，不保存物理文件
     *
     * 执行顺序：
     * 1. 检查本地文件索引必须通过 multipart 同时上传对应文件
     *
     * @param submissionFiles 本次提交的上传上下文，可为空
     * @param fileIndexes 待绑定的本次上传文件下标
     */
    public void validateSubmissionFileIndexes(SubmissionFiles submissionFiles, List<Integer> fileIndexes) {
        if (fileIndexes == null || fileIndexes.isEmpty()) {
            return;
        }
        if (submissionFiles == null) {
            throw new BizException("本地文件索引必须通过 multipart 同时上传对应文件");
        }
        for (Integer fileIndex : fileIndexes) {
            if (fileIndex == null || fileIndex < 0 || fileIndex >= submissionFiles.files.size()) {
                throw new BizException("附件文件下标不合法：" + fileIndex);
            }
        }
    }

    /**
     * 解析前端 FormData 字段 {@code originalFileNameListJson}（JSON 数组字符串）
     * 空/空白返回 null；非法 JSON 抛业务异常
     *
     * 执行顺序：
     * 1. 字段为空或只含空白时返回 null，有值时解析为文件名列表，格式无效时提示须传 JSON 数组
     *
     * @param originalFileNameListJson 前端传入的原始文件名 JSON 数组
     * @return 解析后的原始文件名列表，未提供文件名 JSON 时返回 null
     */
    public List<String> parseOriginalFileNameListJson(String originalFileNameListJson) {
        if (originalFileNameListJson == null || originalFileNameListJson.trim().isEmpty()) {
            return null;
        }
        try {
            List<String> names = OBJECT_MAPPER.readValue(originalFileNameListJson.trim(),
                    new TypeReference<List<String>>() {
                    });
            return names;
        } catch (IOException e) {
            throw new BizException("原始文件名列表格式错误，须为 JSON 数组");
        }
    }

    /**
     * 解析单文件上传的原始文件名（Excel 导入等）：优先取列表首项，否则回退 multipart 文件名
     *
     * 执行顺序：
     * 1. 检查原始文件名列表数量须与上传文件数量一致
     * 2. 取得前端原始文件名，缺失时回退到 multipart 文件名
     *
     * @param file 单文件上传内容
     * @param originalFileNameList 前端传入的原始文件名列表
     * @return 解析后的原始文件名
     */
    public String resolveUploadOriginalFileName(MultipartFile file, List<String> originalFileNameList) {
        List<String> nameList = originalFileNameList;
        if (nameList != null && nameList.size() != 1 && file != null && !file.isEmpty()) {
            throw new BizException("原始文件名列表数量须与上传文件数量一致");
        }
        // 取得前端原始文件名，缺失时回退到 multipart 文件名
        return resolveOriginalFileName(file, nameList, 0);
    }

    /**
     * 将本次提交文件绑定到证券调库日志
     *
     * 执行顺序：
     * 1. 使用证券调库日志表绑定原有附件提交入口
     *
     * @param adjustLogId 证券调库日志 ID
     * @param fileIndexes 本次提交文件的索引
     * @param attachmentCategory 附件分类编码
     * @param submissionFiles 本次提交文件上下文
     */
    public void bindAttachments(Long adjustLogId, List<Integer> fileIndexes,
                                String attachmentCategory, SubmissionFiles submissionFiles) {
        // 使用证券调库日志表绑定原有附件提交入口
        bindAttachments(ADJUST_LOG_TABLE, adjustLogId, fileIndexes, attachmentCategory, submissionFiles);
    }

    /**
     * 将本次提交文件绑定到指定业务表记录
     *
     * 执行顺序：
     * 1. 检查绑定附件失败：关联表名和业务记录 ID 不能为空
     * 2. 限定业务表，防止附件关联到其他模块
     * 3. 绑定附件失败：附件分类与业务不匹配时终止处理
     * 4. 检查绑定附件失败：提交文件上下文不能为空
     * 5. 逐项新增附件
     *
     * @param tableName 附件关联的业务表名
     * @param mainId 业务记录 ID
     * @param fileIndexes 本次提交文件的索引
     * @param attachmentCategory 附件分类编码
     * @param submissionFiles 本次提交文件上下文
     */
    public void bindAttachments(String tableName, Long mainId, List<Integer> fileIndexes,
                                String attachmentCategory, SubmissionFiles submissionFiles) {
        if (fileIndexes == null || fileIndexes.isEmpty()) {
            return;
        }
        if (tableName == null || tableName.trim().isEmpty() || mainId == null) {
            throw new BizException("绑定附件失败：关联表名和业务记录 ID 不能为空");
        }
        // 限定业务表，防止附件关联到其他模块
        validateAdjustTable(tableName.trim());
        String reportHand = STOCK_ADJUST_LOG_TABLE.equals(tableName.trim()) ? AttachmentCategory.STOCK_REPORT_HAND.getCode()
                : (FUND_ADJUST_LOG_TABLE.equals(tableName.trim()) ? AttachmentCategory.FUND_REPORT_HAND.getCode() : AttachmentCategory.CREDIT_REPORT_HAND.getCode());
        String materialHand = STOCK_ADJUST_LOG_TABLE.equals(tableName.trim()) ? AttachmentCategory.STOCK_MATERIAL_HAND.getCode()
                : (FUND_ADJUST_LOG_TABLE.equals(tableName.trim()) ? AttachmentCategory.FUND_MATERIAL_HAND.getCode() : AttachmentCategory.MATERIAL_HAND.getCode());
        if (!reportHand.equals(attachmentCategory) && !materialHand.equals(attachmentCategory)) {
            throw new BizException("绑定附件失败：附件分类与业务不匹配");
        }
        if (submissionFiles == null) {
            throw new BizException("绑定附件失败：提交文件上下文不能为空");
        }
        for (Integer fileIndex : new LinkedHashSet<>(fileIndexes)) {
            // 按文件下标保存提交文件，并取得当前业务记录对应的存储信息
            StoredFile storedFile = submissionFiles.resolveStoredFile(fileIndex, attachmentCategory, mainId);
            SysAttachmentBo bo = new SysAttachmentBo();
            bo.setTableName(tableName.trim());
            bo.setMainId(mainId);
            bo.setAttachmentCategory(attachmentCategory);
            bo.setFileType(storedFile.fileType);
            bo.setOriginalFileName(storedFile.originalFileName);
            bo.setNewFileName(storedFile.newFileName);
            bo.setFileSize(storedFile.fileSize);
            bo.setContentType(storedFile.contentType);
            bo.setFullUrl("/api/v1/attachments/downloadAttachment");
            bo.setFileName(storedFile.relativeFileName);
            bo.setUploaderId(submissionFiles.uploaderId);
            // 将文件信息绑定到指定业务记录
            sysAttachmentMapper.addAttachment(bo);
        }
    }

    /**
     * 将报告库附件复制绑定到证券调库日志
     *
     * 执行顺序：
     * 1. 使用证券调库日志表绑定原有报告库复制入口
     *
     * @param adjustLogId 证券调库日志 ID
     * @param sourceAttachmentIds 报告库来源附件 ID
     * @param attachmentPurpose 报告或其他材料用途
     * @param uploaderId 上传人 ID
     */
    public void copyReportAttachments(Long adjustLogId, List<Long> sourceAttachmentIds, String attachmentPurpose,
                                      String uploaderId) {
        // 使用证券调库日志表绑定原有报告库复制入口
        copyReportAttachments(ADJUST_LOG_TABLE, adjustLogId, sourceAttachmentIds, attachmentPurpose, uploaderId);
    }

    /**
     * 将报告库附件复制绑定到指定业务表记录
     *
     * 执行顺序：
     * 1. 检查复制报告附件失败：关联表名和业务记录 ID 不能为空
     * 2. 限定业务表，防止附件关联到其他模块
     * 3. 复制报告附件失败：附件分类不合法时终止处理
     * 4. 按ID 列表查询附件列表
     * 5. 逐项校验复制来源必须为报告库附件
     * 6. 根据报告库来源和调库附件用途解析落库分类
     *
     * @param tableName 附件关联的业务表名
     * @param mainId 业务记录 ID
     * @param sourceAttachmentIds 报告库来源附件 ID
     * @param attachmentPurpose 报告或其他材料用途
     * @param uploaderId 上传人 ID
     */
    public void copyReportAttachments(String tableName, Long mainId, List<Long> sourceAttachmentIds,
                                      String attachmentPurpose, String uploaderId) {
        if (sourceAttachmentIds == null || sourceAttachmentIds.isEmpty()) {
            return;
        }
        if (tableName == null || tableName.trim().isEmpty() || mainId == null) {
            throw new BizException("复制报告附件失败：关联表名和业务记录 ID 不能为空");
        }
        // 限定业务表，防止附件关联到其他模块
        validateAdjustTable(tableName.trim());
        if (!AttachmentPurpose.CREDIT_REPORT.getCode().equals(attachmentPurpose) && !AttachmentPurpose.MATERIAL.getCode().equals(attachmentPurpose)) {
            throw new BizException("复制报告附件失败：附件分类不合法");
        }
        List<Long> distinctIds = new ArrayList<>(new LinkedHashSet<>(sourceAttachmentIds));
        List<SysAttachmentBo> sourceAttachments = sysAttachmentMapper.queryAttachmentListByIds(distinctIds);
        sourceAttachments = sourceAttachments == null ? new ArrayList<SysAttachmentBo>() : sourceAttachments;
        if (sourceAttachments.size() != distinctIds.size()) {
            throw new BizException("复制报告附件失败：存在无效报告附件 ID");
        }
        for (SysAttachmentBo source : sourceAttachments) {
            // 校验复制来源必须为报告库附件
            validateReportSourceAttachment(source);
            // 根据报告库来源解析落库分类
            String attachmentCategory = resolveAdjustLogReportCategory(
                    source, attachmentPurpose, tableName.trim());
            SysAttachmentBo bo = new SysAttachmentBo();
            bo.setTableName(tableName.trim());
            bo.setMainId(mainId);
            bo.setAttachmentCategory(attachmentCategory);
            bo.setFileType(source.getFileType());
            bo.setSourceAttachmentId(source.getId());
            bo.setOriginalFileName(source.getOriginalFileName());
            bo.setNewFileName(source.getNewFileName());
            bo.setFileSize(source.getFileSize());
            bo.setContentType(source.getContentType());
            bo.setFullUrl("/api/v1/attachments/downloadAttachment");
            bo.setFileName(source.getFileName());
            bo.setUploaderId(uploaderId);
            // 复用报告库物理文件并保存当前业务记录的附件关联
            sysAttachmentMapper.addAttachment(bo);
        }
    }

    /**
     * 供临时基金转正的后端流程继承同池已通过日志的附件关联，保留原分类并复用物理文件
     *
     * 执行顺序：
     * 1. 限定不同日志之间的关联复制，并校验登记复制操作的经办人
     * 2. 从后端日志核实来源和目标属于同池且均已通过审批
     * 3. 先校验全部来源关联和分类，防止部分复制或静默丢弃非法附件
     * 4. 只新增目标日志的附件关联，沿用原文件标识、路径及分类
     *
     * @param sourceLogId 原已在池记录对应的基金调库日志 ID
     * @param targetLogId 本次代码替换生成的已通过基金调库日志 ID
     * @param operatorId 执行代码替换的经办人 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void copyFundAdjustAttachments(Long sourceLogId, Long targetLogId, String operatorId) {
        // 1. 限定不同日志之间的关联复制，并校验登记复制操作的经办人
        if (sourceLogId == null || targetLogId == null || sourceLogId <= 0 || targetLogId <= 0
                || sourceLogId.equals(targetLogId)) {
            throw new BizException("基金附件继承失败：来源和目标日志 ID 必须为不同的有效 ID");
        }
        if (operatorId == null || operatorId.trim().isEmpty()) {
            throw new BizException("基金附件继承失败：经办人 ID 不能为空");
        }
        // 2. 从后端日志核实来源和目标属于同池且均已通过审批
        FundAdjustLogBo sourceLog = sysAttachmentMapper.queryFundAdjustLogById(sourceLogId);
        FundAdjustLogBo targetLog = sysAttachmentMapper.queryFundAdjustLogById(targetLogId);
        if (sourceLog == null || targetLog == null || sourceLog.getTargetPoolId() == null
                || !sourceLog.getTargetPoolId().equals(targetLog.getTargetPoolId())
                || !AuditStatus.APPROVED.getCode().equals(sourceLog.getAuditStatus())
                || !AuditStatus.APPROVED.getCode().equals(targetLog.getAuditStatus())) {
            throw new BizException("基金附件继承失败：来源和目标必须是同一投资池的已通过基金日志");
        }
        // 3. 先校验全部来源关联和分类，防止部分复制或静默丢弃非法附件
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryFundAdjustAttachmentList(sourceLogId);
        for (SysAttachmentBo source : attachments) {
            if (!FUND_ADJUST_LOG_TABLE.equals(source.getTableName()) || !sourceLogId.equals(source.getMainId())
                    || !FUND_ATTACHMENT_CATEGORIES.contains(source.getAttachmentCategory())
                    || source.getFileName() == null || source.getFileName().trim().isEmpty()) {
                throw new BizException("基金附件继承失败：来源附件关联、分类或物理文件标识无效，附件 ID：" + source.getId());
            }
        }
        // 4. 只新增目标日志的附件关联，沿用原文件标识、路径及分类
        for (SysAttachmentBo source : attachments) {
            SysAttachmentBo copied = new SysAttachmentBo();
            copied.setTableName(FUND_ADJUST_LOG_TABLE);
            copied.setMainId(targetLogId);
            copied.setAttachmentCategory(source.getAttachmentCategory());
            copied.setSourceAttachmentId(source.getSourceAttachmentId());
            copied.setFileType(source.getFileType());
            copied.setOriginalFileName(source.getOriginalFileName());
            copied.setNewFileName(source.getNewFileName());
            copied.setFileSize(source.getFileSize());
            copied.setContentType(source.getContentType());
            copied.setFullUrl(source.getFullUrl());
            copied.setFileName(source.getFileName());
            copied.setUploaderId(operatorId.trim());
            if (sysAttachmentMapper.addAttachment(copied) != 1) {
                throw new BizException("基金附件继承失败：附件关联写入失败");
            }
        }
    }

    /**
     * 校验报告库来源附件真实存在且与报告限制匹配，适用于债券信评报告和基金报告
     *
     * 执行顺序：
     * 1. 按ID 列表查询附件列表
     * 2. 存在无效或已删除的报告附件 ID时终止处理
     * 3. 逐项校验复制来源必须为报告库附件
     *
     * @param sourceAttachmentIds 报告库附件 ID 列表
     * @param internalRequired 是否必须来自内部报告库
     */
    public void validateCreditReportSources(List<Long> sourceAttachmentIds, boolean internalRequired) {
        if (sourceAttachmentIds == null || sourceAttachmentIds.isEmpty()) {
            return;
        }
        List<Long> distinctIds = new ArrayList<>(new LinkedHashSet<>(sourceAttachmentIds));
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryAttachmentListByIds(distinctIds);
        attachments = attachments == null ? new ArrayList<SysAttachmentBo>() : attachments;
        if (attachments.size() != distinctIds.size()) {
            throw new BizException("报告校验失败：存在无效或已删除的报告附件 ID");
        }
        for (SysAttachmentBo attachment : attachments) {
            // 校验附件必须来自合法报告库及对应报告分类
            validateReportSourceAttachment(attachment);
            if (internalRequired && !("rrs_report_in".equals(attachment.getTableName())
                    && CATEGORY_REPORT_IN.equals(attachment.getAttachmentCategory()))) {
                throw new BizException("报告校验失败：投资池要求使用有效的内部研究报告");
            }
        }
    }

    /**
     * 逻辑删除指定调库日志下的附件
     *
     * 执行顺序：
     * 1. 检查删除附件失败：调库日志 ID 不能为空
     * 2. 按ID 列表查询附件列表
     * 3. 删除附件失败：存在无效附件 ID时终止处理
     * 4. 确认全部指定附件均已逻辑删除
     * 5. 删除附件失败：附件状态已变化时终止处理
     *
     * @param adjustLogId 调库日志 ID
     * @param attachmentIds 待删除的附件 ID 列表
     */
    public void deleteAdjustLogAttachments(Long adjustLogId, List<Long> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        if (adjustLogId == null) {
            throw new BizException("删除附件失败：调库日志 ID 不能为空");
        }
        List<Long> distinctIds = new ArrayList<>(new LinkedHashSet<>(attachmentIds));
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryAttachmentListByIds(distinctIds);
        attachments = attachments == null ? new ArrayList<SysAttachmentBo>() : attachments;
        if (attachments.size() != distinctIds.size()) {
            throw new BizException("删除附件失败：存在无效附件 ID");
        }
        for (SysAttachmentBo attachment : attachments) {
            // 校验待删除附件属于指定调库记录
            if (!ADJUST_LOG_TABLE.equals(attachment.getTableName())
                    || !adjustLogId.equals(attachment.getMainId())) {
                throw new BizException("删除附件失败：附件不属于当前调库记录，附件 ID：" + attachment.getId());
            }
        }
        // 确认全部指定附件均已逻辑删除
        int updated = sysAttachmentMapper.deleteAttachmentByIdsList(adjustLogId, distinctIds);
        if (updated != distinctIds.size()) {
            throw new BizException("删除附件失败：附件状态已变化，请刷新后重试");
        }
    }

    /**
     * 核实选择的股票研究报告来源，报告必须属于当前股票
     *
     * 执行顺序：
     * 1. 未传入来源附件时结束校验
     * 2. 校验所选报告附件仍然有效，并按投资池要求核对报告库来源
     * 3. 查询附件对应的股票报告，报告已删除或不属于当前股票时终止处理
     *
     * @param ids 本次选择的股票研究报告来源附件 ID 列表
     * @param stockCode 当前股票代码，用于定位当前股票
     * @param internalOnly 是否仅接受内部报告库的股票研究报告附件
     */
    public void validateStockReportSources(List<Long> ids, String stockCode, boolean internalOnly) {
        // 1. 没有报告来源附件时结束校验
        if (ids == null || ids.isEmpty()) {
            return;
        }
        // 2. 先核对来源附件有效性及报告库限制
        validateCreditReportSources(ids, internalOnly);
        // 3. 逐个确认附件对应的有效股票报告属于当前股票
        List<SysAttachmentBo> sources = sysAttachmentMapper.queryAttachmentListByIds(new ArrayList<>(new LinkedHashSet<>(ids)));
        for (SysAttachmentBo source : sources) {
            if (sysAttachmentMapper.queryMatchingStockReportSourceCount(source.getTableName(), source.getMainId(), stockCode) != 1) {
                throw new BizException("股票报告与当前股票不匹配或报告已删除，附件 ID：" + source.getId());
            }
        }
    }

    /**
     * 复核股票调库已绑定的报告是否满足目标池要求
     *
     * 用于终审或修改后复核，重新确认报告库附件仍有效并属于当前股票
     *
     * 执行顺序：
     * 1. 检查报告限制配置属于允许的取值
     * 2. 读取股票调库附件，区分手工上传与报告库来源，并复核报告有效性和股票归属
     * 3. 按目标池限制确认已有报告，要求内部报告时须存在有效的内部报告库附件
     *
     * @param logId 当前股票调库日志 ID
     * @param stockCode 当前股票代码，用于定位当前股票
     * @param restriction 目标池报告限制，none=无需报告，any=需要报告，internal=需要内部报告
     */
    public void validateStockBoundReports(Long logId, String stockCode, String restriction) {
        // 1. 检查报告限制配置属于允许的取值
        if (restriction != null && !"none".equals(restriction) && !"any".equals(restriction) && !"internal".equals(restriction)) {
            throw new BizException("股票池报告限制配置无效：" + restriction);
        }
        // 2. 读取股票调库附件，区分手工上传与报告库来源，并复核报告有效性和股票归属
        boolean hasReport = false;
        boolean hasInternal = false;
        for (SysAttachmentBo attachment : sysAttachmentMapper.queryStockAdjustAttachmentList(logId)) {
            String category = attachment.getAttachmentCategory();
            if (AttachmentCategory.STOCK_REPORT_HAND.getCode().equals(category)) {
                hasReport = true;
            } else if (AttachmentCategory.STOCK_REPORT_IN.getCode().equals(category)
                    || AttachmentCategory.STOCK_REPORT_OUT.getCode().equals(category)) {
                boolean internal = AttachmentCategory.STOCK_REPORT_IN.getCode().equals(category);
                if (sysAttachmentMapper.queryMatchingStockBoundReportCount(attachment.getFileName(), stockCode, internal) == 0) {
                    throw new BizException("股票日志报告来源已失效或股票归属不一致，附件 ID：" + attachment.getId());
                }
                hasReport = true;
                hasInternal |= internal;
            }
        }
        // 3. 按目标池限制确认已有报告，要求内部报告时须存在有效的内部报告库附件
        if (("any".equals(restriction) && !hasReport) || ("internal".equals(restriction) && !hasInternal)) {
            throw new BizException("股票日志报告不符合投资池报告限制，调整日志 ID：" + logId);
        }
    }

    /**
     * 复核股票调库已绑定的其他材料是否满足目标池要求
     *
     * 执行顺序：
     * 1. 检查其他材料限制配置属于允许的取值
     * 2. 读取股票调库附件，区分手工上传与报告库来源并核对来源有效
     * 3. 按目标池限制确认已有其他材料，要求内部研究报告时须存在有效的内部报告库附件
     *
     * @param logId 当前股票调库日志 ID
     * @param restriction 目标池其他材料限制，none=不限制，any=任意一份其他材料，internal=必须是内部研究报告
     */
    public void validateStockBoundMaterials(Long logId, String restriction) {
        // 1. 检查其他材料限制配置属于允许的取值
        if (restriction != null && !restriction.isEmpty()
                && !"none".equals(restriction) && !"any".equals(restriction) && !"internal".equals(restriction)) {
            throw new BizException("股票池其他材料限制配置无效：" + restriction);
        }
        // 2. 读取股票调库附件，区分手工上传与报告库来源并核对来源有效
        boolean hasMaterial = false;
        boolean hasInternal = false;
        List<Long> sourceIds = new ArrayList<>();
        List<Long> internalSourceIds = new ArrayList<>();
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryStockAdjustAttachmentList(logId);
        if (attachments != null) {
            for (SysAttachmentBo attachment : attachments) {
                String category = attachment.getAttachmentCategory();
                if (AttachmentCategory.STOCK_MATERIAL_HAND.getCode().equals(category)) {
                    hasMaterial = true;
                } else if (AttachmentCategory.STOCK_MATERIAL_IN.getCode().equals(category)) {
                    hasMaterial = true;
                    hasInternal = true;
                    if (attachment.getSourceAttachmentId() != null) {
                        internalSourceIds.add(attachment.getSourceAttachmentId());
                    }
                } else if (AttachmentCategory.STOCK_MATERIAL_OUT.getCode().equals(category)) {
                    hasMaterial = true;
                    if (attachment.getSourceAttachmentId() != null) {
                        sourceIds.add(attachment.getSourceAttachmentId());
                    }
                }
            }
        }
        if (!internalSourceIds.isEmpty()) {
            validateCreditReportSources(internalSourceIds, true);
        }
        if (!sourceIds.isEmpty()) {
            validateCreditReportSources(sourceIds, false);
        }
        // 3. 按目标池限制确认已有其他材料，要求内部研究报告时须存在有效的内部报告库附件
        if (("any".equals(restriction) && !hasMaterial) || ("internal".equals(restriction) && !hasInternal)) {
            throw new BizException("股票日志其他材料不符合投资池其他材料限制，调整日志 ID：" + logId);
        }
    }

    /**
     * 按调库日志 ID 查询未删除的基金手工报告附件
     *
     * 执行顺序：
     * 1. 校验调库日志 ID 非空后查询未删除的手工基金报告附件
     *
     * @param adjustLogId 基金调库日志 ID
     * @return 手工上传的基金报告附件列表
     */
    public List<SysAttachmentBo> queryHandFundReportAttachments(Long adjustLogId) {
        if (adjustLogId == null) {
            throw new BizException("调库日志 ID 不能为空");
        }
        return sysAttachmentMapper.queryHandFundReportAttachments(adjustLogId);
    }

    /**
     * 复核基金调库已绑定的报告是否满足目标池要求
     *
     * 执行顺序：
     * 1. 校验报告限制配置取值合法
     * 2. 读取基金调库已绑定附件，区分手工上传与报告库来源
     * 3. 核对来源附件引用的报告库附件仍有效，再按目标池限制确认是否满足要求
     *
     * @param logId 当前基金调库日志 ID
     * @param restriction 目标池报告限制，none=无需报告，any=需要报告，internal=需要内部报告
     */
    public void validateFundBoundReports(Long logId, String restriction) {
        // 1. 检查报告限制配置属于允许的取值
        if (restriction != null && !"none".equals(restriction) && !"any".equals(restriction) && !"internal".equals(restriction)) {
            throw new BizException("基金池报告限制配置无效：" + restriction);
        }
        // 2. 读取基金调库已绑定附件，区分手工上传与报告库来源
        boolean hasReport = false;
        boolean hasInternal = false;
        List<Long> sourceIds = new ArrayList<>();
        List<Long> internalSourceIds = new ArrayList<>();
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryFundAdjustAttachmentList(logId);
        if (attachments != null) {
            for (SysAttachmentBo attachment : attachments) {
                String category = attachment.getAttachmentCategory();
                if (AttachmentCategory.FUND_REPORT_HAND.getCode().equals(category)) {
                    hasReport = true;
                } else if (AttachmentCategory.FUND_REPORT_IN.getCode().equals(category)) {
                    hasReport = true;
                    hasInternal = true;
                    if (attachment.getSourceAttachmentId() != null) {
                        internalSourceIds.add(attachment.getSourceAttachmentId());
                    }
                } else if (AttachmentCategory.FUND_REPORT_OUT.getCode().equals(category)) {
                    hasReport = true;
                    if (attachment.getSourceAttachmentId() != null) {
                        sourceIds.add(attachment.getSourceAttachmentId());
                    }
                }
            }
        }
        // 3. 复核引用的报告库来源附件仍有效，再按目标池限制确认是否满足要求
        if (!internalSourceIds.isEmpty()) {
            validateCreditReportSources(internalSourceIds, true);
        }
        if (!sourceIds.isEmpty()) {
            validateCreditReportSources(sourceIds, false);
        }
        if (("any".equals(restriction) && !hasReport) || ("internal".equals(restriction) && !hasInternal)) {
            throw new BizException("基金日志报告不符合投资池报告限制，调整日志 ID：" + logId);
        }
    }

    /**
     * 复核基金调库已绑定的其他材料是否满足目标池要求
     *
     * 执行顺序：
     * 1. 检查其他材料限制配置属于允许的取值
     * 2. 读取基金调库已绑定附件，区分手工上传与报告库来源
     * 3. 核对引用的报告库来源附件仍有效，再按目标池限制确认是否满足要求
     *
     * @param logId 当前基金调库日志 ID
     * @param restriction 目标池其他材料限制，none=不限制，any=任意一份其他材料，internal=必须是内部研究报告
     */
    public void validateFundBoundMaterials(Long logId, String restriction) {
        // 1. 检查其他材料限制配置属于允许的取值
        if (restriction != null && !restriction.isEmpty()
                && !"none".equals(restriction) && !"any".equals(restriction) && !"internal".equals(restriction)) {
            throw new BizException("基金池其他材料限制配置无效：" + restriction);
        }
        // 2. 读取基金调库已绑定附件，区分手工上传与报告库来源
        boolean hasMaterial = false;
        boolean hasInternal = false;
        List<Long> sourceIds = new ArrayList<>();
        List<Long> internalSourceIds = new ArrayList<>();
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryFundAdjustAttachmentList(logId);
        if (attachments != null) {
            for (SysAttachmentBo attachment : attachments) {
                String category = attachment.getAttachmentCategory();
                if (AttachmentCategory.FUND_MATERIAL_HAND.getCode().equals(category)) {
                    hasMaterial = true;
                } else if (AttachmentCategory.FUND_MATERIAL_IN.getCode().equals(category)) {
                    hasMaterial = true;
                    hasInternal = true;
                    if (attachment.getSourceAttachmentId() != null) {
                        internalSourceIds.add(attachment.getSourceAttachmentId());
                    }
                } else if (AttachmentCategory.FUND_MATERIAL_OUT.getCode().equals(category)) {
                    hasMaterial = true;
                    if (attachment.getSourceAttachmentId() != null) {
                        sourceIds.add(attachment.getSourceAttachmentId());
                    }
                }
            }
        }
        // 3. 核对引用的报告库来源附件仍有效，再按目标池限制确认是否满足要求
        if (!internalSourceIds.isEmpty()) {
            validateCreditReportSources(internalSourceIds, true);
        }
        if (!sourceIds.isEmpty()) {
            validateCreditReportSources(sourceIds, false);
        }
        if (("any".equals(restriction) && !hasMaterial) || ("internal".equals(restriction) && !hasInternal)) {
            throw new BizException("基金日志其他材料不符合投资池其他材料限制，调整日志 ID：" + logId);
        }
    }

    /**
     * 预校验阶段按目标池研报限制和其他材料限制收集未通过原因
     *
     * 供各调库服务的 checkAdjust 复用，把缺少附件或报告库来源不匹配的原因直接写入调整说明，
     * 避免用户到最终提交阶段才收到弹窗报错
     *
     * 执行顺序：
     * 1. 按目标池研报限制校验研究报告必填与内部报告库来源，豁免时跳过必填仅复核已引用来源
     * 2. 按目标池其他材料限制校验其他材料必填与内部报告库来源，不走180天豁免
     *
     * @param pool 目标投资池
     * @param reportRestriction 当前调整方向的研报限制
     * @param reportExempt 当前调库项是否命中研报必填豁免（如180天内带报告入池或快速材料豁免）
     * @param hasReportFile 是否已上传本地报告文件
     * @param reportSourceIds 已选择的报告库附件 ID 列表
     * @param stockCodeForReport 股票调库时传入股票代码用于校验报告归属，其他链路传 null
     * @param materialRestriction 当前调整方向的其他材料限制
     * @param hasMaterialFile 是否已上传本地其他材料文件
     * @param materialSourceIds 已选择的其他材料报告库附件 ID 列表
     * @return 未通过原因列表，空列表表示全部通过
     */
    public List<String> collectRestrictionCheckFailures(InvestmentPoolBo pool,
                                                        String reportRestriction,
                                                        boolean reportExempt,
                                                        Boolean hasReportFile,
                                                        List<Long> reportSourceIds,
                                                        String stockCodeForReport,
                                                        String materialRestriction,
                                                        Boolean hasMaterialFile,
                                                        List<Long> materialSourceIds) {
        List<String> failures = new ArrayList<>();
        if (pool == null) {
            return failures;
        }
        String poolName = pool.getPoolName() == null ? "" : pool.getPoolName();
        // 1. 研报限制校验：未豁免且配置非 none 时校验必填，internal 必须从内部报告库选择
        boolean hasReportSrc = reportSourceIds != null && !reportSourceIds.isEmpty();
        boolean hasReport = Boolean.TRUE.equals(hasReportFile) || hasReportSrc;
        boolean needReport = !reportExempt && reportRestriction != null
                && !reportRestriction.isEmpty() && !"none".equals(reportRestriction);
        if (needReport) {
            if ("internal".equals(reportRestriction)) {
                if (!hasReportSrc) {
                    failures.add("目标池[" + poolName + "]要求内部研究报告，请在研究报告处从内部报告库选择");
                }
            } else if (!hasReport) {
                failures.add("目标池[" + poolName + "]要求研究报告，请在研究报告处上传附件或选择报告");
            }
        }
        // 已引用报告库附件时核验存在性、来源分类及股票归属，异常信息直接转为预校验失败原因
        if (hasReportSrc) {
            boolean internalRequired = !reportExempt && "internal".equals(reportRestriction);
            try {
                if (stockCodeForReport != null && !stockCodeForReport.isEmpty()) {
                    validateStockReportSources(reportSourceIds, stockCodeForReport, internalRequired);
                } else {
                    validateCreditReportSources(reportSourceIds, internalRequired);
                }
            } catch (BizException e) {
                failures.add(e.getMessage());
            }
        }
        // 2. 其他材料限制校验（不走180天豁免）：配置非 none 时校验必填，internal 必须从内部报告库选择
        boolean hasMaterialSrc = materialSourceIds != null && !materialSourceIds.isEmpty();
        boolean hasMaterial = Boolean.TRUE.equals(hasMaterialFile) || hasMaterialSrc;
        boolean needMaterial = materialRestriction != null
                && !materialRestriction.isEmpty() && !"none".equals(materialRestriction);
        if (needMaterial) {
            if ("internal".equals(materialRestriction)) {
                if (!hasMaterialSrc) {
                    failures.add("目标池[" + poolName + "]要求其他材料必须为内部研究报告，请在其他材料处从内部报告库选择");
                }
            } else if (!hasMaterial) {
                failures.add("目标池[" + poolName + "]要求其他材料，请在其他材料处上传附件或选择报告");
            }
        }
        // 已引用报告库作为其他材料时核验存在性与来源分类，异常信息直接转为预校验失败原因
        if (hasMaterialSrc) {
            try {
                validateCreditReportSources(materialSourceIds, "internal".equals(materialRestriction));
            } catch (BizException e) {
                failures.add(e.getMessage());
            }
        }
        return failures;
    }

    /**
     * 删除明确业务表中的附件，禁止不同业务同编号日志之间交叉操作
     *
     * 执行顺序：
     * 1. 校验关联表；原债券入口保留原 Mapper 方法
     * 2. 删除附件失败：调库日志 ID 无效时终止处理
     * 3. 按ID 列表查询附件列表
     * 4. 删除附件失败：存在无效附件 ID时终止处理
     * 5. 删除附件失败：附件状态已变化时终止处理
     *
     * @param tableName 附件关联的业务表名
     * @param adjustLogId 证券调库日志 ID
     * @param attachmentIds 待删除的附件 ID 列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteAdjustLogAttachments(String tableName, Long adjustLogId, List<Long> attachmentIds) {
        // 校验关联表；原债券入口保留原 Mapper 方法
        validateAdjustTable(tableName);
        if (ADJUST_LOG_TABLE.equals(tableName)) {
            deleteAdjustLogAttachments(adjustLogId, attachmentIds);
            return;
        }
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        if (adjustLogId == null || adjustLogId <= 0) {
            throw new BizException("删除附件失败：调库日志 ID 无效");
        }
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(attachmentIds));
        List<SysAttachmentBo> attachments = sysAttachmentMapper.queryAttachmentListByIds(ids);
        if (attachments == null || attachments.size() != ids.size()) {
            throw new BizException("删除附件失败：存在无效附件 ID");
        }
        for (SysAttachmentBo attachment : attachments) {
            if (!tableName.equals(attachment.getTableName()) || !adjustLogId.equals(attachment.getMainId())) {
                throw new BizException("删除附件失败：附件不属于当前业务调库记录");
            }
        }
        if (sysAttachmentMapper.deleteBusinessAttachmentByIdsList(tableName, adjustLogId, ids) != ids.size()) {
            throw new BizException("删除附件失败：附件状态已变化，请刷新后重试");
        }
    }

    /**
     * 查询股票日志手工报告，完整限定业务表和附件分类
     *
     * 执行顺序：
     * 1. 检查调库日志 ID 不能为空
     *
     * @param adjustLogId 证券调库日志 ID
     * @return 股票日志手工报告，完整限定业务表和附件分类列表
     */
    public List<SysAttachmentBo> queryHandStockReportAttachments(Long adjustLogId) {
        if (adjustLogId == null) {
            throw new BizException("调库日志 ID 不能为空");
        }
        return sysAttachmentMapper.queryHandStockReportAttachments(adjustLogId);
    }

    /**
     * 附件只能绑定已接入的三类调整业务表
     *
     * 执行顺序：
     * 1. 附件只能绑定已接入的三类调整业务表，条件不满足时终止处理
     *
     * @param tableName 附件关联的业务表名
     */
    private void validateAdjustTable(String tableName) {
        if (!ADJUST_LOG_TABLE.equals(tableName) && !FUND_ADJUST_LOG_TABLE.equals(tableName)
                && !STOCK_ADJUST_LOG_TABLE.equals(tableName)) {
            throw new BizException("附件关联业务表无效");
        }
    }

    /**
     * 按单个或多个调库日志 ID 查询附件列表
     *
     * 执行顺序：
     * 1. 检查调库日志 ID 不能为空
     * 2. 业务编码仅用于选择独立的附件关联表
     *
     * @param req 单个或多个调库日志 ID
     * @return 筛选出的列表
     */
    public List<SysAttachmentDto> queryAttachmentList(SysAttachmentReq req) {
        LinkedHashSet<Long> adjustLogIds = new LinkedHashSet<>();
        if (req.getAdjustLogIds() != null) {
            for (Long adjustLogId : req.getAdjustLogIds()) {
                if (adjustLogId != null) {
                    adjustLogIds.add(adjustLogId);
                }
            }
        }
        if (req.getAdjustLogId() != null) {
            adjustLogIds.add(req.getAdjustLogId());
        }
        if (adjustLogIds.isEmpty()) {
            throw new BizException("调库日志 ID 不能为空");
        }
        // 业务编码仅用于选择独立的附件关联表
        if (!BusinessDomain.BOND.getCode().equals(req.getBusinessDomain())
                && !BusinessDomain.FUND.getCode().equals(req.getBusinessDomain())
                && !BusinessDomain.STOCK.getCode().equals(req.getBusinessDomain())) {
            throw new BizException("业务未接入或编码无效：" + req.getBusinessDomain());
        }
        String tableName = BusinessDomain.BOND.getCode().equals(req.getBusinessDomain())
                ? ADJUST_LOG_TABLE : (BusinessDomain.FUND.getCode().equals(req.getBusinessDomain())
                ? FUND_ADJUST_LOG_TABLE : STOCK_ADJUST_LOG_TABLE);
        return sysAttachmentMapper.queryAttachmentList(tableName, new ArrayList<>(adjustLogIds));
    }

    /**
     * 查询指定调库记录下手工上传的信评报告附件
     *
     * 执行顺序：
     * 1. 检查调库日志 ID 不能为空
     *
     * @param adjustLogId 调库日志 ID
     * @return 指定调库记录下手工上传的信评报告附件列表
     */
    public List<SysAttachmentBo> queryHandCreditReportAttachments(Long adjustLogId) {
        if (adjustLogId == null) {
            throw new BizException("调库日志 ID 不能为空");
        }
        return sysAttachmentMapper.queryHandCreditReportAttachments(adjustLogId);
    }

    /**
     * 将手工上传的信评报告附件复制为内部报告库附件（table_name=rrs_report_in，attachment_category=report_in）
     * 物理文件信息原样复用，使报告库附件指向同一物理文件、可下载
     *
     * 执行顺序：
     * 1. 检查绑定报告附件失败：内部报告 ID 不能为空
     * 2. 逐项新增附件
     *
     * @param reportId 内部报告 ID
     * @param sources 待复制的手工上传信评报告附件列表
     */
    public void bindReportFileAttachments(Long reportId, List<SysAttachmentBo> sources) {
        if (sources == null || sources.isEmpty()) {
            return;
        }
        if (reportId == null) {
            throw new BizException("绑定报告附件失败：内部报告 ID 不能为空");
        }
        for (SysAttachmentBo source : sources) {
            // 复制附件元数据，使内部报告复用已保存的物理文件
            SysAttachmentBo bo = new SysAttachmentBo();
            bo.setTableName("rrs_report_in");
            bo.setMainId(reportId);
            bo.setAttachmentCategory(CATEGORY_REPORT_IN);
            bo.setFileType(source.getFileType());
            bo.setOriginalFileName(source.getOriginalFileName());
            bo.setNewFileName(source.getNewFileName());
            bo.setFileSize(source.getFileSize());
            bo.setContentType(source.getContentType());
            bo.setFullUrl(source.getFullUrl());
            bo.setFileName(source.getFileName());
            bo.setUploaderId(source.getUploaderId());
            sysAttachmentMapper.addAttachment(bo);
        }
    }

    /**
     * 下载指定附件
     *
     * 执行顺序：
     * 1. 按 ID 查询附件，ID 为空或记录失效时终止
     * 2. 在附件存储目录内查找文件，路径无效或文件缺失时终止
     * 3. 读取文件内容，返回原始文件名、类型、大小和内容
     *
     * @param req 包含附件 ID 的下载请求
     * @return 附件文件及其名称、类型和大小
     */
    public DownloadFile downloadAttachment(SysAttachmentReq req) {
        // 1. 检查附件 ID 并查询有效记录
        Long id = req.getId();
        if (id == null) {
            throw new BizException("附件 ID 不能为空");
        }
        SysAttachmentBo attachment = sysAttachmentMapper.queryAttachmentById(id);
        if (attachment == null) {
            throw new BizException("附件不存在或已删除，附件 ID：" + id);
        }
        // 2. 在附件存储目录内查找文件
        Path filePath = resolveDownloadPath(attachment.getFileName(), "附件 ID：" + id);

        // 3. 读取文件内容并补齐记录中未填写的文件类型和大小
        try {
            byte[] content = Files.readAllBytes(filePath);
            String contentType = attachment.getContentType() == null || attachment.getContentType().isEmpty()
                    ? "application/octet-stream" : attachment.getContentType();
            Long fileSize = attachment.getFileSize() == null ? filePath.toFile().length() : attachment.getFileSize();
            return new DownloadFile(attachment.getOriginalFileName(), contentType, fileSize, content);
        } catch (IOException e) {
            throw new BizException("附件下载失败，附件 ID：" + id);
        }
    }

    /**
     * 定位存储根目录内的附件文件
     *
     * 执行顺序：
     * 1. 检查附件是否记录了存储路径，缺少路径时提示文件不存在
     * 2. 从存储根目录解析路径，确认解析后的路径仍在该目录内
     * 3. 检查文件是否存在，缺失时使用附件信息给出提示
     *
     * @param fileName 附件存储相对路径
     * @param attachmentDescription 文件缺失时用于识别附件的信息
     * @return 已确认存在的附件文件路径
     */
    Path resolveDownloadPath(String fileName, String attachmentDescription) {
        // 1. 没有存储路径时提示文件不存在
        if (fileName == null || fileName.isEmpty()) {
            throw new BizException("附件文件不存在，" + attachmentDescription);
        }
        // 2. 获取存储根目录，用于解析附件相对路径
        Path storageRoot = resolveStorageRoot();
        Path filePath = storageRoot.resolve(fileName).normalize();
        // 确认解析后的路径仍在附件存储根目录内
        validatePathInRoot(filePath, storageRoot);
        // 3. 确认路径对应实际文件
        if (!Files.isRegularFile(filePath)) {
            throw new BizException("附件文件不存在，" + attachmentDescription);
        }
        return filePath;
    }

    /**
     * 校验提交文件及已解析的原始文件名
     *
     * 执行顺序：
     * 1. 检查提交附件不能为空
     * 2. 检查上传文件名称不能为空
     * 3. 校验原始文件名的扩展名是否属于支持的文件类型
     *
     * @param file 提交的文件
     * @param originalFileName 已解析的原始文件名
     */
    private void validateFile(MultipartFile file, String originalFileName) {
        if (file == null || file.isEmpty()) {
            throw new BizException("提交附件不能为空");
        }
        if (originalFileName == null || originalFileName.trim().isEmpty()) {
            throw new BizException("上传文件名称不能为空");
        }
        // 校验原始文件名的扩展名是否属于支持的文件类型
        resolveFileType(Paths.get(originalFileName).getFileName().toString());
    }

    /**
     * 规范化前端原始文件名列表：null 表示未传；非 null 时数量必须与文件数一致
     *
     * 执行顺序：
     * 1. 未传原始文件名列表时直接返回空值
     * 2. 传入列表时校验名称条数与上传文件数相同
     *
     * @param originalFileNameList 前端传入的原始文件名列表
     * @param fileCount 本次提交的文件数量
     * @return 与上传文件数量一致的原始文件名列表，未提供时返回 null
     */
    private List<String> normalizeOriginalFileNameList(List<String> originalFileNameList, int fileCount) {
        if (originalFileNameList == null) {
            return null;
        }
        if (originalFileNameList.size() != fileCount) {
            throw new BizException("原始文件名列表数量须与上传文件数量一致");
        }
        return originalFileNameList;
    }

    /**
     * 按下标取原始文件名：列表有效值优先，否则回退 multipart 自带文件名
     *
     * 执行顺序：
     * 1. 文件为空时返回空值
     *
     * @param file 提交的文件
     * @param originalFileNameList 与文件列表同序的前端原始文件名
     * @param index 当前文件在提交列表中的下标
     * @return 解析后的原始文件名，不存在时返回 null
     */
    private String resolveOriginalFileName(MultipartFile file, List<String> originalFileNameList, int index) {
        if (originalFileNameList != null && index >= 0 && index < originalFileNameList.size()) {
            String name = originalFileNameList.get(index);
            if (name != null && !name.trim().isEmpty()) {
                return Paths.get(name.trim()).getFileName().toString();
            }
        }
        if (file == null) {
            return null;
        }
        String multipartName = file.getOriginalFilename();
        if (multipartName == null || multipartName.trim().isEmpty()) {
            return multipartName;
        }
        return Paths.get(multipartName).getFileName().toString();
    }

    /**
     * 校验复制来源必须为报告库附件
     *
     * 执行顺序：
     * 1. 分别检查附件表名与分类是否对应入库报告或出库报告
     * 2. 两类都未命中时拒绝复制该附件
     *
     * @param attachment 待复制的来源附件
     */
    private void validateReportSourceAttachment(SysAttachmentBo attachment) {
        String tableName = attachment.getTableName();
        boolean inReport = "rrs_report_in".equals(tableName)
                && CATEGORY_REPORT_IN.equals(attachment.getAttachmentCategory());
        boolean outReport = "rrs_report_out".equals(tableName)
                && CATEGORY_REPORT_OUT.equals(attachment.getAttachmentCategory());
        if (!inReport && !outReport) {
            throw new BizException("复制报告附件失败：附件不是报告库文件，附件 ID：" + attachment.getId());
        }
    }

    /**
     * 根据报告库来源和调库附件用途解析落库分类
     *
     * 执行顺序：
     * 1. 先识别来源是入库还是出库报告，再区分股票、基金和其他调库表
     * 2. 按报告或其他材料用途确定调库日志附件分类
     *
     * @param source 报告库来源附件
     * @param attachmentPurpose 报告或其他材料用途
     * @param tableName 已校验的业务关联表
     * @return 调库报告附件分类编码
     */
    private String resolveAdjustLogReportCategory(SysAttachmentBo source, String attachmentPurpose,
                                                  String tableName) {
        boolean inReport = "rrs_report_in".equals(source.getTableName());
        if (STOCK_ADJUST_LOG_TABLE.equals(tableName)) {
            if (AttachmentPurpose.CREDIT_REPORT.getCode().equals(attachmentPurpose)) {
                return inReport ? AttachmentCategory.STOCK_REPORT_IN.getCode() : AttachmentCategory.STOCK_REPORT_OUT.getCode();
            }
            return inReport ? AttachmentCategory.STOCK_MATERIAL_IN.getCode() : AttachmentCategory.STOCK_MATERIAL_OUT.getCode();
        }
        if (FUND_ADJUST_LOG_TABLE.equals(tableName)) {
            if (AttachmentPurpose.CREDIT_REPORT.getCode().equals(attachmentPurpose)) {
                return inReport ? AttachmentCategory.FUND_REPORT_IN.getCode()
                        : AttachmentCategory.FUND_REPORT_OUT.getCode();
            }
            return inReport ? AttachmentCategory.FUND_MATERIAL_IN.getCode()
                    : AttachmentCategory.FUND_MATERIAL_OUT.getCode();
        }
        if (AttachmentPurpose.CREDIT_REPORT.getCode().equals(attachmentPurpose)) {
            return inReport ? AttachmentCategory.CREDIT_REPORT_IN.getCode() : AttachmentCategory.CREDIT_REPORT_OUT.getCode();
        }
        return inReport ? AttachmentCategory.MATERIAL_IN.getCode() : AttachmentCategory.MATERIAL_OUT.getCode();
    }

    /**
     * 解析并校验文件类型
     *
     * 执行顺序：
     * 1. 检查上传文件必须包含有效扩展名
     * 2. 解析并校验文件类型
     *
     * @param fileName 待校验的原始文件名
     * @return 校验通过的文件扩展名
     */
    private String resolveFileType(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == fileName.length() - 1) {
            throw new BizException("上传文件必须包含有效扩展名");
        }
        String fileType = fileName.substring(dotIndex + 1).toLowerCase();
        if (!ALLOWED_FILE_TYPES.contains(fileType)) {
            throw new BizException("不支持的附件类型：" + fileType);
        }
        return fileType;
    }

    /**
     * 保存提交文件并返回存储信息
     *
     * 执行顺序：
     * 1. 解析并校验文件类型
     * 2. 获取正式文件目录
     * 3. 生成不覆盖已有文件的附件名称
     * 4. 校验目标路径位于根目录内
     * 5. 数据库事务回滚时删除本次新保存的物理文件
     * 6. 转换为统一的相对路径
     *
     * @param file 提交的文件
     * @param originalFileName 已解析的原始文件名
     * @param attachmentCategory 附件分类编码
     * @param adjustLogId 关联的调库记录 ID
     * @return 保存后的文件存储信息
     */
    private StoredFile storeFile(MultipartFile file, String originalFileName,
                                 String attachmentCategory, Long adjustLogId) {
        if (originalFileName == null || originalFileName.trim().isEmpty()) {
            throw new BizException("上传文件名称不能为空");
        }
        originalFileName = Paths.get(originalFileName).getFileName().toString();
        // 1. 解析并校验文件类型
        String fileType = resolveFileType(originalFileName);
        String dateDirectory = LocalDate.now().format(DATE_DIRECTORY_FORMATTER);
        String newFileNamePrefix = attachmentCategory + "_"
                + LocalDateTime.now().format(FILE_NAME_TIME_FORMATTER) + "_"
                + adjustLogId;
        // 2. 获取正式文件目录
        Path fileRoot = resolveFileRoot();
        Path targetDirectory = fileRoot.resolve(dateDirectory);
        // 3. 生成不覆盖已有文件的附件名称
        String newFileName = resolveAvailableFileName(targetDirectory, newFileNamePrefix, fileType);
        Path targetPath = targetDirectory.resolve(newFileName).normalize();
        // 4. 校验目标路径位于根目录内
        validatePathInRoot(targetPath, fileRoot);
        try {
            Files.createDirectories(targetDirectory);
            try (InputStream inputStream = file.getInputStream()) {
                Files.copy(inputStream, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new BizException("附件保存失败：" + originalFileName);
        }
        // 5. 数据库事务回滚时删除本次新保存的物理文件
        deleteFileAfterRollback(targetPath);

        StoredFile storedFile = new StoredFile();
        storedFile.originalFileName = originalFileName;
        storedFile.newFileName = newFileName;
        storedFile.fileType = fileType;
        storedFile.fileSize = file.getSize();
        storedFile.contentType = file.getContentType();
        // 6. 转换为统一的相对路径
        storedFile.relativeFileName = toRelativePath(targetPath);
        return storedFile;
    }

    /**
     * 生成不覆盖已有文件的附件名称
     *
     * 执行顺序：
     * 1. 用前缀和扩展名生成初始文件名，目标目录已有该文件时逐次追加编号
     * 2. 返回第一个未被占用的名字
     *
     * @param targetDirectory 文件保存目录
     * @param fileNamePrefix 新文件名的固定前缀
     * @param fileType 文件扩展名
     * @return 不冲突的附件文件名
     */
    private String resolveAvailableFileName(Path targetDirectory, String fileNamePrefix, String fileType) {
        String newFileName = fileNamePrefix + "." + fileType;
        int sequence = 2;
        while (Files.exists(targetDirectory.resolve(newFileName))) {
            newFileName = fileNamePrefix + "_" + sequence + "." + fileType;
            sequence++;
        }
        return newFileName;
    }

    /**
     * 注册事务回滚后的文件清理
     *
     * 执行顺序：
     * 1. 没有活动的事务同步时直接返回，有事务同步时注册完成回调，仅回滚时清理文件
     *
     * @param filePath 本次新保存的物理文件路径
     */
    private void deleteFileAfterRollback(final Path filePath) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronizationAdapter() {
            /**
             * 事务回滚后清理本次新保存的物理文件
             *
             * 执行顺序：
             * 1. 仅在回调收到事务回滚状态时删除本次保存的文件
             *
             * @param status 事务完成状态
             */
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    // 删除事务回滚后不再关联业务记录的物理文件
                    deleteQuietly(filePath);
                }
            }
        });
    }

    /**
     * 获取存储根目录
     *
     * 执行顺序：
     * 1. 将配置的存储路径转换为绝对路径并规范化
     *
     * @return 文件路径
     */
    private Path resolveStorageRoot() {
        return Paths.get(storagePath).toAbsolutePath().normalize();
    }

    /**
     * 获取正式文件目录
     *
     * 执行顺序：
     * 1. 获取存储根目录
     *
     * @return 正式文件存储目录
     */
    private Path resolveFileRoot() {
        // 获取附件存储根目录
        return resolveStorageRoot();
    }

    /**
     * 转换为统一的相对路径
     *
     * 执行顺序：
     * 1. 将文件绝对路径转成相对于存储根目录的路径，并把分隔符统一为正斜线
     *
     * @param path 待转换的物理文件路径
     * @return 相对于存储根目录的路径
     */
    private String toRelativePath(Path path) {
        // 以附件存储根目录为基准生成相对路径
        return resolveStorageRoot().relativize(path.toAbsolutePath().normalize())
                .toString().replace('\\', '/');
    }

    /**
     * 校验目标路径位于指定根目录内
     *
     * 执行顺序：
     * 1. 附件路径不合法时终止处理
     *
     * @param path 待校验的目标路径
     * @param root 允许访问的根目录
     */
    private void validatePathInRoot(Path path, Path root) {
        if (!path.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize())) {
            throw new BizException("附件路径不合法");
        }
    }

    /**
     * 尝试删除文件并忽略清理时遇到的 IO 异常
     *
     * 执行顺序：
     * 1. 文件存在时尝试删除，发生 IO 异常时结束清理
     *
     * @param path 待删除的物理文件路径
     */
    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 回滚清理失败时保留文件，便于人工排查
        }
    }

    /**
     * 附件下载文件内容
     */
    @Getter
    @AllArgsConstructor
    public static class DownloadFile {
        /** 原始文件名 */
        private final String originalFileName;

        /** MIME 类型 */
        private final String contentType;

        /** 文件大小 */
        private final Long fileSize;

        /** 文件内容 */
        private final byte[] content;
    }

    /**
     * 本次业务提交携带的文件上下文
     */
    public class SubmissionFiles {
        /** multipart 文件列表 */
        private final List<MultipartFile> files;

        /** 上传人 ID */
        private final String uploaderId;

        /** 与 files 同序的前端原始文件名（可为 null） */
        private final List<String> originalFileNameList;

        /** 是否跨业务记录及分类共享本次提交的物理文件 */
        private boolean shareAcrossRecords;

        /** 已保存文件缓存，共享模式按下标复用，否则按日志、分类和下标复用 */
        private final Map<String, StoredFile> storedFileMap = new HashMap<>();

        /**
         * 保存本次提交文件及上传人信息
         *
         * 执行顺序：
         * 1. 保存文件列表、上传人 ID 以及与文件列表同序的原始文件名
         *
         * @param files 本次提交的文件列表
         * @param uploaderId 上传人 ID
         * @param originalFileNameList 与文件列表同序的前端原始文件名
         */
        SubmissionFiles(List<MultipartFile> files, String uploaderId, List<String> originalFileNameList) {
            this.files = files;
            this.uploaderId = uploaderId;
            this.originalFileNameList = originalFileNameList;
        }

        /**
         * 保存或复用本次调库提交的上传文件
         *
         * 执行顺序：
         * 1. 校验上传文件下标，根据整批共享模式或日志与附件分类计算缓存键
         * 2. 已有存储结果时复用，否则解析原始文件名、写文件并缓存存储信息
         *
         * @param fileIndex 文件在本次提交列表中的下标
         * @param attachmentCategory 附件分类编码
         * @param adjustLogId 关联的调库记录 ID
         * @return 本文件对应的存储路径及文件信息
         */
        StoredFile resolveStoredFile(Integer fileIndex, String attachmentCategory, Long adjustLogId) {
            if (fileIndex == null || fileIndex < 0 || fileIndex >= files.size()) {
                throw new BizException("附件文件下标不合法：" + fileIndex);
            }
            String storedFileKey = shareAcrossRecords ? fileIndex.toString()
                    : fileIndex + "|" + attachmentCategory + "|" + adjustLogId;
            StoredFile storedFile = storedFileMap.get(storedFileKey);
            if (storedFile == null) {
                MultipartFile file = files.get(fileIndex);
                // 优先解析前端传入的原始文件名
                String originalFileName = resolveOriginalFileName(file, originalFileNameList, fileIndex);
                // 保存提交文件并返回存储信息
                storedFile = storeFile(file, originalFileName, attachmentCategory, adjustLogId);
                storedFileMap.put(storedFileKey, storedFile);
            }
            return storedFile;
        }
    }

    /**
     * 已保存文件信息
     */
    private static class StoredFile {
        /** 原始文件名 */
        private String originalFileName;

        /** 新文件名 */
        private String newFileName;

        /** 文件类型 */
        private String fileType;

        /** 文件大小 */
        private Long fileSize;

        /** MIME 类型 */
        private String contentType;

        /** 相对存储路径 */
        private String relativeFileName;
    }
}
