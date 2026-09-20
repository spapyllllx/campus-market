package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.campus.market.enums.CategoryStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 商品分类实体 —— 表 category。
 *
 * <p>两级结构：parentId = 0 表示一级分类。基础分类由 database/init_data.sql 初始化（44 条）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("category")
public class Category extends BaseEntity {

    private String name;

    /** 分类编码，英文，唯一；前端与程序按 code 取值，不按 id 硬编码 */
    private String code;

    /** 父分类ID，0 表示一级分类 */
    private Long parentId;

    private String icon;

    /** 排序值，小的在前 */
    private Integer sortOrder;

    private CategoryStatus status;

    @TableLogic
    private Integer deleted;
}
