package com.znty.rrs.service;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.write.metadata.WriteSheet;
import com.alibaba.excel.write.metadata.fill.FillWrapper;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.znty.rrs.common.PageResult;
import com.znty.rrs.common.util.StockQueryFilterHelper;
import com.znty.rrs.entity.bo.MySecurityPoolBo;
import com.znty.rrs.entity.common.SecurityTypeOptionDto;
import com.znty.rrs.entity.commonfile.CommonFileDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryExportDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryReq;
import com.znty.rrs.entity.fundpoolquery.MyFundPoolReq;
import com.znty.rrs.exception.BizException;
import com.znty.rrs.mapper.FundPoolQueryMapper;
import com.znty.rrs.mapper.MySecurityPoolMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 查询和导出已生效的基金池记录
 *
 * 提供按投资池和基金条件筛选的分页查询，并返回当前在池基金使用的基金类型选项
 * Excel 导出沿用列表筛选条件，使用投资池全路径区分同名子池
 */
@Service
public class FundPoolQueryService {

    /** 基金池查询数据访问组件 */
    @Resource
    private FundPoolQueryMapper fundPoolQueryMapper;

    /** 共用个人自选存储组件 */
    @Resource
    private MySecurityPoolMapper mySecurityPoolMapper;

    /** 投资池服务 */
    @Resource
    private InvestmentPoolService investmentPoolService;

    /**
     * 分页查询当前已生效的基金池状态
     *
     * 执行顺序：
     * 1. 若勾选仅查我的自选基金则校验当前用户 ID
     * 2. 按筛选条件分页查询当前有效的基金池记录
     * 3. 回填投资池全路径名称并返回本页记录和查询总条数
     *
     * @param req 基金池筛选及分页条件
     * @return 基金池分页记录
     */
    public PageResult<FundPoolQueryDto> queryFundPoolPage(FundPoolQueryReq req) {
        if (Boolean.TRUE.equals(req.getMyFunds())) {
            req.setCurrentUserId(StockQueryFilterHelper.requireUserId(req.getCurrentUserId()));
        }
        // 1. 按筛选条件分页查询当前有效的基金池记录
        PageHelper.startPage(req.getPageIndex(), req.getPageSize());

        List<FundPoolQueryDto> list = fundPoolQueryMapper.queryFundPoolPage(req);
        // 2. 回填投资池全路径名称
        fillPoolFullName(list);
        // 3. 返回本页记录和查询总条数
        PageInfo<FundPoolQueryDto> pageInfo = new PageInfo<>(list);
        return new PageResult<>(list, pageInfo.getTotal(), req.getPageIndex(), req.getPageSize());
    }

    /**
     * 按当前筛选条件生成基金池查询 Excel
     *
     * 执行顺序：
     * 1. 复用列表 SQL 全量查询命中记录
     * 2. 回填投资池完整路径，保证与页面展示一致
     * 3. 读取基金池查询导出模板
     *
     * @param req 与列表查询相同的筛选条件（可不传分页）
     * @return 可下载的 Excel 文件
     */
    public CommonFileDto exportFundPoolExcel(FundPoolQueryReq req) {
        if (Boolean.TRUE.equals(req.getMyFunds())) {
            req.setCurrentUserId(StockQueryFilterHelper.requireUserId(req.getCurrentUserId()));
        }
        // 1. 复用列表 SQL 全量查询命中记录
        List<FundPoolQueryDto> list = fundPoolQueryMapper.queryFundPoolPage(req);
        // 2. 回填投资池完整路径，保证与页面展示一致
        fillPoolFullName(list);
        // 3. 读取基金池查询导出模板
        try (InputStream template = FundPoolQueryService.class.getResourceAsStream(
                "/xlsx/fund_pool_query_export_template.xlsx");
             ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            if (template == null) {
                throw new BizException("基金池查询导出模板不存在");
            }
            ExcelWriter writer = EasyExcel.write(outputStream).withTemplate(template).build();
            try {
                WriteSheet sheet = EasyExcel.writerSheet(0).build();
                // 转换为导出行并填充基金池查询模板
                writer.fill(new FillWrapper("data", buildExportRows(list)), sheet);
            } finally {
                // 完成模板写入并释放写入器
                writer.finish();
            }
            byte[] bytes = outputStream.toByteArray();
            // 封装可下载的 Excel 文件
            CommonFileDto file = new CommonFileDto();
            file.setFileName("基金池查询_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".xlsx");
            file.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            file.setFileSize((long) bytes.length);
            file.setContentBase64(Base64.getEncoder().encodeToString(bytes));
            return file;
        } catch (Exception e) {
            throw new BizException("生成基金池查询 Excel 失败：" + e.toString());
        }
    }

    /**
     * 查询基金池中出现的基金类型选项
     *
     * 执行顺序：
     * 1. 查询调整历史中出现的基金类型选项
     *
     * @return 当前已生效基金池中出现的基金类型
     */
    public List<SecurityTypeOptionDto> queryFundTypeList() {
        return fundPoolQueryMapper.queryFundTypeList();
    }

    /**
     * 幂等添加基金收藏；锁定基金主行以防并发重复插入
     *
     * 执行顺序：
     * 1. 校验用户和基础数据，仅采用后端核实的基金品种及市场
     * 2. 已有同用户同代码收藏时核对品种与市场后幂等返回，否则写入新记录
     *
     * @param req 当前用户 ID 和要收藏的基金代码
     * @return 用户个人收藏记录
     */
    @Transactional(rollbackFor = Exception.class)
    public MySecurityPoolBo addFundToMyPool(MyFundPoolReq req) {
        // 1. 校验用户与基金基础数据并加锁，构造待收藏记录
        MySecurityPoolBo fund = requireFavoriteFund(req);
        // 2. 查询是否已收藏，已存在时核对品种与市场后幂等返回
        MySecurityPoolBo existing = mySecurityPoolMapper.queryByUserAndCode(req.getCurrentUserId(), req.getFundCode());
        if (existing != null) {
            if (!fund.getSecurityType().equals(existing.getSecurityType())
                    || !fund.getMarket().equals(existing.getMarket())) {
                throw new BizException("该代码已存在其他品种或市场的自选记录，请核实基础数据");
            }
            return existing;
        }
        fund.setUserId(req.getCurrentUserId());
        fund.setStatus("use");
        if (mySecurityPoolMapper.addSecurityToMyPool(fund) != 1 || fund.getId() == null) {
            throw new BizException("添加基金自选失败，请刷新后重试");
        }
        return fund;
    }

    /**
     * 幂等移除本人基金收藏，其他用户和其他品种不受影响
     *
     * 执行顺序：
     * 1. 在与添加相同的主行锁下核实基金归属并停用本人有效自选记录
     *
     * @param req 当前用户 ID 和要移除收藏的基金代码
     * @return 原个人收藏记录
     */
    @Transactional(rollbackFor = Exception.class)
    public MySecurityPoolBo deleteFundFromMyPool(MyFundPoolReq req) {
        // 1. 校验用户与基金基础数据并在主行锁下停用本人有效收藏
        MySecurityPoolBo fund = requireFavoriteFund(req);
        MySecurityPoolBo existing = mySecurityPoolMapper.queryByUserAndCode(req.getCurrentUserId(), req.getFundCode());
        fundPoolQueryMapper.deleteFundFromMyPool(
                req.getCurrentUserId(), req.getFundCode(), fund.getSecurityType(), fund.getMarket());
        return existing;
    }

    /**
     * 查询本人有效基金收藏代码列表
     *
     * 执行顺序：
     * 1. 校验当前用户 ID 后查询其有效基金收藏代码
     *
     * @param req 当前用户 ID
     * @return 本人有效基金收藏代码列表
     */
    public List<String> queryFavoritedCodeList(MyFundPoolReq req) {
        if (req == null) {
            throw new BizException("基金自选请求不能为空");
        }
        return fundPoolQueryMapper.queryFavoritedCodeList(StockQueryFilterHelper.requireUserId(req.getCurrentUserId()));
    }

    /**
     * 校验基金收藏参数并锁定真实基金基础记录
     *
     * 执行顺序：
     * 1. 校验当前用户 ID 和基金代码必填
     * 2. 加锁查询基金主档并核实基金品种和市场有效
     *
     * @param req 当前用户 ID 和基金代码
     * @return 含基金代码、品种和市场的个人收藏对象
     */
    private MySecurityPoolBo requireFavoriteFund(MyFundPoolReq req) {
        if (req == null) {
            throw new BizException("基金自选请求不能为空");
        }
        req.setCurrentUserId(StockQueryFilterHelper.requireUserId(req.getCurrentUserId()));
        if (req.getFundCode() == null || req.getFundCode().trim().isEmpty()) {
            throw new BizException("基金代码不能为空");
        }
        req.setFundCode(req.getFundCode().trim());
        MySecurityPoolBo fund = fundPoolQueryMapper.queryFundForFavorite(req.getFundCode());
        if (fund == null || fund.getSecurityType() == null || fund.getMarket() == null) {
            throw new BizException("基金不存在或基金品种、市场基础数据无效");
        }
        return fund;
    }

    /**
     * 转换页面展示字段为 Excel 行
     *
     * 执行顺序：
     * 1. 按列表顺序组装基金导出行
     *
     * @param list 页面展示数据
     * @return Excel 行数据
     */
    private List<FundPoolQueryExportDto> buildExportRows(List<FundPoolQueryDto> list) {
        List<FundPoolQueryExportDto> result = new ArrayList<>();
        // 按列表顺序组装基金导出行
        for (FundPoolQueryDto source : list) {
            FundPoolQueryExportDto target = new FundPoolQueryExportDto();
            target.setFundName(source.getFundName());
            target.setFundCode(source.getFundCode());
            target.setTargetPoolName(source.getTargetPoolName());
            target.setAdjusterName(source.getAdjusterName());
            // 格式化入池时间，保持与页面展示一致
            target.setEntryTime(formatDateTime(source.getEntryTime()));
            target.setSecurityTypeName(source.getSecurityTypeName());
            target.setFundManagerNames(source.getFundManagerNames());
            target.setFundAdministrator(source.getFundAdministrator());
            target.setFundCustodian(source.getFundCustodian());
            // 格式化成立日期，保持与页面展示一致
            target.setEstablishmentDate(formatDate(source.getEstablishmentDate()));
            target.setIssueTerm(source.getIssueTerm());
            target.setLatestNav(source.getLatestNav());
            target.setAccumulatedNav(source.getAccumulatedNav());
            target.setDailyTenThousandIncome(source.getDailyTenThousandIncome());
            target.setSevenDayAnnualizedYield(source.getSevenDayAnnualizedYield());
            target.setLatestScale(source.getLatestScale());
            target.setPreviousClosePrice(source.getPreviousClosePrice());
            target.setPremiumDiscountRate(source.getPremiumDiscountRate());
            result.add(target);
        }
        return result;
    }

    /**
     * 回填投资池全路径名称
     *
     * 执行顺序：
     * 1. 查询投资池全路径名称映射
     * 2. 用全路径名称替换列表中的投资池名称
     *
     * @param list 基金池记录列表
     */
    private void fillPoolFullName(List<FundPoolQueryDto> list) {
        if (list.isEmpty()) {
            return;
        }
        // 1. 查询投资池全路径名称映射
        Map<Long, String> poolFullNameMap = investmentPoolService.queryPoolFullNameMap();
        // 2. 用全路径名称替换列表中的投资池名称
        for (FundPoolQueryDto dto : list) {
            String fullName = poolFullNameMap.get(dto.getTargetPoolId());
            if (fullName != null) {
                dto.setTargetPoolName(fullName);
            }
        }
    }

    /**
     * 格式化入池时间
     *
     * 执行顺序：
     * 1. 缺少入池时间时返回空字符串，否则按 yyyy-MM-dd HH:mm:ss 格式化
     *
     * @param value 入池时间
     * @return 格式化后的日期时间；为空时返回空字符串
     */
    private String formatDateTime(Date value) {
        return value == null ? "" : new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(value);
    }

    /**
     * 格式化成立日期
     *
     * 执行顺序：
     * 1. 缺少成立日期时返回空字符串，否则按 yyyy-MM-dd 格式化
     *
     * @param value 成立日期
     * @return 格式化后的日期；为空时返回空字符串
     */
    private String formatDate(Date value) {
        return value == null ? "" : new SimpleDateFormat("yyyy-MM-dd").format(value);
    }
}
