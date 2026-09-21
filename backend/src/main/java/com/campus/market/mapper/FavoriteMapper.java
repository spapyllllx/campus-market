package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.Favorite;

/**
 * 收藏 Mapper —— 表 favorite。
 *
 * <p>继承 BaseMapper 即获得单表 CRUD（insert / selectById / updateById / deleteById /
 * selectList / selectPage 等），无需任何 XML。
 *
 * <p><b>注意本表没有逻辑删除</b>：{@code favorite} 不设 {@code deleted} 字段
 * （取消收藏 = 物理删除，否则唯一键 {@code uk_favorite_user_product} 会失效），
 * 因此 {@link Favorite} 实体上没有 {@code @TableLogic}，删出来的行是真没了。
 *
 * <p>复杂查询（后台统计等）后续在 resources/mapper/FavoriteMapper.xml 中手写 SQL，
 * 或直接用 QueryWrapper / LambdaQueryWrapper 组装。
 */
public interface FavoriteMapper extends BaseMapper<Favorite> {
}
