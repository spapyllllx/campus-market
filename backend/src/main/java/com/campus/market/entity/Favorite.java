package com.campus.market.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 收藏实体 —— 表 favorite。
 *
 * <p>防重复收藏有两道防线：数据库唯一键 uk_favorite_user_product；
 * 后端新增前先查一次（否则直接抛 DuplicateKeyException，对用户不友好）。
 * 取消收藏 = 物理删除本行，因此本表不设 deleted 字段（逻辑删除会让唯一键失效）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("favorite")
public class Favorite extends BaseEntity {

    private Long userId;

    private Long productId;
}
