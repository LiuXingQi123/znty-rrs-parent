package com.znty.rrs.service;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.enums.AdjustMode;
import com.znty.rrs.common.enums.AuditStatus;
import com.znty.rrs.common.enums.FundInvestmentType;
import com.znty.rrs.common.enums.MarketCode;
import com.znty.rrs.common.enums.RelationType;
import com.znty.rrs.common.enums.TempOprtSource;
import com.znty.rrs.common.enums.TempStatus;
import com.znty.rrs.common.util.MarketCodeMatchUtil;
import com.znty.rrs.entity.bo.FundAdjustLogBo;
import com.znty.rrs.entity.bo.FundInfoBo;
import com.znty.rrs.entity.bo.InvestmentPoolBo;
import com.znty.rrs.entity.bo.PoolRelationBo;
import com.znty.rrs.entity.bo.TempFundCodeBo;
import com.znty.rrs.entity.bo.TempFundCodeUpdateLogBo;
import com.znty.rrs.entity.tempfundcode.TempFundCodeDto;
import com.znty.rrs.entity.tempfundcode.TempFundCodeReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FundPoolAdjustMapper;
import com.znty.rrs.mapper.InvestmentPoolMapper;
import com.znty.rrs.mapper.TempFundCodeMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.annotation.Resource;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 管理基金临时代码的录入、转正和取消发行
 *
 * 提供临时基金和正式基金的检索，支持维护仍处于临时状态的登记记录
 * 转正时替换在途申请对临时代码的引用，并处理原临时基金的在池记录
 */
@Service
public class TempFundCodeService {

    /** 系统调出操作人 ID */
    private static final String SYSTEM_USER_ID = "0";

    /** 系统调出操作人名称 */
    private static final String SYSTEM_USER_NAME = "系统";

    /** 与债券临时代码调出一致的业务类型 */
    private static final String TEMP_OUT_TYPE = "临时代码调出";

    /** 互斥配套调出类型 */
    private static final String MUTEX_OUT_TYPE = "互斥调整";

    /** 原在池记录缺少原因时使用的正式代码调入原因 */
    private static final String REASON_FORMAL_IN = "基金正式代码调入";

    /** 基金临时代码及替换明细访问组件 */
    @Resource
    private TempFundCodeMapper tempFundCodeMapper;

    /** 基金主档行锁及基金日志、池状态写入组件 */
    @Resource
    private FundPoolAdjustMapper fundPoolAdjustMapper;

    /** 投资池配置查询组件 */
    @Resource
    private InvestmentPoolMapper investmentPoolMapper;

    /** 转正后的基金附件关联继承组件 */
    @Resource
    private SysAttachmentService sysAttachmentService;

    /**
     * 分页查询未删除的基金临时代码登记
     *
     * 执行顺序：
     * 1. 补齐分页请求并开启分页，紧接着查询登记
     * 2. 读取总条数并组装分页结果
     *
     * @param req 筛选及分页条件
     * @return 登记分页
     */
    public PageResult<TempFundCodeDto> queryTempFundCodePage(TempFundCodeReq req) {
        TempFundCodeReq query = req == null ? new TempFundCodeReq() : req;
        // 1. 开启分页后立即查询登记，保留状态和来源筛选
        PageHelper.startPage(query.getPageIndex(), query.getPageSize());
        List<TempFundCodeDto> rows = tempFundCodeMapper.queryTempFundCodePage(query);
        // 2. 读取总条数并返回分页结果
        PageInfo<TempFundCodeDto> page = new PageInfo<>(rows);
        return new PageResult<>(rows, page.getTotal(), query.getPageIndex(), query.getPageSize());
    }

    /**
     * 查询新增所用的基金产品类型
     *
     * 执行顺序：
     * 1. 查询有效的基金产品类型并组装选项
     *
     * @param req 查询参数，当前无需额外条件
     * @return 基金产品类型集合
     */
    public TempFundCodeDto.OptionBundle queryTempFundCodeOptions(TempFundCodeReq req) {
        TempFundCodeDto.OptionBundle options = new TempFundCodeDto.OptionBundle();
        options.setSecurityTypes(tempFundCodeMapper.queryFundTypeList());
        return options;
    }

    /**
     * 按代码、全称或简称搜索已有正式基金
     *
     * 执行顺序：
     * 1. 缺少请求时使用空查询条件，再查询符合条件的正式基金
     *
     * @param req 搜索关键字
     * @return 最多五十条正式基金选项
     */
    public List<TempFundCodeDto.FormalFundOption> queryFormalFundOptionList(TempFundCodeReq req) {
        return tempFundCodeMapper.queryFormalFundOptionList(req == null ? new TempFundCodeReq() : req);
    }

    /**
     * 在同一事务内新增登记、占位主档和审计快照
     *
     * 基金字典行锁用于让新增登记依次检查代码是否已占用
     *
     * 执行顺序：
     * 1. 校验录入信息并锁定基金字典行
     * 2. 检查基金主档和登记是否已占用代码
     * 3. 写入临时登记并确认已生成主键
     * 4. 写入可用于调库的占位主档
     * 5. 保存新增审计快照并返回登记详情
     *
     * @param req 四项录入信息及当前操作人
     * @return 新增登记
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public TempFundCodeDto addTempFundCode(TempFundCodeReq req) {
        // 1. 验证四项录入信息、产品类型和操作人
        validateAddReq(req);
        // 2. 基金字典行锁持有期间复核代码占用，已删除主档仍占用原代码
        if (!tempFundCodeMapper.queryFundCodeReferenceIdList(req.getTempFundCode()).isEmpty()) {
            throw new BizException("临时基金代码已存在于基金主档，fundCode=" + req.getTempFundCode());
        }
        if (tempFundCodeMapper.queryTempFundCodeCount(req.getTempFundCode()) > 0) {
            throw new BizException("临时基金代码已存在于登记，fundCode=" + req.getTempFundCode());
        }
        Date now = new Date();
        TempFundCodeBo bo = new TempFundCodeBo();
        bo.setTempFundCode(req.getTempFundCode());
        bo.setTempFundShortName(req.getTempFundShortName());
        bo.setTempMarketCode(req.getTempMarketCode());
        bo.setTempSecurityType(req.getTempSecurityType());
        bo.setTempIssueDate(req.getTempIssueDate());
        bo.setStatus(TempStatus.TEMPORARY.getCode());
        bo.setOprtSource(TempOprtSource.MANUAL.getCode());
        bo.setIsDeleted(0);
        bo.setCrteTime(now);
        bo.setUpdtTime(now);
        // 3. 同一事务写入人工登记，并确认生成登记主键
        if (tempFundCodeMapper.addTempFundCode(bo) != 1 || bo.getId() == null) {
            throw new BizException("基金临时代码登记写入失败，fundCode=" + bo.getTempFundCode());
        }
        // 4. 创建可用于调库的占位主档，全称使用简称，来源为 temporary、状态为 L
        if (tempFundCodeMapper.addTempFundInfo(bo) != 1) {
            throw new BizException("临时基金占位主档写入失败，fundCode=" + bo.getTempFundCode());
        }
        // 5. 审计与登记同事务保存，任何失败回滚主档和登记
        saveEvent(bo, req.getOperatorId(), "INSERT", now);
        return tempFundCodeMapper.queryTempFundCodeDetail(bo.getId());
    }

    /**
     * 人工转正：替换在途日志，在池成员生成统一批次的系统直通调出和调入日志
     *
     * 执行顺序：
     * 1. 校验登记 ID 和操作人，规范正式基金代码
     * 2. 调用统一转正流程（来源标记为 manual）并返回登记详情
     *
     * @param req 登记 ID、已有正式基金代码及当前操作人
     * @return 转正后的登记和正式信息快照
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public TempFundCodeDto editTempFundCodeToUpdated(TempFundCodeReq req) {
        // 1. 校验登记 ID 和操作人
        validateIdReq(req);
        // 2. 规范正式基金代码，不接受客户端提供的正式信息
        String formalCode = requireText(req.getFundCode(), "正式基金代码", 100);
        // 3. 以人工来源执行统一的临时基金转正流程，即时调库日志调整人取当前登录用户
        String operatorName = req.getOperatorName() != null && !req.getOperatorName().trim().isEmpty()
                ? req.getOperatorName().trim() : req.getOperatorId();
        return convertToUpdated(req.getId(), formalCode, req.getOperatorId(), operatorName, TempOprtSource.MANUAL.getCode());
    }

    /**
     * 定时任务自动转正：读取外部数据已补齐的正式基金代码并执行与人工一致的转正流程
     *
     * 执行顺序：
     * 1. 校验登记 ID 有效并读取原登记中外部补齐的正式基金代码
     * 2. 以系统身份和 job 来源执行统一转正流程，单条失败由事务回滚并保留 temporary 状态
     *
     * @param id 基金临时代码登记 ID
     * @return 转正后的登记和正式信息快照
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public TempFundCodeDto editTempFundCodeToUpdatedByJob(Long id) {
        if (id == null || id <= 0) {
            throw new BizException("基金临时代码登记 ID 无效");
        }
        TempFundCodeBo initial = tempFundCodeMapper.queryTempFundCodeById(id);
        if (initial == null) {
            throw new BizException("基金临时代码不存在或已删除，id=" + id);
        }
        // 1. 规范化外部补齐的正式基金代码并检查长度上限
        String formalCode = requireText(initial.getFundCode(), "正式基金代码", 100);
        // 2. 以系统身份和定时任务来源执行统一转正流程
        return convertToUpdated(id, formalCode, SYSTEM_USER_ID, SYSTEM_USER_NAME, TempOprtSource.JOB.getCode());
    }

    /**
     * 人工与定时任务共用的临时基金转正流程
     *
     * 执行顺序：
     * 1. 读取原登记并按主档 ID 顺序锁定临时和正式基金主档
     * 2. 复核临时状态与正式主档字段，检查正式基金唯一关联与历史调库记录
     * 3. 更新登记为 updated 并写入主登记替换映射明细
     * 4. 校验并转换在途申请和有效在池记录，按需处理调入互斥配套调出
     * 5. 停用原占位主档并保存审计快照，返回最新登记详情
     *
     * @param id 登记主键 ID
     * @param formalCode 目标正式基金代码
     * @param operatorId 操作人 ID（人工为登录用户，定时任务为 0）
     * @param oprtSource 操作来源（manual 或 job）
     * @return 转正后的登记详情
     */
    private TempFundCodeDto convertToUpdated(Long id, String formalCode, String operatorId, String operatorName,
                                             String oprtSource) {
        TempFundCodeBo initial = tempFundCodeMapper.queryTempFundCodeById(id);
        if (initial == null) {
            throw new BizException("基金临时代码不存在或已删除，id=" + id);
        }
        // 1. 按主档 ID 顺序加锁，保持与提交和审批一致的顺序
        lockMasterRecords(Arrays.asList(initial.getTempFundCode(), formalCode));
        // 2. 主档锁后重新读取登记，阻断重复转正或并发取消
        TempFundCodeBo bo = requireOperableRecord(id);
        if (!initial.getTempFundCode().equals(bo.getTempFundCode())) {
            throw new BizException("基金临时代码已变化，请刷新，id=" + id);
        }
        if (formalCode.equalsIgnoreCase(bo.getTempFundCode())) {
            throw new BizException("正式基金代码不能与临时代码相同");
        }
        TempFundCodeDto.FormalFundOption formal = tempFundCodeMapper.queryFormalFundByCode(formalCode);
        if (formal == null) {
            throw new BizException("正式基金不存在、已终止或属于临时占位，fundCode=" + formalCode);
        }
        if (formal.getFundCode().equalsIgnoreCase(bo.getTempFundCode())) {
            throw new BizException("正式基金代码不能与临时代码相同");
        }
        // 校验正式主档字段，缺少必填信息时提示补齐
        validateFormalFund(formal);
        // 校验正式代码未被其他临时代码关联（对齐债券，不排除历史软删除）
        validateFormalFundAssociation(bo.getId(), formal.getFundCode());
        // 校验正式基金不存在任何历史调库记录（对齐债券，不限审批状态与删除标记）
        validateFormalFundAdjustHistory(formal.getFundCode());
        Date now = new Date();
        bo.setFundCode(formal.getFundCode());
        bo.setFundName(formal.getFundName());
        bo.setFundShortName(formal.getFundShortName());
        bo.setMarketCode(formal.getMarketCode());
        bo.setSecurityType(formal.getSecurityType());
        bo.setStatus(TempStatus.UPDATED.getCode());
        bo.setOprtSource(oprtSource);
        bo.setUpdateTime(now);
        bo.setUpdtTime(now);
        // 3. 按临时状态条件保存，防止同一登记重复执行
        saveState(bo);
        // 无论是否存在在途或在池业务，均写入主登记的旧新代码映射记录（对齐债券）
        saveReplacement(bo, "rrs_temp_fund_code", bo.getId(), operatorId, now);
        // 4. 校验并转换在途基金申请和在池记录
        convertBusinessReferences(bo, operatorId, operatorName, now);
        // 5. 禁用旧占位主档，正式主档保持已有信息
        disableTemporaryMaster(bo, now);
        // 6. 记录转正后的完整登记快照
        saveEvent(bo, operatorId, "UPDATE", now);
        return tempFundCodeMapper.queryTempFundCodeDetail(bo.getId());
    }

    /**
     * 检查正式基金代码是否已被其他临时代码成功关联
     *
     * 执行顺序：
     * 1. 排除当前登记，查询同一正式代码的已更新记录
     * 2. 已有其他临时代码关联时拒绝重复关联
     *
     * @param tempCodeId 当前临时代码登记 ID
     * @param fundCode 目标正式基金代码
     */
    private void validateFormalFundAssociation(Long tempCodeId, String fundCode) {
        TempFundCodeBo associated = tempFundCodeMapper.queryAssociatedTempFundCode(fundCode, tempCodeId);
        if (associated != null) {
            throw new BizException("正式基金已被临时代码关联，不能重复关联，基金代码：" + fundCode
                    + "，已关联临时代码：" + associated.getTempFundCode()
                    + "，登记ID：" + associated.getId());
        }
    }

    /**
     * 正式基金存在任意历史调库日志时拒绝临时代码转正
     *
     * 执行顺序：
     * 1. 查询正式基金在基金调库日志表中的任意记录（不限审批状态与删除标记）
     * 2. 存在记录时拒绝转正并提示调库记录 ID
     *
     * @param fundCode 目标正式基金代码
     */
    private void validateFormalFundAdjustHistory(String fundCode) {
        FundAdjustLogBo history = tempFundCodeMapper.queryFormalFundAdjustHistory(fundCode);
        if (history != null) {
            throw new BizException("正式基金已有调库操作记录，不能用于临时代码转正，基金代码："
                    + history.getFundCode() + "，调库记录ID：" + history.getId());
        }
    }

    /**
     * 取消发行允许已有业务引用，停用主档并保留既有记录
     *
     * 执行顺序：
     * 1. 锁定临时基金主档并复核登记状态
     * 2. 按临时状态条件保存取消结果
     * 3. 停用占位主档
     * 4. 写入取消审计快照并返回登记详情
     *
     * @param req 登记 ID 和当前操作人
     * @return 已取消登记
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public TempFundCodeDto editTempFundCodeToCancelled(TempFundCodeReq req) {
        // 1. 锁定对应主档后复核登记，确认仍处于临时状态
        TempFundCodeBo bo = lockOperableRecord(req);
        Date now = new Date();
        bo.setStatus(TempStatus.CANCELLED.getCode());
        bo.setOprtSource(TempOprtSource.MANUAL.getCode());
        bo.setUpdateTime(now);
        bo.setUpdtTime(now);
        // 2. 按临时状态条件将登记改为已取消，允许已有在途或在池引用
        saveState(bo);
        // 3. 取消仅将占位主档置为 D，原日志、步骤和在池记录保留
        disableTemporaryMaster(bo, now);
        // 4. 保存取消后的审计快照
        saveEvent(bo, req.getOperatorId(), "UPDATE", now);
        return tempFundCodeMapper.queryTempFundCodeDetail(bo.getId());
    }

    /**
     * 临时登记无任何未删除基金日志或池状态引用时物理删除登记与占位主档，释放代码供重新录入
     *
     * 执行顺序：
     * 1. 锁定临时基金主档并复核登记状态
     * 2. 检查是否存在未删除的基金调库日志或在池记录
     * 3. 先将删除前的登记快照写入事件审计表
     * 4. 物理删除临时登记并物理删除 temporary 来源的占位基金主档
     *
     * @param req 登记 ID 和当前操作人
     * @return 删除成功后返回空数据
     */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public TempFundCodeDto deleteTempFundCode(TempFundCodeReq req) {
        // 1. 主档锁阻止引用检查与基金申请交叉执行
        TempFundCodeBo bo = lockOperableRecord(req);
        // 2. 检查未删除的调库日志和在池记录，存在引用时拒绝删除
        if (tempFundCodeMapper.queryCoreReferenceCount(bo.getTempFundCode()) > 0) {
            throw new BizException("临时基金已被调库业务使用，无法删除，fundCode=" + bo.getTempFundCode());
        }
        Date now = new Date();
        // 3. 物理删除前先写入 DELETE 审计快照，保留完整追溯记录
        saveEvent(bo, req.getOperatorId(), "DELETE", now);
        // 4. 物理删除临时代码登记与临时占位主档，释放代码供重新录入
        if (tempFundCodeMapper.deleteTempFundCodeById(bo.getId()) != 1) {
            throw new BizException("删除基金临时代码登记失败，id=" + bo.getId());
        }
        tempFundCodeMapper.deleteTemporaryFundInfo(bo.getTempFundCode());
        return null;
    }

    /**
     * 校验新增登记的四项录入字段和操作人
     *
     * 执行顺序：
     * 1. 检查请求和操作人
     * 2. 校验四项录入字段的必填和长度，并去掉首尾空格
     * 3. 校验市场编码
     * 4. 锁定有效基金字典行并核对产品类型
     *
     * @param req 录入请求
     */
    private void validateAddReq(TempFundCodeReq req) {
        if (req == null) {
            throw new BizException("新增基金临时代码参数不能为空");
        }
        // 1. 校验用于登记审计的操作人字段
        validateOperator(req);
        // 2. 校验录入字段的必填和长度，并去掉首尾空格
        req.setTempFundCode(requireText(req.getTempFundCode(), "临时基金代码", 100));
        // 校验基金简称，新增占位主档时也用它作为全称
        req.setTempFundShortName(requireText(req.getTempFundShortName(), "基金简称", 100));
        // 校验市场编码的必填和长度
        req.setTempMarketCode(requireText(req.getTempMarketCode(), "市场", 32));
        // 校验基金产品类型的必填和长度
        req.setTempSecurityType(requireText(req.getTempSecurityType(), "产品类型", 64));
        // 3. 核对录入的市场编码是否有效
        if (!MarketCode.isValid(req.getTempMarketCode())) {
            throw new BizException("基金市场编码无效，marketCode=" + req.getTempMarketCode());
        }
        // 4. 锁定基金字典行并校验产品类型，让新增登记依次检查代码是否已占用
        boolean validType = tempFundCodeMapper.queryFundTypeListForUpdate().stream()
                .anyMatch(type -> req.getTempSecurityType().equals(type.getSecurityType()));
        if (!validType) {
            throw new BizException("产品类型不属于有效基金字典，securityType=" + req.getTempSecurityType());
        }
    }

    /**
     * 校验状态操作的登记定位与操作人
     *
     * 执行顺序：
     * 1. 检查请求中是否有有效的登记 ID
     * 2. 校验操作人以便记录审计
     *
     * @param req 状态操作请求
     */
    private void validateIdReq(TempFundCodeReq req) {
        // 1. 检查请求是否包含有效的登记 ID
        if (req == null || req.getId() == null || req.getId() <= 0) {
            throw new BizException("基金临时代码登记 ID 无效");
        }
        // 2. 校验状态变更审计所需的操作人
        validateOperator(req);
    }

    /**
     * 校验审计操作人字段
     *
     * 执行顺序：
     * 1. 检查操作人 ID 的必填和长度，并去掉首尾空格
     *
     * @param req 人工操作请求
     */
    private void validateOperator(TempFundCodeReq req) {
        // 检查操作人 ID 的必填和长度，保证可写入审计记录
        req.setOperatorId(requireText(req.getOperatorId(), "操作人 ID", 20));
    }

    /**
     * 校验必填文字并返回规范输入
     *
     * 执行顺序：
     * 1. 拒绝空值和只包含空白的输入
     * 2. 去掉首尾空格，校验长度后返回
     *
     * @param value 原始输入
     * @param field 展示用字段名
     * @param max 数据库字段最大长度
     * @return 去掉首尾空格的输入
     */
    private String requireText(String value, String field, int max) {
        if (value == null || value.trim().isEmpty()) {
            throw new BizException(field + "不能为空");
        }
        String text = value.trim();
        if (text.length() > max) {
            throw new BizException(field + "长度不能超过" + max);
        }
        return text;
    }

    /**
     * 校验正式基金主档的全称、简称和市场
     *
     * 正式基金查询已通过基金字典筛选产品类型
     *
     * 执行顺序：
     * 1. 检查正式基金全称的必填和长度
     * 2. 检查正式基金简称的必填和长度
     * 3. 检查正式基金的市场编码
     *
     * @param formal 已从主档读取的正式基金
     */
    private void validateFormalFund(TempFundCodeDto.FormalFundOption formal) {
        // 1. 校验正式主档全称，保证转正时能保存完整名称
        requireText(formal.getFundName(), "正式基金全称，fundCode=" + formal.getFundCode(), 300);
        // 2. 校验正式主档简称，保证转正时能保存简称
        requireText(formal.getFundShortName(), "正式基金简称，fundCode=" + formal.getFundCode(), 100);
        // 3. 校验正式主档的市场编码
        if (!MarketCode.isValid(formal.getMarketCode())) {
            throw new BizException("正式基金市场无效，fundCode=" + formal.getFundCode());
        }
    }

    /**
     * 按主档 ID 顺序加行锁，与基金提交、审批使用同一锁对象，并拒绝重复或缺失主档
     *
     * 执行顺序：
     * 1. 按主档 ID 顺序锁定指定基金的主档
     * 2. 确认每个基金代码恰好对应一条主档
     *
     * @param codes 本次需要锁定的临时和正式基金代码
     */
    private void lockMasterRecords(List<String> codes) {
        // 1. 锁定提交、审批和转正共用的基金主档
        List<FundInfoBo> funds = fundPoolAdjustMapper.queryFundListForUpdate(codes);
        // 2. 检查每个代码是否恰好对应一条主档
        for (String code : codes) {
            long count = funds.stream().filter(fund -> code.equalsIgnoreCase(fund.getFundCode())).count();
            if (count != 1) {
                throw new BizException("基金主档缺失或代码重复，fundCode=" + code);
            }
        }
    }

    /**
     * 为取消、删除锁定基金主档并复核登记状态
     *
     * 执行顺序：
     * 1. 校验登记 ID 和操作人
     * 2. 读取登记确定临时基金代码
     * 3. 锁定该基金主档
     * 4. 重新读取登记并确认仍为临时状态
     *
     * @param req 登记 ID 和操作人
     * @return 当前有效临时登记
     */
    private TempFundCodeBo lockOperableRecord(TempFundCodeReq req) {
        // 1. 校验状态操作参数
        validateIdReq(req);
        // 2. 读取登记以确定需要加锁的基金代码
        TempFundCodeBo initial = tempFundCodeMapper.queryTempFundCodeById(req.getId());
        if (initial == null) {
            throw new BizException("基金临时代码不存在或已删除，id=" + req.getId());
        }
        // 3. 锁定临时基金主档，避免状态变更与调库写入交叉执行
        lockMasterRecords(Collections.singletonList(initial.getTempFundCode()));
        // 4. 主档锁查询已清除会话缓存，重新读取登记以复核状态
        return requireOperableRecord(req.getId());
    }

    /**
     * 在主档锁之后读取临时登记，禁止重复状态操作
     *
     * 执行顺序：
     * 1. 按登记 ID 查询未删除记录
     * 2. 确认登记存在且仍为临时状态后返回
     *
     * @param id 登记主键
     * @return 尚未删除且仍为临时状态的登记
     */
    private TempFundCodeBo requireOperableRecord(Long id) {
        TempFundCodeBo bo = tempFundCodeMapper.queryTempFundCodeById(id);
        if (bo == null) {
            throw new BizException("基金临时代码不存在或已删除，id=" + id);
        }
        if (!TempStatus.TEMPORARY.getCode().equals(bo.getStatus())) {
            throw new BizException("只有临时状态允许该操作，id=" + id + "，status=" + bo.getStatus());
        }
        return bo;
    }

    /**
     * 条件更新登记并检查影响行数
     *
     * 执行顺序：
     * 1. 仅更新仍为临时状态的登记，确认恰好更新一条
     *
     * @param bo 目标状态及正式快照
     */
    private void saveState(TempFundCodeBo bo) {
        if (tempFundCodeMapper.editTempFundCodeState(bo) != 1) {
            throw new BizException("基金临时代码状态已变化，请刷新，id=" + bo.getId());
        }
    }

    /**
     * 禁用原占位主档，拒绝缺失或被外部来源覆盖的数据
     *
     * 执行顺序：
     * 1. 仅停用原临时占位主档，确认恰好更新一条
     *
     * @param bo 主档加锁后复核的临时代码登记
     * @param now 当前操作时间
     */
    private void disableTemporaryMaster(TempFundCodeBo bo, Date now) {
        if (tempFundCodeMapper.editTempFundInfoToDisabled(bo.getTempFundCode(), now) != 1) {
            throw new BizException("临时基金占位主档缺失或来源不一致，fundCode=" + bo.getTempFundCode());
        }
    }

    /**
     * 将状态变更后的全字段登记与操作人写入审计
     *
     * 执行顺序：
     * 1. 写入完整登记快照和操作人，确认恰好写入一条
     *
     * @param bo 当前登记
     * @param operatorId 人工操作人
     * @param oprtType 审计操作类型：INSERT=新增 / UPDATE=修改 / DELETE=删除
     * @param now 操作时间
     */
    private void saveEvent(TempFundCodeBo bo, String operatorId, String oprtType, Date now) {
        if (tempFundCodeMapper.addTempFundCodeEvent(bo.getId(), operatorId, oprtType, now) != 1) {
            throw new BizException("基金临时代码审计写入失败，id=" + bo.getId());
        }
    }

    /**
     * 转正时校验并更新在途申请和有效在池记录
     *
     * 执行顺序：
     * 1. 读取在途日志、临时基金有效在池记录和正式基金当前有效在池记录
     * 2. 校验目标池存在、正式基金市场匹配、在途方向与池状态无冲突及来源、限制、互斥池关系，计算配套调入互斥出池项
     * 3. 统一批次号处理在池记录的临时调出、正式调入、附件继承及互斥配套调出
     * 4. 替换在途申请中的基金主档信息并补充在途调入互斥配套调出记录
     *
     * @param bo 原临时代码及权威正式快照
     * @param operatorId 人工或任务操作人
     * @param now 转正时间
     */
    private void convertBusinessReferences(TempFundCodeBo bo, String operatorId, String operatorName, Date now) {
        List<FundAdjustLogBo> pending = tempFundCodeMapper.queryPendingAdjustLogList(bo.getTempFundCode());
        List<TempFundCodeDto.PoolStatusReference> tempActive =
                tempFundCodeMapper.queryActivePoolStatusList(bo.getTempFundCode());
        if (pending.isEmpty() && tempActive.isEmpty()) {
            return;
        }
        List<TempFundCodeDto.PoolStatusReference> formalActiveList =
                tempFundCodeMapper.queryActivePoolStatusList(bo.getFundCode());
        Map<Long, TempFundCodeDto.PoolStatusReference> formalActiveMap = new LinkedHashMap<>();
        if (formalActiveList != null) {
            for (TempFundCodeDto.PoolStatusReference status : formalActiveList) {
                formalActiveMap.putIfAbsent(status.getTargetPoolId(), status);
            }
        }
        // 加载全部投资池配置用于校验市场及池关系
        Map<Long, InvestmentPoolBo> poolMap = loadPoolMap();
        List<PoolRelationBo> relations = fundPoolAdjustMapper.queryAllPoolRelationList();
        if (relations == null) {
            relations = Collections.emptyList();
        }
        List<TempFundCodeDto.PoolStatusReference> activeMutexOut = new ArrayList<>();
        List<FundAdjustLogBo> pendingMutexOut = new ArrayList<>();
        // 1. 校验转正计划（池存在、市场、在途方向与状态冲突、池关系与互斥配套调出）
        validateConversionPlan(bo, tempActive, pending, formalActiveMap, poolMap, relations, activeMutexOut, pendingMutexOut);

        String taskLabel = TempOprtSource.JOB.getCode().equals(bo.getOprtSource())
                ? ScheduledAdjustLogHelper.taskLabel(FundTempCodeReplaceService.TASK_NAME) : "";
        // 2. 同一转正生成统一换码批次号，处理所有在池临时调出、正式调入和互斥配套调出
        String conversionBatchNo = "FUND" + UUID.randomUUID().toString().replace("-", "");
        for (TempFundCodeDto.PoolStatusReference pool : tempActive) {
            // 将单条在池临时记录转为正式基金在池状态并继承附件
            convertPoolStatus(pool, bo, operatorId, operatorName, now, conversionBatchNo, taskLabel,
                    formalActiveMap.containsKey(pool.getTargetPoolId()));
        }
        for (TempFundCodeDto.PoolStatusReference mutexPool : activeMutexOut) {
            // 执行转正触发的在池互斥配套调出
            executeActiveMutexOut(mutexPool, bo, operatorId, operatorName, now, conversionBatchNo, taskLabel);
        }

        // 3. 替换在途申请的基金信息并记录替换明细，同时补充在途互斥配套调出
        if (!pending.isEmpty()) {
            List<Long> ids = pending.stream().map(FundAdjustLogBo::getId).collect(Collectors.toList());
            if (tempFundCodeMapper.editPendingFundReference(bo, ids) != ids.size()) {
                throw new BizException("基金在途记录已变化，fundCode=" + bo.getTempFundCode());
            }
            // 同步更新在途日志关联的基金信息快照（批量及 Excel 调库可能无快照记录，按实际命中条数更新）
            tempFundCodeMapper.editPendingFundSnapshotReference(bo, ids);
            for (Long id : ids) {
                // 记录每条已替换的在途调库日志明细
                saveReplacement(bo, "ip_adjust_log_fund", id, operatorId, now);
            }
            for (FundAdjustLogBo mutexPending : pendingMutexOut) {
                if (fundPoolAdjustMapper.addAdjustLog(mutexPending) != 1 || mutexPending.getId() == null) {
                    throw new BizException("基金转正在途互斥配套调出日志写入失败，poolId=" + mutexPending.getTargetPoolId());
                }
                // 记录在途互斥配套调出日志的替换明细
                saveReplacement(bo, "ip_adjust_log_fund", mutexPending.getId(), operatorId, now);
            }
        }
    }

    /**
     * 加载全部投资池配置映射，供转正时校验池存在性、市场及池关系
     *
     * 执行顺序：
     * 1. 当投资池 Mapper 已注入时查询全量投资池并按主键建立映射
     *
     * @return 按投资池 ID 索引的配置映射
     */
    private Map<Long, InvestmentPoolBo> loadPoolMap() {
        Map<Long, InvestmentPoolBo> poolMap = new HashMap<>();
        if (investmentPoolMapper != null) {
            List<InvestmentPoolBo> list = investmentPoolMapper.queryPoolList();
            if (list != null) {
                for (InvestmentPoolBo pool : list) {
                    if (pool != null && pool.getId() != null) {
                        poolMap.put(pool.getId(), pool);
                    }
                }
            }
        }
        return poolMap;
    }

    /**
     * 校验临时基金转正后的在池状态、在途方向冲突、市场与池关系，并收集调入互斥配套调出
     *
     * 执行顺序：
     * 1. 检查临时代码在池无重复，正式基金新进入目标池时校验目标池存在与市场匹配
     * 2. 计算在池转换触发的调入互斥配套调出，并校验转正后在池集合的来源、限制和互斥池关系
     * 3. 检查每条在途申请批次与方向有效、无重复，且不与转正后池状态冲突，调入方向校验市场
     * 4. 按审批批次模拟在途调入和调出，补充调入互斥配套调出并校验池关系
     *
     * @param bo 转正登记及正式主档快照
     * @param tempActive 临时代码当前有效在池记录
     * @param pending 临时代码当前在途调库申请
     * @param formalActiveMap 正式基金当前有效在池映射
     * @param poolMap 全量投资池映射
     * @param relations 全部投资池关系配置
     * @param activeMutexOut 待执行的在池调入互斥配套调出输出列表
     * @param pendingMutexOut 待写入的在途调入互斥配套调出输出列表
     */
    private void validateConversionPlan(TempFundCodeBo bo,
                                        List<TempFundCodeDto.PoolStatusReference> tempActive,
                                        List<FundAdjustLogBo> pending,
                                        Map<Long, TempFundCodeDto.PoolStatusReference> formalActiveMap,
                                        Map<Long, InvestmentPoolBo> poolMap,
                                        List<PoolRelationBo> relations,
                                        List<TempFundCodeDto.PoolStatusReference> activeMutexOut,
                                        List<FundAdjustLogBo> pendingMutexOut) {
        boolean validatePoolMeta = !poolMap.isEmpty();
        Set<Long> formalExistingPools = new HashSet<>(formalActiveMap.keySet());
        Set<Long> afterConversion = new HashSet<>(formalExistingPools);
        Set<Long> tempPools = new HashSet<>();
        // 1. 校验当前在池无重复及新进入目标池的存在性与市场
        for (TempFundCodeDto.PoolStatusReference active : tempActive) {
            Long poolId = active.getTargetPoolId();
            if (!tempPools.add(poolId)) {
                throw new BizException("临时基金重复在池，投资池：" + active.getTargetPoolName());
            }
            afterConversion.add(poolId);
            if (validatePoolMeta) {
                // 校验目标池存在性及正式基金交易市场匹配性
                validateConversionPoolMarket(bo, poolMap.get(poolId), poolId, !formalExistingPools.contains(poolId));
            }
        }
        Set<Long> newActivePools = new HashSet<>(tempPools);
        newActivePools.removeAll(formalExistingPools);
        // 2. 处理正式基金新进入目标池触发的调入互斥配套调出及池关系校验
        Set<Long> activeMutexPoolIds = findInMutexOutPools(newActivePools, afterConversion, relations);
        Set<Long> activeSourceContext = new HashSet<>(afterConversion);
        for (Long poolId : activeMutexPoolIds) {
            if (tempPools.contains(poolId)) {
                // 格式化冲突投资池名称并阻断转正
                throw new BizException("临时基金同时在互斥目标池中，存在池关系冲突，投资池：" + resolvePoolLabel(poolMap, poolId));
            }
            if (validatePoolMeta && poolMap.get(poolId) == null) {
                throw new BizException("配套互斥目标投资池不存在，poolId=" + poolId);
            }
            TempFundCodeDto.PoolStatusReference formalStatus = formalActiveMap.get(poolId);
            if (formalStatus != null) {
                activeMutexOut.add(formalStatus);
            }
        }
        afterConversion.removeAll(activeMutexPoolIds);
        for (Long poolId : tempPools) {
            if (!formalExistingPools.contains(poolId)) {
                // 校验转正后新调入池的来源池、调入限制和调入互斥关系
                validateConversionRelations(poolId, true, afterConversion, activeSourceContext, relations, poolMap);
            }
        }
        for (Long poolId : activeMutexPoolIds) {
            // 校验互斥配套调出池的调出限制和调出互斥关系
            validateConversionRelations(poolId, false, afterConversion, afterConversion, relations, poolMap);
        }
        // 3. 校验在途申请批次、方向、去重以及与转正后池状态的冲突
        Map<String, Set<Long>> pendingIn = new LinkedHashMap<>();
        Map<String, Set<Long>> pendingOut = new LinkedHashMap<>();
        Set<String> pendingKeys = new HashSet<>();
        for (FundAdjustLogBo log : pending) {
            if (log.getAdjustBatchNo() == null || log.getAdjustBatchNo().trim().isEmpty()) {
                throw new BizException("在途申请缺少审批批次，logId=" + log.getId());
            }
            Long poolId = log.getTargetPoolId();
            boolean inbound = AdjustMode.IN.getCode().equals(log.getAdjustMode());
            if (!inbound && !AdjustMode.OUT.getCode().equals(log.getAdjustMode())) {
                throw new BizException("在途申请调整方向不合法，logId=" + log.getId());
            }
            if (!pendingKeys.add(poolId + "_" + log.getAdjustMode())
                    || inbound == afterConversion.contains(poolId)) {
                throw new BizException("临时代码的流程中申请与转正后的基金池状态冲突，投资池：" + log.getTargetPoolName());
            }
            if (validatePoolMeta) {
                // 校验在途目标池存在性及正式基金交易市场匹配性
                validateConversionPoolMarket(bo, poolMap.get(poolId), poolId, inbound);
            }
            (inbound ? pendingIn : pendingOut)
                    .computeIfAbsent(log.getAdjustBatchNo(), key -> new HashSet<>()).add(poolId);
        }
        // 4. 逐批校验在途池关系，并在需要时补充调入互斥配套调出记录
        Set<String> batches = new LinkedHashSet<>(pendingIn.keySet());
        batches.addAll(pendingOut.keySet());
        for (String batch : batches) {
            Set<Long> finalPools = new HashSet<>(afterConversion);
            Set<Long> inPools = pendingIn.getOrDefault(batch, Collections.emptySet());
            Set<Long> outPools = new HashSet<>(pendingOut.getOrDefault(batch, Collections.emptySet()));
            // 查找本批在途调入池触发的互斥配套调出目标池
            for (Long poolId : findInMutexOutPools(inPools, afterConversion, relations)) {
                if (outPools.add(poolId)) {
                    if (pendingKeys.contains(poolId + "_" + AdjustMode.OUT.getCode())) {
                        // 格式化冲突互斥池名称并阻断转正
                        throw new BizException("互斥池已有其他批次的流程中调出申请，投资池：" + resolvePoolLabel(poolMap, poolId));
                    }
                    InvestmentPoolBo mutexPool = poolMap.get(poolId);
                    if (validatePoolMeta && mutexPool == null) {
                        throw new BizException("配套互斥目标投资池不存在，poolId=" + poolId);
                    }
                    for (FundAdjustLogBo original : pending) {
                        // 匹配触发该互斥调出的同批次在途调入日志
                        if (batch.equals(original.getAdjustBatchNo())
                                && inPools.contains(original.getTargetPoolId())
                                && AdjustMode.IN.getCode().equals(original.getAdjustMode())
                                && hasInMutexRelation(original.getTargetPoolId(), poolId, relations)) {
                            FundAdjustLogBo out = new FundAdjustLogBo();
                            BeanUtils.copyProperties(original, out);
                            out.setId(null);
                            out.setAuditTime(null);
                            out.setEntryTime(null);
                            out.setFundCode(bo.getFundCode());
                            out.setFundName(bo.getFundName());
                            out.setFundShortName(bo.getFundShortName());
                            out.setSecurityType(bo.getSecurityType());
                            out.setTargetPoolId(poolId);
                            out.setTargetPoolName(mutexPool == null ? String.valueOf(poolId) : mutexPool.getPoolName());
                            out.setPoolType(mutexPool == null ? original.getPoolType() : mutexPool.getPoolType());
                            out.setAdjustMode(AdjustMode.OUT.getCode());
                            out.setAdjustType(MUTEX_OUT_TYPE);
                            // 解析原调入池展示名称用于拼接原因
                            String sourcePoolLabel = resolvePoolLabel(poolMap, original.getTargetPoolId());
                            // 解析互斥配套调出池展示名称用于拼接原因
                            String mutexPoolLabel = resolvePoolLabel(poolMap, poolId);
                            out.setAdjustReason(ScheduledAdjustLogHelper.appendDetails(original.getAdjustReason(),
                                    "调入池：" + sourcePoolLabel,
                                    "互斥配套调出池：" + mutexPoolLabel));
                            pendingMutexOut.add(out);
                            pendingKeys.add(poolId + "_" + AdjustMode.OUT.getCode());
                            break;
                        }
                    }
                }
            }
            finalPools.addAll(inPools);
            Set<Long> sourceContext = new HashSet<>(finalPools);
            finalPools.removeAll(outPools);
            for (Long poolId : inPools) {
                // 校验在途调入池的来源池、调入限制和调入互斥关系
                validateConversionRelations(poolId, true, finalPools, sourceContext, relations, poolMap);
            }
            for (Long poolId : outPools) {
                // 校验在途调出池的调出限制和调出互斥关系
                validateConversionRelations(poolId, false, finalPools, sourceContext, relations, poolMap);
            }
        }
    }

    /**
     * 校验转换涉及的目标投资池存在且正式基金市场满足该池要求
     *
     * 执行顺序：
     * 1. 目标投资池不存在时阻断转换
     * 2. 需要校验入池市场时检查正式基金市场编码是否符合池市场配置
     *
     * @param bo 转正登记及正式主档快照
     * @param pool 目标投资池配置
     * @param poolId 目标投资池 ID
     * @param checkMarket 是否校验入池市场
     */
    private void validateConversionPoolMarket(TempFundCodeBo bo, InvestmentPoolBo pool, Long poolId, boolean checkMarket) {
        if (pool == null) {
            throw new BizException("目标投资池不存在，poolId=" + poolId);
        }
        if (checkMarket && !MarketCodeMatchUtil.matchesPoolMarkets(pool.getMarketCodes(), bo.getMarketCode())) {
            throw new BizException("正式基金市场不符合投资池市场限制，基金代码：" + bo.getFundCode()
                    + "，市场：" + bo.getMarketCode() + "，投资池：" + pool.getPoolName());
        }
    }

    /**
     * 校验转换后池集合是否满足来源池、限制池和互斥池配置
     *
     * 执行顺序：
     * 1. 调入方向按 OR 语义校验来源池，并校验调入限制池与双向调入互斥池
     * 2. 调出方向校验调出限制池与调出互斥池
     *
     * @param poolId 当前检查的目标投资池 ID
     * @param inbound 是否为调入方向
     * @param finalPools 本次操作完成后的在池集合
     * @param sourceContext 包含拟入池及原在池的来源池检查集合
     * @param relations 全部投资池关系配置
     * @param poolMap 投资池配置映射
     */
    private void validateConversionRelations(Long poolId, boolean inbound, Set<Long> finalPools,
                                             Set<Long> sourceContext, List<PoolRelationBo> relations,
                                             Map<Long, InvestmentPoolBo> poolMap) {
        List<Long> sourcePools = new ArrayList<>();
        for (PoolRelationBo relation : relations) {
            if (!poolId.equals(relation.getPoolId())) {
                continue;
            }
            if (inbound) {
                if (RelationType.SOURCE.getCode().equals(relation.getRelationType())) {
                    sourcePools.add(relation.getRelationPoolId());
                } else if (RelationType.IN_RESTRICT.getCode().equals(relation.getRelationType())
                        && finalPools.contains(relation.getRelationPoolId())) {
                    // 解析目标池名称用于异常提示
                    String poolLabel = resolvePoolLabel(poolMap, poolId);
                    // 解析调入限制池名称用于异常提示
                    String relationLabel = resolvePoolLabel(poolMap, relation.getRelationPoolId());
                    throw new BizException("正式基金命中调入限制池，投资池：" + poolLabel + "，限制池：" + relationLabel);
                } else if (RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())
                        && finalPools.contains(relation.getRelationPoolId())) {
                    // 解析目标池名称用于异常提示
                    String poolLabel = resolvePoolLabel(poolMap, poolId);
                    // 解析调入互斥池名称用于异常提示
                    String relationLabel = resolvePoolLabel(poolMap, relation.getRelationPoolId());
                    throw new BizException("正式基金命中调入互斥池，投资池：" + poolLabel + "，互斥池：" + relationLabel);
                }
            } else {
                if (RelationType.OUT_RESTRICT.getCode().equals(relation.getRelationType())
                        && finalPools.contains(relation.getRelationPoolId())) {
                    // 解析目标池名称用于异常提示
                    String poolLabel = resolvePoolLabel(poolMap, poolId);
                    // 解析调出限制池名称用于异常提示
                    String relationLabel = resolvePoolLabel(poolMap, relation.getRelationPoolId());
                    throw new BizException("正式基金命中调出限制池，投资池：" + poolLabel + "，限制池：" + relationLabel);
                } else if (RelationType.OUT_MUTEX.getCode().equals(relation.getRelationType())
                        && finalPools.contains(relation.getRelationPoolId())) {
                    // 解析目标池名称用于异常提示
                    String poolLabel = resolvePoolLabel(poolMap, poolId);
                    // 解析调出互斥池名称用于异常提示
                    String relationLabel = resolvePoolLabel(poolMap, relation.getRelationPoolId());
                    throw new BizException("正式基金命中调出互斥池，投资池：" + poolLabel + "，互斥池：" + relationLabel);
                }
            }
        }
        if (inbound && !sourcePools.isEmpty() && sourcePools.stream().noneMatch(sourceContext::contains)) {
            // 解析不满足来源池要求的目标池名称并阻断转正
            throw new BizException("正式基金不在任一来源池中，无法转入投资池：" + resolvePoolLabel(poolMap, poolId));
        }
    }

    /**
     * 查找拟调入池主动配置的且当前已在池的调入互斥池集合
     *
     * 执行顺序：
     * 1. 遍历池关系，收集调入池配置了 IN_MUTEX 且关联池在当前池集合中的池 ID
     *
     * @param inboundPools 拟调入的投资池集合
     * @param currentPools 当前在池集合
     * @param relations 全部投资池关系
     * @return 需要配套调出的互斥池 ID 集合
     */
    private Set<Long> findInMutexOutPools(Set<Long> inboundPools, Set<Long> currentPools,
                                          List<PoolRelationBo> relations) {
        Set<Long> result = new LinkedHashSet<>();
        for (PoolRelationBo relation : relations) {
            if (inboundPools.contains(relation.getPoolId())
                    && currentPools.contains(relation.getRelationPoolId())
                    && RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())) {
                result.add(relation.getRelationPoolId());
            }
        }
        return result;
    }

    /**
     * 判断调入池和互斥池之间是否存在调入互斥关系
     *
     * 执行顺序：
     * 1. 检查是否存在 poolId 为调入池且 relationPoolId 为互斥池的 IN_MUTEX 关系
     *
     * @param inboundPool 调入池 ID
     * @param outboundPool 互斥调出池 ID
     * @param relations 全部投资池关系
     * @return true=存在调入互斥关系，false=不存在调入互斥关系
     */
    private boolean hasInMutexRelation(Long inboundPool, Long outboundPool, List<PoolRelationBo> relations) {
        for (PoolRelationBo relation : relations) {
            if (inboundPool.equals(relation.getPoolId()) && outboundPool.equals(relation.getRelationPoolId())
                    && RelationType.IN_MUTEX.getCode().equals(relation.getRelationType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 获取投资池名称，配置缺失时回退为池 ID
     *
     * 执行顺序：
     * 1. 优先返回池名称，无记录时返回池 ID 字符串
     *
     * @param poolMap 投资池配置映射
     * @param poolId 投资池 ID
     * @return 池名称或池 ID
     */
    private String resolvePoolLabel(Map<Long, InvestmentPoolBo> poolMap, Long poolId) {
        InvestmentPoolBo pool = poolMap.get(poolId);
        return pool != null && pool.getPoolName() != null ? pool.getPoolName() : String.valueOf(poolId);
    }

    /**
     * 对一条有效在池记录执行临时调出和必要的正式调入（对齐债券换码日志口径）
     *
     * 执行顺序：
     * 1. 核对原在池记录是否有完整的入池日志引用和基金调库参数
     * 2. 使用共享换码批次号写入系统临时代码调出日志并清空流程字段
     * 3. 软删除原在池记录并记录替换明细
     * 4. 检查正式基金是否已在同一池中，已在池时结束
     * 5. 使用共享换码批次号写入系统正式调入日志和在池状态，记录新日志替换明细并复制原入池附件
     *
     * @param pool 原在池业务记录和原入池日志 ID
     * @param bo 转正前后基金信息
     * @param operatorId 转正操作人
     * @param now 转正时间
     * @param conversionBatchNo 本次转正共享的调库批次号
     * @param taskLabel 定时任务名称前缀，人工转正时为空串
     * @param formalAlreadyInPool 正式基金是否已在同一投资池
     */
    private void convertPoolStatus(TempFundCodeDto.PoolStatusReference pool, TempFundCodeBo bo,
                                   String operatorId, String operatorName, Date now, String conversionBatchNo,
                                   String taskLabel, boolean formalAlreadyInPool) {
        // 1. 核对原记录是否具备生成出入池日志所需的信息
        if (pool.getPoolStatusId() == null || pool.getSourceAdjustLogId() == null
                || pool.getFundScore() == null || !FundInvestmentType.isValid(pool.getFundInvestmentType())
                || pool.getNeedRiskLeaderApproval() == null
                || (pool.getNeedRiskLeaderApproval() != 0 && pool.getNeedRiskLeaderApproval() != 1)) {
            throw new BizException("原基金在池业务数据不完整，poolStatusId=" + pool.getPoolStatusId());
        }
        // 2. 写入临时代码调出日志（共用换码批次号，人工记当前登录人、定时任务记系统，清空流程字段）
        FundAdjustLogBo out = buildDirectLog(pool, now, conversionBatchNo, operatorId, operatorName);
        out.setAdjustType(TEMP_OUT_TYPE);
        out.setAdjustMode(AdjustMode.OUT.getCode());
        out.setAdjustReason(taskLabel + ScheduledAdjustLogHelper.appendDetails("基金临时代码调出",
                "临时代码：" + bo.getTempFundCode(), "正式代码：" + bo.getFundCode()));
        if (fundPoolAdjustMapper.addAdjustLog(out) != 1 || out.getId() == null) {
            throw new BizException("基金临时代码调出日志写入失败，poolStatusId=" + pool.getPoolStatusId());
        }
        if (tempFundCodeMapper.deleteTempPoolStatusById(pool.getPoolStatusId(), now) != 1) {
            throw new BizException("原基金在池状态已变化，poolStatusId=" + pool.getPoolStatusId());
        }
        // 3. 记录已软删除的在池记录 ID，便于追溯本次替换
        saveReplacement(bo, "ip_pool_status_fund", pool.getPoolStatusId(), operatorId, now);
        // 4. 正式基金已在同一池时结束，避免重复入池
        if (formalAlreadyInPool || tempFundCodeMapper.queryFormalPoolStatusCount(bo.getFundCode(), pool.getTargetPoolId()) > 0) {
            return;
        }
        // 5. 正式入池共用换码批次号，人工记当前登录人、定时任务记系统，清空流程字段并追加换码明细
        FundAdjustLogBo in = buildDirectLog(pool, now, conversionBatchNo, operatorId, operatorName);
        in.setFundCode(bo.getFundCode());
        in.setFundName(bo.getFundName());
        in.setFundShortName(bo.getFundShortName());
        in.setSecurityType(bo.getSecurityType());
        in.setAdjustMode(AdjustMode.IN.getCode());
        String baseReason = pool.getAdjustReason() == null || pool.getAdjustReason().trim().isEmpty()
                ? REASON_FORMAL_IN : pool.getAdjustReason().trim();
        in.setAdjustReason(taskLabel + ScheduledAdjustLogHelper.appendDetails(baseReason,
                "临时代码：" + bo.getTempFundCode(), "正式代码：" + bo.getFundCode()));
        if (fundPoolAdjustMapper.addAdjustLog(in) != 1 || in.getId() == null) {
            throw new BizException("正式基金调入日志写入失败，poolStatusId=" + pool.getPoolStatusId());
        }
        if (fundPoolAdjustMapper.addFundPoolStatus(in) != 1) {
            throw new BizException("正式基金入池状态写入失败，poolStatusId=" + pool.getPoolStatusId());
        }
        // 记录新生成的正式入池日志 ID 映射，便于追溯
        saveReplacement(bo, "ip_adjust_log_fund", in.getId(), operatorId, now);
        // 6. 继承原入池日志的附件关联和分类，复用原物理文件
        sysAttachmentService.copyFundAdjustAttachments(pool.getSourceAdjustLogId(), in.getId(), operatorId);
    }

    /**
     * 对正式基金原在池的调入互斥池执行系统即时配套调出
     *
     * 执行顺序：
     * 1. 写入系统互斥调整调出日志（共用换码批次号并清空流程字段）
     * 2. 软删除该互斥池的正式基金在池状态并记录替换明细
     *
     * @param mutexPool 正式基金当前在互斥池的状态记录
     * @param bo 转正前后基金信息
     * @param operatorId 转正操作人
     * @param now 转正时间
     * @param conversionBatchNo 本次转正共享的调库批次号
     * @param taskLabel 定时任务名称前缀，人工转正时为空串
     */
    private void executeActiveMutexOut(TempFundCodeDto.PoolStatusReference mutexPool, TempFundCodeBo bo,
                                       String operatorId, String operatorName, Date now, String conversionBatchNo,
                                       String taskLabel) {
        // 1. 构造已通过直通日志（人工记当前登录人、定时任务记系统）并写入互斥配套调出原因
        FundAdjustLogBo out = buildDirectLog(mutexPool, now, conversionBatchNo, operatorId, operatorName);
        out.setAdjustType(MUTEX_OUT_TYPE);
        out.setAdjustMode(AdjustMode.OUT.getCode());
        out.setAdjustReason(taskLabel + ScheduledAdjustLogHelper.appendDetails("基金临时代码转正互斥配套调出",
                "临时代码：" + bo.getTempFundCode(), "正式代码：" + bo.getFundCode(),
                "互斥配套调出池：" + mutexPool.getTargetPoolName()));
        if (fundPoolAdjustMapper.addAdjustLog(out) != 1 || out.getId() == null) {
            throw new BizException("基金互斥配套调出日志写入失败，poolStatusId=" + mutexPool.getPoolStatusId());
        }
        // 2. 软删除原互斥池有效在池记录
        if (tempFundCodeMapper.deleteTempPoolStatusById(mutexPool.getPoolStatusId(), now) != 1) {
            throw new BizException("互斥池在池状态已变化，poolStatusId=" + mutexPool.getPoolStatusId());
        }
        // 3. 记录本次互斥池状态替换明细
        saveReplacement(bo, "ip_pool_status_fund", mutexPool.getPoolStatusId(), operatorId, now);
    }

    /**
     * 构造系统已通过直通日志，统一调整人为系统、清空流程字段并共用本次换码批次号
     *
     * 执行顺序：
     * 1. 复制原业务参数并清除原主键及审批流程字段
     * 2. 统一设置调整人为系统、共用换码批次号、已通过状态和提交时间后返回
     *
     * @param pool 原在池业务信息
     * @param now 转正时间
     * @param conversionBatchNo 本次转正共享的调库批次号
     * @return 尚未插入的新基金日志
     */
    private FundAdjustLogBo buildDirectLog(TempFundCodeDto.PoolStatusReference pool, Date now,
                                           String conversionBatchNo, String adjusterId, String adjusterName) {
        FundAdjustLogBo log = new FundAdjustLogBo();
        BeanUtils.copyProperties(pool, log);
        log.setId(null);
        log.setAdjustBatchNo(conversionBatchNo);
        log.setAdjusterId(adjusterId);
        log.setAdjusterName(adjusterName);
        log.setFlowId(null);
        log.setFlowKey(null);
        log.setFlowType(null);
        log.setAuditStatus(AuditStatus.APPROVED.getCode());
        log.setSubmitTime(now);
        log.setAuditTime(now);
        log.setEntryTime(now);
        return log;
    }

    /**
     * 追加一条成功替换的具体业务记录
     *
     * 执行顺序：
     * 1. 从登记复制替换前后信息，记录业务表、原记录、操作人和时间
     * 2. 写入成功替换明细并校验影响行数
     *
     * @param bo 登记和正式信息快照
     * @param table 被替换的基金业务表
     * @param recordId 原业务主键
     * @param operatorId 转正操作人
     * @param now 转正时间
     */
    private void saveReplacement(TempFundCodeBo bo, String table, Long recordId, String operatorId, Date now) {
        TempFundCodeUpdateLogBo log = new TempFundCodeUpdateLogBo();
        BeanUtils.copyProperties(bo, log);
        log.setId(null);
        log.setTempCodeId(bo.getId());
        log.setReplaceTableName(table);
        log.setReplaceRecordId(recordId);
        log.setReplaceStatus("success");
        log.setReplaceTime(now);
        log.setOperatorId(operatorId);
        log.setCrteTime(now);
        log.setUpdtTime(now);
        if (tempFundCodeMapper.addTempFundCodeUpdateLog(log) != 1) {
            throw new BizException("基金替换明细写入失败，table=" + table + "，recordId=" + recordId);
        }
    }
}
