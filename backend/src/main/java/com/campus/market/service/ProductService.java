package com.campus.market.service;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.dto.ProductSaveRequest;
import com.campus.market.dto.ProductVO;
import com.campus.market.enums.ProductStatus;

/**
 * 商品基础服务 —— P3 骨架。
 *
 * <p>P3 边界：只有「草稿态商品」的基础 CRUD（发布 / 我的商品 / 详情 / 编辑 / 删除）。
 * 公开市场搜索筛选在 P5，图片在 P4，审核状态流转在 P7/P8，交易约束在 P11。
 */
public interface ProductService {

    /**
     * 发布商品（创建）。
     *
     * <p>P3 行为：创建后一律落为 DRAFT 草稿 —— 不进入审核链路，也不会出现在公开市场。
     * 「草稿 → 提交审核 → PENDING_REVIEW」的流转由 P7 实装。
     */
    ProductVO create(ProductSaveRequest request);

    /** 我的商品列表（分页），可按状态筛选。按更新时间倒序 */
    PageResult<ProductVO> listMy(PageQuery pageQuery, ProductStatus status);

    /** 商品详情。P3 骨架规则：仅本人或管理员可见（公开可见性随 P5 公开市场一起实装） */
    ProductVO getDetail(Long id);

    /**
     * 编辑商品。仅本人（管理员走 requireOwner 天然放行）；
     * 交易中 / 已售出的商品不允许编辑（总指令第四十三条一致性要求）。
     */
    ProductVO update(Long id, ProductSaveRequest request);

    /**
     * 删除商品（逻辑删除）。仅本人；交易中 / 已售出的商品不允许删除。
     * 在售商品的「删除」等同下架清理，P7 会在此处补下架语义。
     */
    void delete(Long id);
}
