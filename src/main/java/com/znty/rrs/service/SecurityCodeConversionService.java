package com.znty.rrs.service;

import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.CategoryType;
import com.znty.rrs.common.enums.MarketCode;
import com.znty.rrs.common.enums.PoolType;
import com.znty.rrs.common.enums.TempOprtSource;
import com.znty.rrs.entity.bo.SecurityCodeConversionBo;
import com.znty.rrs.entity.securitycodeconversion.SecurityCodeConversionReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.SecurityCodeConversionMapper;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 记录并执行证券代码转换
 *
 * 正式主档准备完成后，迁移仍在运行的业务引用，保留旧快照并新增目标代码快照
 *
 * 本服务拥有独立 Mapper 与完整迁移流程，不调用现有临时代码管理、调库或附件 Service，
 * 也不接入现有业务调用链
 */
@Service
public class SecurityCodeConversionService {

    /** 调库运行态字段允许的最大证券代码长度 */
    private static final int RUNTIME_SECURITY_CODE_MAX_LENGTH = 32;

    /** 转正时临时出库原因 */
    private static final String REASON_TEMP_OUT = "债券临时代码调出";

    /** 原在池记录缺少原因时使用的正式代码调入原因 */
    private static final String REASON_FORMAL_IN = "债券正式代码调入";

    /** 系统操作人 ID */
    private static final String SYSTEM_ADJUSTER_ID = "0";

    /** 系统操作人名称 */
    private static final String SYSTEM_ADJUSTER_NAME = "系统";

    /** 系统调出类型 */
    private static final String ADJUST_TYPE_TEMP_OUT = "临时代码调出";

    /** 独立证券代码转换数据访问组件 */
    @Resource
    private SecurityCodeConversionMapper securityCodeConversionMapper;

    /**
     * 正式证券主档准备完成后，将临时代码的运行态业务引用迁移到正式代码
     *
     * 本方法强制加入调用方已有事务，正式主档须先准备好，临时主档仍须保留供旧码业务使用
     *
     * 执行顺序：
     * 1. 校验转换请求
     * 2. 按代码顺序锁定临时及正式证券主数据，避免并发转换按不同顺序取锁
     * 3. 从锁定结果中定位临时证券主数据
     * 4. 新快照必须取正式主档，不能使用临时主档或请求中的少量身份字段拼凑
     * 5. 替换 CRMW 池当前状态中的 CRMW 凭证引用
     * 6. 迁移收藏、报告与待处理提醒等当前业务引用
     * 7. 复核所有运行态表已不再引用临时代码
     *
     * @param req 临时及正式证券信息
     */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void replaceTempSecurityCodeReferences(SecurityCodeConversionReq req) {
        // 1. 校验转换请求
        validateConversionReq(req);
        String tempSecurityCode = req.getTempSecurityCode().trim();
        String securityCode = req.getSecurityCode().trim();
        // 2. 按代码顺序锁定临时及正式证券主数据，避免并发转换按不同顺序取锁
        List<SecurityCodeConversionBo> securityInfoList = securityCodeConversionMapper
                .querySecurityInfoListForUpdate(Arrays.asList(tempSecurityCode, securityCode));
        if (securityInfoList == null) {
            securityInfoList = Collections.emptyList();
        }
        // 3. 从锁定结果中定位临时证券主数据
        SecurityCodeConversionBo tempSecurity = findSecurityInfo(securityInfoList, tempSecurityCode);
        if (tempSecurity == null) {
            throw new BizException("临时证券主数据不存在，tempSecurityCode=" + req.getTempSecurityCode());
        }
        // 4. 新快照必须取正式主档，不能使用临时主档或请求中的少量身份字段拼凑
        SecurityCodeConversionBo formalSecurity = findSecurityInfo(securityInfoList, securityCode);
        if (formalSecurity == null) {
            throw new BizException("正式证券主数据不存在，请先准备正式主档，securityCode=" + securityCode);
        }
        // 校验正式证券类型仍属于债券大类
        validateFormalSecurityType(formalSecurity.getSecurityType());
        // 阻止与原临时代码管理流程同时处理同一条记录
        validateNoActiveTempRegistration(tempSecurityCode);
        // 构建全部迁移 SQL 共用的参数
        SecurityCodeConversionBo replaceBo = buildReplaceBo(tempSecurity, req);
        replaceBo.setFullName(formalSecurity.getFullName());
        replaceBo.setShortName(formalSecurity.getShortName());
        replaceBo.setSecurityName(formalSecurity.getShortName());
        replaceBo.setSecurityType(formalSecurity.getSecurityType());
        // 转换前校验正式码不会与在途业务单形成同一逻辑对象
        validateNoPendingAdjustConflict(replaceBo);
        // 先记录主档代码映射摘要，确保零业务引用时仍有转换留痕
        addReplaceLog(replaceBo, "rrs_securityinfo", null);
        // 作废浏览器仍可能持有校验结果的未提交导入批次，防止旧代码再次提交
        invalidateAffectedImportDrafts(replaceBo);
        // 先更新证券引用，再更新凭证引用；同一日志只生成一份新快照，旧快照不改
        Set<Long> pendingSnapshotLogIds = new LinkedHashSet<>();
        // 更新仍在途的证券引用
        pendingSnapshotLogIds.addAll(replacePendingSecurityReferences(replaceBo));
        // 更新仍在途的 CRMW 凭证引用
        pendingSnapshotLogIds.addAll(replacePendingCrmwReferences(replaceBo));
        // 按日志最终的证券及凭证信息生成目标主档快照
        addPendingSnapshots(replaceBo, pendingSnapshotLogIds);
        // 转换普通池当前生效状态
        convertActivePoolStatusList(replaceBo, false);
        // 替换普通池当前状态中的 CRMW 凭证引用
        replacePoolCrmwReferences(replaceBo);
        // 转换 CRMW 池当前生效的标的证券状态
        convertActivePoolStatusList(replaceBo, true);
        // 5. 替换 CRMW 池当前状态中的 CRMW 凭证引用
        replaceCrmwPoolCrmwReferences(replaceBo);
        // 6. 迁移收藏、报告与待处理提醒等当前业务引用
        replaceCurrentBusinessReferences(replaceBo);
        // 7. 复核所有运行态表已不再引用临时代码
        validateNoRuntimeReference(replaceBo);
    }

    /**
     * 从已锁定的证券主数据中按代码查找记录
     *
     * 执行顺序：
     * 1. 依次比较主档代码，忽略首尾空白和大小写，找不到匹配项时返回 null
     *
     * @param securityInfoList 证券信息列表
     * @param securityCode 证券代码
     * @return 匹配证券代码的主数据，找不到时返回 null
     */
    private SecurityCodeConversionBo findSecurityInfo(List<SecurityCodeConversionBo> securityInfoList,
                                                       String securityCode) {
        for (SecurityCodeConversionBo securityInfo : securityInfoList) {
            if (securityInfo.getWindCode() != null
                    && securityCode.equalsIgnoreCase(securityInfo.getWindCode().trim())) {
                return securityInfo;
            }
        }
        return null;
    }

    /**
     * 校验正式证券类型存在且属于债券大类
     *
     * 执行顺序：
     * 1. 按证券类型查询所属大类，查询结果不属于债券时提示该类型无效
     *
     * @param securityType 页面已知证券类型
     */
    private void validateFormalSecurityType(String securityType) {
        String categoryType = securityCodeConversionMapper.querySecurityCategoryType(securityType);
        if (!CategoryType.BOND.getCode().equals(categoryType)) {
            throw new BizException("正式证券类型不存在、已删除或不属于债券大类，securityType="
                    + securityType);
        }
    }

    /**
     * 校验当前代码未由原临时代码管理流程负责
     *
     * 执行顺序：
     * 1. 加锁查询临时代码的有效登记 ID，存在登记时提示走原临时代码管理流程
     *
     * @param tempSecurityCode 临时证券代码
     */
    private void validateNoActiveTempRegistration(String tempSecurityCode) {
        List<Long> registrationIds = securityCodeConversionMapper
                .queryActiveTempSecurityRegistrationIdListForUpdate(tempSecurityCode);
        if (registrationIds != null && !registrationIds.isEmpty()) {
            throw new BizException("临时代码仍存在有效登记，请使用原临时代码管理流程处理，tempSecurityCode="
                    + tempSecurityCode + "，registrationIds=" + registrationIds);
        }
    }

    /**
     * 校验代码转换不会与现有在途调库业务单冲突
     *
     * 执行顺序：
     * 1. 按池、方向和证券组合统计正式代码的在途冲突，有冲突时终止换码
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     */
    private void validateNoPendingAdjustConflict(SecurityCodeConversionBo replaceBo) {
        int conflictCount = securityCodeConversionMapper.queryPendingAdjustLogConflictCount(replaceBo);
        if (conflictCount > 0) {
            throw new BizException("正式代码已存在相同池、方向及证券组合的在途调库记录，securityCode="
                    + replaceBo.getSecurityCode() + "，conflictCount=" + conflictCount);
        }
    }

    /**
     * 作废包含临时代码且尚未成功提交的证券池、CRMW 池导入草稿
     *
     * 执行顺序：
     * 1. 锁定受影响批次的全部有效明细，整批作废而不是只删除命中行
     * 2. 校验导入明细没有发生并发提交或取消
     * 3. 校验导入批次没有发生并发提交或取消
     * 4. 记录被作废的导入明细
     * 5. 记录被作废的导入批次
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     */
    private void invalidateAffectedImportDrafts(SecurityCodeConversionBo replaceBo) {
        List<Long> batchIds = securityCodeConversionMapper
                .queryAffectedImportBatchIdListForUpdate(replaceBo);
        if (batchIds == null || batchIds.isEmpty()) {
            return;
        }
        // 1. 锁定受影响批次的全部有效明细，整批作废而不是只删除命中行
        List<Long> detailIds = securityCodeConversionMapper
                .queryAffectedImportDetailIdListForUpdate(batchIds);
        if (detailIds == null) {
            detailIds = Collections.emptyList();
        }
        int detailRows = securityCodeConversionMapper.deleteAffectedImportDetailListSoft(
                batchIds, replaceBo.getUpdateTime());
        // 2. 校验导入明细没有发生并发提交或取消
        validateUpdatedRows("sys_imp_tmp_detl", detailIds.size(), detailRows);
        int batchRows = securityCodeConversionMapper.deleteAffectedImportBatchListSoft(
                batchIds, replaceBo.getUpdateTime());
        // 3. 校验导入批次没有发生并发提交或取消
        validateUpdatedRows("sys_imp_tmp", batchIds.size(), batchRows);
        // 4. 记录被作废的导入明细
        addReplaceLogList(replaceBo, "sys_imp_tmp_detl", detailIds);
        // 5. 记录被作废的导入批次
        addReplaceLogList(replaceBo, "sys_imp_tmp", batchIds);
    }

    /**
     * 替换在途调库日志的证券引用，旧证券快照保持不变
     *
     * 执行顺序：
     * 1. 校验在途日志没有发生并发漂移
     * 2. 记录在途调库日志替换明细
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @return 本次迁移或关闭的证券在途调库日志 ID
     */
    private List<Long> replacePendingSecurityReferences(SecurityCodeConversionBo replaceBo) {
        List<Long> logIds = securityCodeConversionMapper.queryPendingAdjustLogSecurityReferenceIdList(replaceBo);
        if (logIds.isEmpty()) {
            return logIds;
        }
        int updated = securityCodeConversionMapper.editAdjustLogSecurityReference(replaceBo, logIds);
        // 1. 校验在途日志没有发生并发漂移
        validateUpdatedRows("ip_adjust_log.security_code", logIds.size(), updated);
        // 2. 记录在途调库日志替换明细
        addReplaceLogList(replaceBo, "ip_adjust_log", logIds);

        return logIds;
    }

    /**
     * 替换在途调库日志的 CRMW 凭证引用，旧凭证快照保持不变
     *
     * 执行顺序：
     * 1. 校验在途 CRMW 日志没有发生并发漂移
     * 2. 记录在途 CRMW 日志替换明细
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @return 本次迁移或关闭的 CRMW 在途调库日志 ID
     */
    private List<Long> replacePendingCrmwReferences(SecurityCodeConversionBo replaceBo) {
        List<Long> logIds = securityCodeConversionMapper.queryPendingAdjustLogCrmwReferenceIdList(replaceBo);
        if (logIds.isEmpty()) {
            return logIds;
        }
        int updated = securityCodeConversionMapper.editAdjustLogCrmwReference(replaceBo, logIds);
        // 1. 校验在途 CRMW 日志没有发生并发漂移
        validateUpdatedRows("ip_adjust_log.crmw_scode", logIds.size(), updated);
        // 2. 记录在途 CRMW 日志替换明细
        addReplaceLogList(replaceBo, "ip_adjust_log.crmw", logIds);

        return logIds;
    }

    /**
     * 按在途日志的最终身份新增主档快照；证券和凭证同时换码时也只生成一份
     *
     * 执行顺序：
     * 1. 所有被改码的在途日志都必须仍可读取，避免漏生成快照
     * 2. 逐项为代码转换生成的调库日志写入完整证券快照
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param logIds 日志ID 列表
     */
    private void addPendingSnapshots(SecurityCodeConversionBo replaceBo, Set<Long> logIds) {
        if (logIds.isEmpty()) {
            return;
        }
        List<SecurityCodeConversionBo> logs = securityCodeConversionMapper.queryPendingAdjustLogListForSnapshot(
                new ArrayList<>(logIds));
        // 所有被改码的在途日志都必须仍可读取，避免漏生成快照
        validateUpdatedRows("ip_adjust_log.snapshot", logIds.size(), logs.size());
        for (SecurityCodeConversionBo log : logs) {
            // 每笔按当前证券主档新增，CRMW 凭证字段使用已经更新完成的日志值
            addConversionSnapshot(log, replaceBo, log, PoolType.CRMW.getCode().equals(log.getPoolType()), true);
        }
    }

    /**
     * 转换普通池或 CRMW 池当前生效状态
     *
     * 执行顺序：
     * 1. 查询生效CRMW投资池状态列表
     * 2. 查询生效投资池状态列表
     * 3. 逐项单个池状态执行临时代码出库，正式代码未在同一逻辑池状态时再入库
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param crmwPool 是否为 CRMW 池表
     */
    private void convertActivePoolStatusList(SecurityCodeConversionBo replaceBo, boolean crmwPool) {
        List<SecurityCodeConversionBo> rows = crmwPool
                ? securityCodeConversionMapper.queryActiveCrmwPoolStatusList(replaceBo)
                : securityCodeConversionMapper.queryActivePoolStatusList(replaceBo);
        for (SecurityCodeConversionBo row : rows) {
            // 单池执行临时代码出库及正式代码按需入库
            convertOnePoolStatus(row, replaceBo, crmwPool);
        }
    }

    /**
     * 替换普通池当前状态中的 CRMW 凭证引用
     *
     * 执行顺序：
     * 1. 校验普通池 CRMW 引用没有发生并发漂移
     * 2. 记录普通池 CRMW 引用替换明细
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     */
    private void replacePoolCrmwReferences(SecurityCodeConversionBo replaceBo) {
        List<Long> ids = securityCodeConversionMapper.queryPoolStatusCrmwReferenceIdList(replaceBo);
        if (ids.isEmpty()) {
            return;
        }
        int updated = securityCodeConversionMapper.editPoolStatusCrmwReference(replaceBo, ids);
        // 1. 校验普通池 CRMW 引用没有发生并发漂移
        validateUpdatedRows("ip_pool_status.crmw_scode", ids.size(), updated);
        // 2. 记录普通池 CRMW 引用替换明细
        addReplaceLogList(replaceBo, "ip_pool_status.crmw", ids);
    }

    /**
     * 替换 CRMW 池当前状态中的 CRMW 凭证引用
     *
     * 执行顺序：
     * 1. 校验 CRMW 池凭证引用没有发生并发漂移
     * 2. 记录 CRMW 池凭证引用替换明细
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     */
    private void replaceCrmwPoolCrmwReferences(SecurityCodeConversionBo replaceBo) {
        List<Long> ids = securityCodeConversionMapper.queryCrmwPoolStatusCrmwReferenceIdList(replaceBo);
        if (ids.isEmpty()) {
            return;
        }
        int updated = securityCodeConversionMapper.editCrmwPoolStatusCrmwReference(replaceBo, ids);
        // 1. 校验 CRMW 池凭证引用没有发生并发漂移
        validateUpdatedRows("ip_pool_status_crmw.crmw_scode", ids.size(), updated);
        // 2. 记录 CRMW 池凭证引用替换明细
        addReplaceLogList(replaceBo, "ip_pool_status_crmw.crmw", ids);
    }

    /**
     * 迁移收藏、报告及当前待办引用
     *
     * 执行顺序：
     * 1. 合并当前有效个人收藏
     * 2. 迁移未删除内部报告的证券归属
     * 3. 迁移未删除外部报告的证券归属
     * 4. 正式码已存在同池待办时失效旧待办，否则直接迁移待办代码
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     */
    private void replaceCurrentBusinessReferences(SecurityCodeConversionBo replaceBo) {
        // 1. 合并当前有效个人收藏
        List<Long> favoriteIds = securityCodeConversionMapper
                .queryActiveMySecurityPoolReferenceIdList(replaceBo);
        if (!favoriteIds.isEmpty()) {
            int updated = securityCodeConversionMapper.editActiveMySecurityPoolReference(replaceBo);
            // 校验收藏引用没有发生并发漂移并记录替换明细
            validateAndLogReferences(replaceBo, "my_security_pool", favoriteIds, updated);
        }
        // 2. 迁移未删除内部报告的证券归属
        List<Long> inReportIds = securityCodeConversionMapper.queryActiveInReportReferenceIdList(replaceBo);
        if (!inReportIds.isEmpty()) {
            int updated = securityCodeConversionMapper.editActiveInReportReference(replaceBo);
            // 校验内部报告引用没有发生并发漂移并记录替换明细
            validateAndLogReferences(replaceBo, "rrs_report_in", inReportIds, updated);
        }
        // 3. 迁移未删除外部报告的证券归属
        List<Long> outReportIds = securityCodeConversionMapper.queryActiveOutReportReferenceIdList(replaceBo);
        if (!outReportIds.isEmpty()) {
            int updated = securityCodeConversionMapper.editActiveOutReportReference(replaceBo);
            // 校验外部报告引用没有发生并发漂移并记录替换明细
            validateAndLogReferences(replaceBo, "rrs_report_out", outReportIds, updated);
        }
        // 4. 正式码已存在同池待办时失效旧待办，否则直接迁移待办代码
        List<Long> alertIds = securityCodeConversionMapper.queryOpenGradeRuleAlertReferenceIdList(replaceBo);
        if (!alertIds.isEmpty()) {
            int updated = securityCodeConversionMapper.editOpenGradeRuleAlertReference(replaceBo);
            // 校验评级提醒引用没有发生并发漂移并记录替换明细
            validateAndLogReferences(replaceBo, "ip_grade_rule_alert", alertIds, updated);
        }
    }

    /**
     * 校验并记录一类直接引用替换
     *
     * 执行顺序：
     * 1. 校验直接引用没有发生并发漂移
     * 2. 记录直接引用替换明细
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param tableName 附件关联的业务表名
     * @param ids ID 列表
     * @param updatedRows 换码更新实际影响的记录数，用来与预期记录数核对
     */
    private void validateAndLogReferences(SecurityCodeConversionBo replaceBo, String tableName,
                                          List<Long> ids, int updatedRows) {
        // 1. 校验直接引用没有发生并发漂移
        validateUpdatedRows(tableName, ids.size(), updatedRows);
        // 2. 记录直接引用替换明细
        addReplaceLogList(replaceBo, tableName, ids);
    }

    /**
     * 单个池状态执行临时代码出库，正式代码未在同一逻辑池状态时再入库
     *
     * 执行顺序：
     * 1. 为同一池的一出一入生成同一个可追溯批次号
     * 2. 构建并写入临时代码调出日志
     * 3. 校验临时代码调出日志写入成功
     * 4. 校验调出日志已回填主键
     * 5. 构建正式代码当前池状态，普通池与 CRMW 池使用同一套独立参数
     * 6. 校验正式代码池状态已回填主键
     * 7. 记录新建的正式代码池状态
     *
     * @param poolStatus 投资池状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param crmwPool 是否为 CRMW 池表
     */
    private void convertOnePoolStatus(SecurityCodeConversionBo poolStatus,
                                       SecurityCodeConversionBo replaceBo,
                                       boolean crmwPool) {
        Date now = replaceBo.getUpdateTime();
        // 1. 为同一池的一出一入生成同一个可追溯批次号
        String conversionBatchNo = buildConversionBatchNo(crmwPool, now);
        // 2. 构建并写入临时代码调出日志
        SecurityCodeConversionBo outLog = buildTempOutAdjustLog(
                poolStatus, replaceBo, now, conversionBatchNo);
        int outLogRows = securityCodeConversionMapper.addAdjustLog(outLog);
        // 3. 校验临时代码调出日志写入成功
        validateUpdatedRows("ip_adjust_log.tempOut", 1, outLogRows);
        // 4. 校验调出日志已回填主键
        validateGeneratedId("ip_adjust_log.tempOut", outLog.getId());
        // 为调出日志复制原提交快照，原快照不存在时从临时证券主数据补建
        addConversionSnapshot(poolStatus, replaceBo, outLog, crmwPool, false);
        // 记录新建的临时代码调出日志
        addReplaceLog(replaceBo, "ip_adjust_log.tempOut", outLog.getId());

        int deletedRows = crmwPool
                ? securityCodeConversionMapper.deleteCrmwPoolStatusSoftById(poolStatus.getId(), now)
                : securityCodeConversionMapper.deletePoolStatusSoftById(poolStatus.getId(), now);
        // 校验旧池状态仍为本次加锁的数据
        validateUpdatedRows(crmwPool ? "ip_pool_status_crmw" : "ip_pool_status", 1, deletedRows);
        // 记录旧池状态退出明细
        addReplaceLog(replaceBo, crmwPool ? "ip_pool_status_crmw" : "ip_pool_status",
                poolStatus.getId());

        int formalCount;
        if (crmwPool) {
            boolean replaceCrmwReference = replaceBo.getTempSecurityCode().equals(
                    poolStatus.getCrmwScode());
            formalCount = securityCodeConversionMapper.queryActiveCrmwPoolStatusCount(
                    replaceBo.getSecurityCode(),
                    replaceCrmwReference ? replaceBo.getSecurityCode() : poolStatus.getCrmwScode(),
                    replaceCrmwReference ? replaceBo.getSecurityType() : poolStatus.getCrmwStype(),
                    poolStatus.getTargetPoolId());
        } else {
            formalCount = securityCodeConversionMapper.queryActivePoolStatusCount(
                    replaceBo.getSecurityCode(), poolStatus.getTargetPoolId());
        }
        if (formalCount > 0) {
            return;
        }

        // 构建并写入正式代码调入日志
        SecurityCodeConversionBo inLog = buildFormalInAdjustLog(
                poolStatus, replaceBo, now, conversionBatchNo);
        int inLogRows = securityCodeConversionMapper.addAdjustLog(inLog);
        // 校验正式代码调入日志写入成功
        validateUpdatedRows("ip_adjust_log.formalIn", 1, inLogRows);
        // 校验调入日志已回填主键
        validateGeneratedId("ip_adjust_log.formalIn", inLog.getId());
        // 正式代码调入直接取正式主档新增快照，不复制临时业务填写值
        addConversionSnapshot(poolStatus, replaceBo, inLog, crmwPool, true);
        // 承接原入池日志的有效附件关联，物理文件保持不变
        copyFormalInAttachments(poolStatus, replaceBo, inLog);
        // 记录新建的正式代码调入日志
        addReplaceLog(replaceBo, "ip_adjust_log.formalIn", inLog.getId());

        // 5. 构建正式代码当前池状态，普通池与 CRMW 池使用同一套独立参数
        SecurityCodeConversionBo newStatus = buildFormalPoolStatus(
                poolStatus, replaceBo, inLog, now);
        if (crmwPool) {
            int statusRows = securityCodeConversionMapper.addCrmwPoolStatus(newStatus);
            // 校验 CRMW 池正式代码状态写入成功
            validateUpdatedRows("ip_pool_status_crmw.formalIn", 1, statusRows);
        } else {
            int statusRows = securityCodeConversionMapper.addPoolStatus(newStatus);
            // 校验普通池正式代码状态写入成功
            validateUpdatedRows("ip_pool_status.formalIn", 1, statusRows);
        }
        // 6. 校验正式代码池状态已回填主键
        validateGeneratedId(crmwPool ? "ip_pool_status_crmw.formalIn"
                : "ip_pool_status.formalIn", newStatus.getId());
        // 7. 记录新建的正式代码池状态
        addReplaceLog(replaceBo, crmwPool ? "ip_pool_status_crmw.formalIn"
                : "ip_pool_status.formalIn", newStatus.getId());
    }

    /**
     * 为代码转换生成的调库日志写入完整证券快照
     *
     * 执行顺序：
     * 1. 正式代码始终从主档新增；临时出库仅在没有旧快照时从临时主档补建
     * 2. 每个生成的调库日志必须恰好有一条证券快照
     * 3. 以调库日志主键记录快照创建留痕
     *
     * @param poolStatus 投资池状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param targetLog 目标日志
     * @param crmwPool 是否为 CRMW 池表
     * @param formal 是否正式
     */
    private void addConversionSnapshot(SecurityCodeConversionBo poolStatus,
                                       SecurityCodeConversionBo replaceBo,
                                       SecurityCodeConversionBo targetLog,
                                       boolean crmwPool,
                                       boolean formal) {
        int inserted = 0;
        if (!formal && crmwPool) {
            inserted = securityCodeConversionMapper.addCrmwSecuritySnapshotFromSource(
                    poolStatus.getAdjustLogId(), targetLog.getId(), targetLog.getAdjusterId(),
                    formal, replaceBo, replaceBo.getUpdateTime());
        } else if (!formal) {
            inserted = securityCodeConversionMapper.addSecuritySnapshotFromSource(
                    poolStatus.getAdjustLogId(), targetLog.getId(), targetLog.getAdjusterId(),
                    formal, replaceBo, replaceBo.getUpdateTime());
        }
        // 1. 正式代码始终从主档新增；临时出库仅在没有旧快照时从临时主档补建
        if (formal || inserted == 0) {
            inserted = crmwPool
                    ? securityCodeConversionMapper.addCrmwSecuritySnapshotFromMaster(targetLog, replaceBo.getUpdateTime())
                    : securityCodeConversionMapper.addSecuritySnapshotFromMaster(targetLog.getId(),
                            targetLog.getAdjusterId(), targetLog.getSecurityCode(), replaceBo.getUpdateTime());
        }
        // 2. 每个生成的调库日志必须恰好有一条证券快照
        validateUpdatedRows(crmwPool ? "ip_adjust_security_snapshot_crmw"
                : "ip_adjust_security_snapshot", 1, inserted);
        // 3. 以调库日志主键记录快照创建留痕
        addReplaceLog(replaceBo, crmwPool
                ? "ip_adjust_security_snapshot_crmw.adjustLogId"
                : "ip_adjust_security_snapshot.adjustLogId", targetLog.getId());
    }

    /**
     * 将原入池日志的有效附件关联复制到正式代码调入日志
     *
     * 执行顺序：
     * 1. 校验附件关联完整复制
     * 2. 记录被复制的源附件主键
     *
     * @param poolStatus 投资池状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param inLog 调入日志
     */
    private void copyFormalInAttachments(SecurityCodeConversionBo poolStatus,
                                         SecurityCodeConversionBo replaceBo,
                                         SecurityCodeConversionBo inLog) {
        if (poolStatus.getAdjustLogId() == null) {
            return;
        }
        List<Long> attachmentIds = securityCodeConversionMapper
                .queryActiveAttachmentIdListForUpdate(poolStatus.getAdjustLogId());
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return;
        }
        int inserted = securityCodeConversionMapper.addFormalInAttachmentList(
                poolStatus.getAdjustLogId(), inLog.getId(), replaceBo.getUpdateTime());
        // 1. 校验附件关联完整复制
        validateUpdatedRows("sys_attachment.formalIn", attachmentIds.size(), inserted);
        // 2. 记录被复制的源附件主键
        addReplaceLogList(replaceBo, "sys_attachment.copyToFormalIn", attachmentIds);
    }

    /**
     * 生成带业务前缀的代码转换调库批次号
     *
     * 执行顺序：
     * 1. 普通池使用 BOND 前缀，CRMW 组合池使用 CRMW 前缀
     * 2. 拼接毫秒时间和八位随机字符生成换码批次号
     *
     * @param crmwPool 是否为 CRMW 池表
     * @param now 本次操作时间
     * @return 换码批次号
     */
    private String buildConversionBatchNo(boolean crmwPool, Date now) {
        String prefix = crmwPool ? "CRMW" : "BOND";
        String timeText = new SimpleDateFormat("yyyyMMddHHmmssSSS").format(now);
        String randomText = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        return prefix + timeText + randomText;
    }

    /**
     * 构建临时代码调出日志
     *
     * 执行顺序：
     * 1. 组装临时代码调出原因
     *
     * @param poolStatus 投资池状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param now 本次操作时间
     * @param conversionBatchNo 换码批次号
     * @return 证券代码转换记录
     */
    private SecurityCodeConversionBo buildTempOutAdjustLog(SecurityCodeConversionBo poolStatus,
                                                 SecurityCodeConversionBo replaceBo,
                                                 Date now,
                                                 String conversionBatchNo) {
        SecurityCodeConversionBo log = new SecurityCodeConversionBo();
        log.setSecurityCode(poolStatus.getSecurityCode());
        log.setSecurityShortName(poolStatus.getSecurityShortName());
        log.setSecurityType(poolStatus.getSecurityType());
        log.setCrmwName(poolStatus.getCrmwName());
        log.setCrmwScode(poolStatus.getCrmwScode());
        log.setCrmwMktcode(poolStatus.getCrmwMktcode());
        log.setCrmwStype(poolStatus.getCrmwStype());
        log.setAdjustType(ADJUST_TYPE_TEMP_OUT);
        log.setAdjustMode(AdjustMode.OUT.getCode());
        log.setAdjustBatchNo(conversionBatchNo);
        log.setTargetPoolId(poolStatus.getTargetPoolId());
        log.setTargetPoolName(poolStatus.getTargetPoolName());
        log.setPoolType(poolStatus.getPoolType());
        log.setAuditStatus(AuditStatus.APPROVED.getCode());
        log.setAdjusterId(SYSTEM_ADJUSTER_ID);
        log.setAdjusterName(SYSTEM_ADJUSTER_NAME);
        // 组装临时代码调出原因
        String reason = appendReasonDetails(REASON_TEMP_OUT,
                "临时代码：" + poolStatus.getSecurityCode(),
                "正式代码：" + replaceBo.getSecurityCode());
        log.setAdjustReason(reason);
        if (!TempOprtSource.JOB.getCode().equals(replaceBo.getOprtSource())) {
            log.setAdjustAdvice(reason);
        }
        log.setSubmitTime(now);
        log.setAuditTime(now);
        log.setEntryTime(now);
        return log;
    }

    /**
     * 构建正式代码调入日志
     *
     * 执行顺序：
     * 1. 构建保留原原因的正式代码调入说明
     *
     * @param poolStatus 投资池状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param now 本次操作时间
     * @param conversionBatchNo 换码批次号
     * @return 证券代码转换记录
     */
    private SecurityCodeConversionBo buildFormalInAdjustLog(SecurityCodeConversionBo poolStatus,
                                                  SecurityCodeConversionBo replaceBo,
                                                  Date now,
                                                  String conversionBatchNo) {
        SecurityCodeConversionBo log = new SecurityCodeConversionBo();
        log.setSecurityCode(replaceBo.getSecurityCode());
        log.setSecurityShortName(replaceBo.getShortName());
        log.setSecurityType(replaceBo.getSecurityType());
        boolean replaceCrmwReference = replaceBo.getTempSecurityCode().equals(
                poolStatus.getCrmwScode());
        log.setCrmwName(replaceCrmwReference ? replaceBo.getShortName() : poolStatus.getCrmwName());
        log.setCrmwScode(replaceCrmwReference ? replaceBo.getSecurityCode() : poolStatus.getCrmwScode());
        log.setCrmwMktcode(replaceCrmwReference
                ? replaceBo.getSecurityMarket() : poolStatus.getCrmwMktcode());
        log.setCrmwStype(replaceCrmwReference
                ? replaceBo.getSecurityType() : poolStatus.getCrmwStype());
        log.setAdjustType(poolStatus.getAdjustType());
        log.setAdjustMode(AdjustMode.IN.getCode());
        log.setAdjustBatchNo(conversionBatchNo);
        log.setTargetPoolId(poolStatus.getTargetPoolId());
        log.setTargetPoolName(poolStatus.getTargetPoolName());
        log.setPoolType(poolStatus.getPoolType());
        log.setAuditStatus(AuditStatus.APPROVED.getCode());
        log.setAdjusterId(poolStatus.getAdjusterId() != null
                ? poolStatus.getAdjusterId() : SYSTEM_ADJUSTER_ID);
        log.setAdjusterName(poolStatus.getAdjusterName() != null
                ? poolStatus.getAdjusterName() : SYSTEM_ADJUSTER_NAME);
        // 构建保留原原因的正式代码调入说明
        String reason = buildFormalInReason(poolStatus, replaceBo);
        log.setAdjustReason(reason);
        if (!TempOprtSource.JOB.getCode().equals(replaceBo.getOprtSource())) {
            log.setAdjustAdvice(reason);
        }
        log.setSubmitTime(now);
        log.setAuditTime(now);
        log.setEntryTime(now);
        return log;
    }

    /**
     * 构建普通池或 CRMW 池正式代码状态
     *
     * 执行顺序：
     * 1. 构建保留原原因的正式代码调入说明
     *
     * @param oldStatus 旧状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param inLog 调入日志
     * @param now 本次操作时间
     * @return 证券代码转换记录
     */
    private SecurityCodeConversionBo buildFormalPoolStatus(SecurityCodeConversionBo oldStatus,
                                                 SecurityCodeConversionBo replaceBo,
                                                 SecurityCodeConversionBo inLog,
                                                 Date now) {
        SecurityCodeConversionBo status = new SecurityCodeConversionBo();
        status.setSecurityCode(replaceBo.getSecurityCode());
        status.setSecurityShortName(replaceBo.getShortName());
        status.setSecurityType(replaceBo.getSecurityType());
        status.setCrmwName(inLog.getCrmwName());
        status.setCrmwScode(inLog.getCrmwScode());
        status.setCrmwMktcode(inLog.getCrmwMktcode());
        status.setCrmwStype(inLog.getCrmwStype());
        status.setAdjustType(oldStatus.getAdjustType());
        status.setAdjustMode(AdjustMode.IN.getCode());
        status.setAdjustBatchNo(inLog.getAdjustBatchNo());
        status.setAdjustLogId(inLog.getId());
        status.setTargetPoolId(oldStatus.getTargetPoolId());
        status.setTargetPoolName(oldStatus.getTargetPoolName());
        status.setPoolType(oldStatus.getPoolType());
        status.setAuditStatus(AuditStatus.APPROVED.getCode());
        status.setAdjusterId(oldStatus.getAdjusterId() != null
                ? oldStatus.getAdjusterId() : SYSTEM_ADJUSTER_ID);
        status.setAdjusterName(oldStatus.getAdjusterName() != null
                ? oldStatus.getAdjusterName() : SYSTEM_ADJUSTER_NAME);
        // 构建保留原原因的正式代码调入说明
        String reason = buildFormalInReason(oldStatus, replaceBo);
        status.setAdjustReason(reason);
        if (!TempOprtSource.JOB.getCode().equals(replaceBo.getOprtSource())) {
            status.setAdjustAdvice(reason);
        }
        status.setSubmitTime(now);
        status.setAuditTime(now);
        status.setEntryTime(now);
        status.setIsDeleted(0);
        status.setCrteTime(now);
        status.setUpdtTime(now);
        return status;
    }

    /**
     * 在原在池原因后补充代码转换信息
     *
     * 执行顺序：
     * 1. 在原原因后补充代码映射
     *
     * @param poolStatus 投资池状态
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @return 正式调入原因
     */
    private String buildFormalInReason(SecurityCodeConversionBo poolStatus, SecurityCodeConversionBo replaceBo) {
        String baseReason = poolStatus.getAdjustReason() == null
                || poolStatus.getAdjustReason().trim().isEmpty()
                ? REASON_FORMAL_IN : poolStatus.getAdjustReason().trim();
        // 在原原因后补充代码映射
        return appendReasonDetails(baseReason,
                "代码替换：" + poolStatus.getSecurityCode() + "→" + replaceBo.getSecurityCode());
    }

    /**
     * 在业务原因后追加全角括号明细
     *
     * 执行顺序：
     * 1. 在基础原因之后添加全角括号，括号内按原顺序拼接各条明细
     *
     * @param baseReason 待追加换码明细的基础调整原因
     * @param details 明细
     * @return 原因明细
     */
    private String appendReasonDetails(String baseReason, String... details) {
        StringBuilder builder = new StringBuilder(baseReason).append('（');
        for (int index = 0; index < details.length; index++) {
            if (index > 0) {
                builder.append('；');
            }
            builder.append(details[index]);
        }
        return builder.append('）').toString();
    }

    /**
     * 构建迁移及替换日志公共参数
     *
     * 执行顺序：
     * 1. 解析临时证券展示名称
     * 2. 解析临时证券市场
     * 3. 解析正式证券全称和简称，兼容调用方只提供 securityName
     *
     * @param tempSecurity 临时证券
     * @param req 临时及正式证券信息
     * @return 证券代码转换记录
     */
    private SecurityCodeConversionBo buildReplaceBo(SecurityCodeConversionBo tempSecurity,
                                               SecurityCodeConversionReq req) {
        SecurityCodeConversionBo bo = new SecurityCodeConversionBo();
        bo.setTempSecurityCode(req.getTempSecurityCode().trim());
        // 1. 解析临时证券展示名称
        bo.setTempSecurityName(resolveSecurityName(tempSecurity));
        // 2. 解析临时证券市场
        bo.setTempSecurityMarket(req.getTempSecurityMarket().trim());
        bo.setTempSecurityType(tempSecurity.getSecurityType());
        // 3. 解析正式证券全称和简称，兼容调用方只提供 securityName
        bo.setFullName(resolveFormalFullName(req));
        // 解析正式证券简称
        bo.setShortName(resolveFormalShortName(req));
        bo.setSecurityName(bo.getShortName());
        bo.setSecurityCode(req.getSecurityCode().trim());
        bo.setWindCode(bo.getSecurityCode());
        bo.setSecurityMarket(req.getSecurityMarket().trim());
        bo.setSecurityType(req.getSecurityType().trim());
        bo.setOprtSource(req.getOprtSource().trim());
        bo.setReplaceStatus("success");
        bo.setUpdateTime(new Date());
        return bo;
    }

    /**
     * 解析正式证券全称
     *
     * 执行顺序：
     * 1. 正式全称有内容时去掉首尾空白后使用，否则返回去掉首尾空白的通用名称
     *
     * @param req 临时及正式证券信息
     * @return 正式全称
     */
    private String resolveFormalFullName(SecurityCodeConversionReq req) {
        // 判断字符串是否有值
        if (hasText(req.getSecurityFullName())) {
            return req.getSecurityFullName().trim();
        }
        return req.getSecurityName().trim();
    }

    /**
     * 解析正式证券简称
     *
     * 执行顺序：
     * 1. 正式简称有内容时去掉首尾空白后使用，否则返回去掉首尾空白的通用名称
     *
     * @param req 临时及正式证券信息
     * @return 正式简称
     */
    private String resolveFormalShortName(SecurityCodeConversionReq req) {
        // 判断字符串是否有值
        if (hasText(req.getSecurityShortName())) {
            return req.getSecurityShortName().trim();
        }
        return req.getSecurityName().trim();
    }

    /**
     * 解析证券展示名称
     *
     * 执行顺序：
     * 1. 优先使用证券简称
     * 2. 证券简称为空时使用证券全称
     *
     * @param security 证券
     * @return 证券名称
     */
    private String resolveSecurityName(SecurityCodeConversionBo security) {
        // 1. 优先使用证券简称
        if (hasText(security.getShortName())) {
            return security.getShortName().trim();
        }
        // 2. 证券简称为空时使用证券全称
        if (hasText(security.getFullName())) {
            return security.getFullName().trim();
        }
        return security.getWindCode();
    }

    /**
     * 校验转换请求
     *
     * 执行顺序：
     * 1. 校验临时代码
     * 2. 校验正式代码
     * 3. 校验明确提供的临时市场
     * 4. 校验正式市场
     * 5. 校验正式类型
     * 6. 校验操作来源
     * 7. 校验操作来源枚举
     *
     * @param req 临时及正式证券信息
     */
    private void validateConversionReq(SecurityCodeConversionReq req) {
        if (req == null) {
            throw new BizException("证券代码转换请求不能为空");
        }
        // 1. 校验临时代码
        validateRequired(req.getTempSecurityCode(), "临时证券代码不能为空");
        // 2. 校验正式代码
        validateRequired(req.getSecurityCode(), "正式证券代码不能为空");
        // 判断字符串是否有值
        if (!hasText(req.getSecurityName())
                // 判断字符串是否有值
                && (!hasText(req.getSecurityFullName()) || !hasText(req.getSecurityShortName()))) {
            throw new BizException("正式证券名称不能为空，须提供 securityName，或同时提供全称和简称");
        }
        // 3. 校验明确提供的临时市场
        validateRequired(req.getTempSecurityMarket(), "临时证券市场不能为空");
        if (!MarketCode.isValid(req.getTempSecurityMarket().trim())
                || MarketCode.UNKNOWN.getCode().equals(req.getTempSecurityMarket().trim())) {
            throw new BizException("临时证券市场不合法，tempSecurityMarket=" + req.getTempSecurityMarket());
        }
        // 4. 校验正式市场
        validateRequired(req.getSecurityMarket(), "正式证券市场不能为空");
        // 5. 校验正式类型
        validateRequired(req.getSecurityType(), "正式证券类型不能为空");
        // 6. 校验操作来源
        validateRequired(req.getOprtSource(), "操作来源不能为空");
        if (req.getTempSecurityCode().trim().equalsIgnoreCase(req.getSecurityCode().trim())) {
            throw new BizException("正式证券代码不能与临时代码相同");
        }
        if (req.getTempSecurityCode().trim().length() > RUNTIME_SECURITY_CODE_MAX_LENGTH
                || req.getSecurityCode().trim().length() > RUNTIME_SECURITY_CODE_MAX_LENGTH) {
            throw new BizException("证券代码长度不能超过 " + RUNTIME_SECURITY_CODE_MAX_LENGTH + " 位");
        }
        if (!MarketCode.isValid(req.getSecurityMarket().trim())) {
            throw new BizException("正式证券市场不合法，securityMarket=" + req.getSecurityMarket());
        }
        if (MarketCode.COMPANY.getCode().equals(req.getSecurityMarket().trim())) {
            throw new BizException("债券正式证券市场不能为主体市场");
        }
        // 7. 校验操作来源枚举
        if (!isValidOprtSource(req.getOprtSource().trim())) {
            throw new BizException("操作来源不合法，oprtSource=" + req.getOprtSource());
        }
    }

    /**
     * 校验必填字符串
     *
     * 执行顺序：
     * 1. 判断必填字符串是否有值
     *
     * @param value 待统一空值的文本
     * @param message 返回给调用方的处理信息
     */
    private void validateRequired(String value, String message) {
        // 判断必填字符串是否有值
        if (!hasText(value)) {
            throw new BizException(message);
        }
    }

    /**
     * 判断操作来源是否合法
     *
     * 执行顺序：
     * 1. 依次比较各操作来源的枚举编码，找到匹配时返回 true
     *
     * @param value 待统一空值的文本
     * @return true=操作来源在允许范围内，false=操作来源不在允许范围内
     */
    private boolean isValidOprtSource(String value) {
        for (TempOprtSource item : TempOprtSource.values()) {
            if (item.getCode().equals(value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断字符串是否有值
     *
     * 执行顺序：
     * 1. 检查文本是否为空，去掉首尾空白后判断是否仍有内容
     *
     * @param value 待统一空值的文本
     * @return true=文本含非空白字符，false=文本为空或只有空白
     */
    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * 校验批量更新影响行数
     *
     * 执行顺序：
     * 1. 校验批量更新影响行数，条件不满足时终止处理
     *
     * @param target 目标
     * @param expected 建表脚本定义的预期表结构
     * @param actual 实际
     */
    private void validateUpdatedRows(String target, int expected, int actual) {
        if (expected != actual) {
            throw new BizException("证券代码转换期间数据已变化，target=" + target
                    + "，expected=" + expected + "，actual=" + actual);
        }
    }

    /**
     * 校验新增记录已回填主键
     *
     * 执行顺序：
     * 1. 校验新增记录已回填主键，条件不满足时终止处理
     *
     * @param target 目标
     * @param id 登记主键
     */
    private void validateGeneratedId(String target, Long id) {
        if (id == null) {
            throw new BizException("证券代码转换新增记录未回填主键，target=" + target);
        }
    }

    /**
     * 复核运行态引用已全部迁移
     *
     * 执行顺序：
     * 1. 统计迁移后仍引用临时代码的运行数据，数量大于 0 时抛出异常
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     */
    private void validateNoRuntimeReference(SecurityCodeConversionBo replaceBo) {
        int count = securityCodeConversionMapper.queryRuntimeReferenceCount(replaceBo);
        if (count > 0) {
            throw new BizException("临时代码仍被运行态业务数据引用，tempSecurityCode="
                    + replaceBo.getTempSecurityCode() + "，referenceCount=" + count);
        }
    }

    /**
     * 写入一条替换日志
     *
     * 执行顺序：
     * 1. 新增证券代码换码日志
     * 2. 校验转换日志写入成功
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param tableName 附件关联的业务表名
     * @param recordId 原业务主键
     */
    private void addReplaceLog(SecurityCodeConversionBo replaceBo, String tableName, Long recordId) {
        replaceBo.setReplaceTableName(tableName);
        replaceBo.setReplaceRecordId(recordId);
        int inserted = securityCodeConversionMapper.addSecurityCodeConversionLog(replaceBo);
        // 校验转换日志写入成功
        validateUpdatedRows("rrs_temp_security_code_update_log", 1, inserted);
    }

    /**
     * 批量写入替换日志
     *
     * 执行顺序：
     * 1. 逐项写入一条替换日志
     *
     * @param replaceBo 本次换码记录，包含旧代码、新代码和操作来源
     * @param tableName 附件关联的业务表名
     * @param recordIds 记录ID 列表
     */
    private void addReplaceLogList(SecurityCodeConversionBo replaceBo,
                                   String tableName,
                                   List<Long> recordIds) {
        for (Long recordId : recordIds) {
            // 写入单条业务引用替换日志
            addReplaceLog(replaceBo, tableName, recordId);
        }
    }
}
