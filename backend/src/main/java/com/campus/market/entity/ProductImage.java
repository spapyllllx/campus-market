package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 商品图片实体 —— 表 product_image。
 *
 * <p>与 product.cover_image 的关系：cover_image 是列表页用的主图（冗余，免联表），
 * 本表存相册图。图片随商品删除而删除（外键 ON DELETE CASCADE），不做逻辑删除。
 *
 * <p><b>为什么本实体不继承 {@link BaseEntity}（P4 修正的 P1 隐患）：</b>
 * product_image 是「关联流水表」，按 P1 定稿的建表规范<b>只有 create_time、没有 update_time</b>
 * （见 database/schema.sql 第 4 节）。而 BaseEntity 声明了 {@code updateTime} 字段，
 * MyBatis-Plus 会把它拼进 INSERT 语句 → 首次插入必然抛
 * {@code Unknown column 'update_time' in 'field list'}。
 * 该表在 P3 之前从未被写入过，所以这个缺陷一直没暴露；P4 首次启用相册功能时才触发。
 * 这里改成按表结构精确映射（自带主键与 createTime），比给表加一列更符合「数据库无结构变化」的约束。
 */
@Data
@TableName("product_image")
public class ProductImage implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long productId;

    /** 图片URL，形如 /api/uploads/products/20260921/xxxx.jpg */
    private String imageUrl;

    /** 排序值，小的在前 */
    private Integer sortOrder;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
