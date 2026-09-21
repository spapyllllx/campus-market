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
 * 收藏实体 —— 表 favorite。
 *
 * <p>防重复收藏有两道防线：数据库唯一键 {@code uk_favorite_user_product}；
 * 服务层先查一次、并捕获唯一键冲突（并发双击）后按"已收藏"处理。
 * 取消收藏 = 物理删除本行，因此本表不设 {@code deleted} 字段（逻辑删除会让唯一键失效）。
 *
 * <p><b>为什么本实体不继承 {@link BaseEntity}（P6 修正的 P1 隐患，与 P4 的 ProductImage 同源）：</b>
 * favorite 是「关联流水表」，按 P1 定稿的建表规范<b>只有 create_time、没有 update_time</b>
 * （见 {@code database/schema.sql} 第 5 节）。而 BaseEntity 声明了 {@code updateTime}
 * 且标注 {@code FieldFill.INSERT_UPDATE}，{@code MyMetaObjectHandler.insertFill} 会给它填上值，
 * 于是 MyBatis-Plus 把它拼进 INSERT →
 * {@code java.sql.SQLSyntaxErrorException: Unknown column 'update_time' in 'field list'}。
 *
 * <p>P6 首次启用收藏功能时 P6 集成测试实测复现（复现与修复记录见 {@code docs/项目纪要.md} 的 P6 段落）：
 * <pre>
 * INSERT INTO favorite ( user_id, product_id, create_time, update_time ) VALUES ( ?, ?, ?, ? )
 * ### Error updating database. Cause: java.sql.SQLSyntaxErrorException: Unknown column 'update_time' in 'field list'
 * </pre>
 *
 * <p>修法与 P4 保持一致：让实体<b>按表结构精确映射</b>（自带主键与 createTime），
 * 而不是给表加一列 —— 这样才符合 P6「零 DDL」的约束。
 * <b>凡"只有 create_time"的关联流水表（favorite / product_image / message…），实体都不要继承 BaseEntity。</b>
 */
@Data
@TableName("favorite")
public class Favorite implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 收藏人ID */
    private Long userId;

    /** 被收藏的商品ID */
    private Long productId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
