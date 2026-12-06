package com.znty.rrs.mapper;

import com.znty.rrs.entity.bo.MySecurityPoolBo;
import com.znty.rrs.entity.common.SecurityTypeOptionDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryDto;
import com.znty.rrs.entity.fundpoolquery.FundPoolQueryReq;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 基金池查询与个人自选数据访问接口
 */
@Mapper
public interface FundPoolQueryMapper {

    /**
     * 分页查询已生效基金池状态
     *
     * @param req 基金池筛选条件
     * @return 基金池记录列表
     */
    List<FundPoolQueryDto> queryFundPoolPage(FundPoolQueryReq req);

    /**
     * 查询已生效基金池中出现的基金类型选项
     *
     * @return 基金类型选项列表
     */
    List<SecurityTypeOptionDto> queryFundTypeList();

    /**
     * 锁定基金基础主行并读取收藏所需的品种与市场编码
     *
     * @param fundCode 基金代码
     * @return 含基金代码、品种和市场的自选对象，不存在时为 null
     */
    MySecurityPoolBo queryFundForFavorite(@Param("fundCode") String fundCode);

    /**
     * 查询当前用户已收藏的有效基金代码列表
     *
     * @param userId 当前用户 ID
     * @return 已收藏的基金代码列表
     */
    List<String> queryFavoritedCodeList(@Param("userId") String userId);

    /**
     * 停用当前用户的指定基金自选记录
     *
     * @param userId 当前用户 ID
     * @param fundCode 基金代码
     * @param securityType 基金产品类型
     * @param market 市场编码
     * @return 受影响的行数
     */
    int deleteFundFromMyPool(@Param("userId") String userId, @Param("fundCode") String fundCode,
                             @Param("securityType") String securityType, @Param("market") String market);
}
