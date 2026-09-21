package com.campus.market.dto;

import com.campus.market.entity.ProductImage;
import lombok.Data;

/**
 * 商品相册图片视图 —— 表 product_image 的对外投影。
 *
 * <p>比实体多的价值在于：实体字段（productId）不必要地暴露给前端，
 * 且未来若给图片加"是否主图""宽度高度"等派生字段，改这里即可，不动实体与表。
 */
@Data
public class ProductImageVO {

    private Long id;

    private String url;

    /** 排序值，小的在前 */
    private Integer sortOrder;

    public static ProductImageVO from(ProductImage image) {
        ProductImageVO vo = new ProductImageVO();
        vo.setId(image.getId());
        vo.setUrl(image.getImageUrl());
        vo.setSortOrder(image.getSortOrder());
        return vo;
    }
}
