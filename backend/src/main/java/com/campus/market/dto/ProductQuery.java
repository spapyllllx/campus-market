package com.campus.market.dto;

import com.campus.market.common.PageQuery;
import com.campus.market.enums.ProductSort;
import com.campus.market.enums.ProductStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 公开商品列表（商品广场 / 搜索结果）查询参数 —— P5 新增。
 *
 * <p>继承 {@link PageQuery} 即获得 {@code pageNum / pageSize} 与边界收敛
 * （pageNum &lt; 1 归 1、pageSize 省略归 10、超过 100 截断为 100）。
 *
 * <p><b>本对象所有字段都是"可选筛选条件"，没有一个能影响商品状态的可见性</b>：
 * 公开列表固定只查 {@code ON_SALE / TRADING}（由 {@code ProductStatus#isPubliclyVisible}
 * 收口在服务层），{@code status} 参数只能在这个集合内<b>进一步收窄</b>，
 * 传 {@code PENDING_REVIEW} 之类会被 400 拒绝。
 * 这样设计的理由：可见性是一条不可协商的业务规则（总指令第八、四十三条），
 * 不能因为前端传了个参数就漏出未审核商品（这正是任务书点名的风险）。
 *
 * <p>注意 {@code status} / {@code sort} 用枚举类型接收：Spring 的类型转换会把非法值
 * 变成 {@code MethodArgumentTypeMismatchException} → 400，不需要在服务层手写字符串解析。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ProductQuery extends PageQuery {

    /** 关键词：同时匹配商品名称与描述（模糊、忽略大小写的由 DB 排序规则决定） */
    private String keyword;

    /**
     * 分类筛选。
     *
     * <p>传一级分类时会<b>连带其子分类</b>一起查（本项目分类严格两级）——
     * 否则用户点开「图书教材」会看到空列表，因为商品实际挂在「教材」这类二级分类下。
     */
    private Long categoryId;

    /** 最低价（含），可空 */
    private BigDecimal minPrice;

    /** 最高价（含），可空 */
    private BigDecimal maxPrice;

    /** 状态筛选，只能取 ON_SALE / TRADING；不传=两者都要 */
    private ProductStatus status;

    /** 排序方式，不传默认最新发布 */
    private ProductSort sort = ProductSort.LATEST;
}
