package com.campus.market.dto;

import com.campus.market.common.PageQuery;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.ProductType;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理员 - 商品管理列表查询入参（2026-11-19 新增板块，spapy 截图反馈）。
 *
 * <p>背景：此前后台只有「商品审核工作台」（待复核队列只收 MANUAL_REVIEW 商品），
 * 一个<b>已上架</b>的问题商品（如实测混进来的违禁求购帖）在后台没有任何入口能看到、能下架 ——
 * 本板块补的就是这个洞。全部条件可选，缺省 = 全部商品按发布时间倒序。
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class AdminProductQuery extends PageQuery {

    /** 标题模糊搜索 */
    private String keyword;

    /** 按状态过滤（枚举原值，非法值由 @PathVariable 风格的绑定层 400） */
    private ProductStatus status;

    /** 按类型过滤：SALE-出售 / WANT-求购 */
    private ProductType type;

    /** 按发布者过滤（从用户管理页点进来的场景） */
    private Long userId;
}
