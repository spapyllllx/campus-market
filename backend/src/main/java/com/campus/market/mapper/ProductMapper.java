package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.Product;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 商品 Mapper —— 表 product。
 *
 * <p>继承 BaseMapper 即获得单表 CRUD（insert / selectById / updateById / deleteById /
 * selectList / selectPage 等），无需任何 XML。逻辑删除字段会自动拼接到 WHERE 条件中。
 *
 * <p>复杂查询（关键词搜索、多条件筛选、后台统计）后续在 resources/mapper/ProductMapper.xml
 * 中手写 SQL，或直接用 QueryWrapper / LambdaQueryWrapper 组装。
 */
public interface ProductMapper extends BaseMapper<Product> {

    /**
     * 统计引用某分类的商品数（<b>包含已逻辑删除</b>的商品）。
     *
     * <p>分类删除保护（P3）：只要有任何商品（哪怕已被用户删除）挂着这个分类，
     * 分类就不允许删除 —— 历史商品要保留完整分类信息用于追溯（总指令第四十三条），
     * 想让分类从选择器消失应使用「停用」而不是「删除」。
     * 因此计数必须绕过 MyBatis-Plus 的逻辑删除过滤，与保护语义同一口径。
     */
    @Select("SELECT COUNT(*) FROM product WHERE category_id = #{categoryId}")
    Long countByCategoryIdIncludingDeleted(@Param("categoryId") Long categoryId);
}
