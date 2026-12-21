package com.campus.market.service;

import com.campus.market.common.PageResult;
import com.campus.market.dto.AdminProductOffShelfRequest;
import com.campus.market.dto.AdminProductQuery;
import com.campus.market.dto.AdminProductVO;

/**
 * 管理员 - 商品管理（2026-11-19 新增板块，spapy 截图反馈）。
 *
 * <p>解决的真实问题：一个**已上架**的问题商品（如实测混进平台的违禁求购帖）
 * 在后台没有任何入口能看到、能下架 —— 商品审核工作台的待复核队列只收 MANUAL_REVIEW 商品，
 * 审核通过后商品进入公开市场，后续处置就断了抓手。
 *
 * <p>职责边界：这里是**商品管理**（浏览全量商品 + 违规下架），不是**商品审核**
 * （AI 结论 + 人工复核，归 {@code AdminAuditService}）；两者互不替代。
 */
public interface AdminProductService {

    /** 全量商品列表（分页，支持关键词 / 状态 / 类型 / 发布者过滤） */
    PageResult<AdminProductVO> listProducts(AdminProductQuery query);

    /**
     * 管理员下架（ON_SALE → OFF_SHELF，同事务行锁）。
     *
     * @return 下架后的商品条目
     */
    AdminProductVO offShelf(Long productId, AdminProductOffShelfRequest request, Long adminId);
}
