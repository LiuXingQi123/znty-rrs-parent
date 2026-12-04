package com.znty.rrs.mapper;

import com.znty.rrs.entity.mymatters.BusinessDomainDto;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/**
 * 查询用户与角色对应的页面业务入口
 */
@Mapper
public interface BusinessPermissionMapper {
    /**
     * 查询固定用户及其启用的直属角色可显示的业务入口
     *
     * @param userId 用户 ID
     * @return 符合条件的可访问的业务入口列表
     */
    List<BusinessDomainDto> queryBusinessDomainList(@Param("userId") Long userId);

    /**
     * 按用户所属角色查询其对应的业务领域
     *
     * @param userId 用户 ID
     * @return 业务领域编码：bond=债券、stock=股票、fund=基金、other=其他
     */
    String queryBusinessDomainByRole(@Param("userId") Long userId);

}
