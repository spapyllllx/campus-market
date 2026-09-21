package com.campus.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.market.entity.Category;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 商品分类 Mapper —— 表 category。
 *
 * <p>继承 BaseMapper 即获得单表 CRUD（insert / selectById / updateById / deleteById /
 * selectList / selectPage 等），无需任何 XML。逻辑删除字段会自动拼接到 WHERE 条件中。
 *
 * <p>复杂查询（关键词搜索、多条件筛选、后台统计）后续在 resources/mapper/CategoryMapper.xml
 * 中手写 SQL，或直接用 QueryWrapper / LambdaQueryWrapper 组装。
 */
public interface CategoryMapper extends BaseMapper<Category> {

    /**
     * 按 code 查分类（<b>包含已逻辑删除</b>的记录）。
     *
     * <p>为什么不能直接用 BaseMapper 的 selectById/selectOne：{@code deleted=1} 的分类在 DB 的
     * {@code uk_category_code} 唯一索引里仍然占用着 code（deleted 不在唯一索引列里）。
     * 若只查"未删除"，新建一个与历史已删分类相同 code 的分类会绕过服务层校验，
     * 最终撞 DB 唯一索引变成 HTTP 500。服务层校验必须与数据库约束同一口径。
     */
    @Select("SELECT * FROM category WHERE code = #{code} LIMIT 1")
    Category selectByCodeIncludingDeleted(@Param("code") String code);
}
