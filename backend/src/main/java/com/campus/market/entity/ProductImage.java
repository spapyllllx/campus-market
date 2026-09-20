package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 商品图片实体 —— 表 product_image。
 *
 * <p>与 product.cover_image 的关系：cover_image 是列表页用的主图（冗余，免联表），
 * 本表存相册图。图片随商品删除而删除（外键 ON DELETE CASCADE），不做逻辑删除。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product_image")
public class ProductImage extends BaseEntity {

    private Long productId;

    private String imageUrl;

    /** 排序值，小的在前 */
    private Integer sortOrder;
}
