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

    /**
     * 按主键<b>加行锁</b>读取商品（P11 新增，交易服务专用）。
     *
     * <p>为什么需要它：契约 §4.2 写明"同一商品同时只能有一笔进行中（active）交易"，
     * 而 MySQL 不支持部分唯一索引，所以这条约束只能由后端在发起交易时保证。
     * 如果只是"先 count 再 insert"，两个买家同时点「发起交易」会双双读到 0 笔 active
     * 然后各插一行 —— 竞态。
     *
     * <p>做法：把商品行 {@code SELECT ... FOR UPDATE} 锁住，同一商品的并发发起就被串行化，
     * 后到的那笔会看到前一笔已落库，从而被 409 拦下。
     *
     * <p>两个必须注意的点：
     * <ul>
     *   <li><b>必须在事务内调用</b>（{@code TradeServiceImpl} 的写方法都标了 {@code @Transactional}），
     *       否则 {@code FOR UPDATE} 加锁后立即释放，锁就没有意义；</li>
     *   <li>本方法是手写 SQL，<b>不会自动带上 MyBatis-Plus 的逻辑删除条件</b>，
     *       故显式写 {@code deleted = 0}（否则会锁到、读到一个已被删除的商品）。</li>
     * </ul>
     */
    @Select("SELECT * FROM product WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Product selectByIdForUpdate(@Param("id") Long id);
}
