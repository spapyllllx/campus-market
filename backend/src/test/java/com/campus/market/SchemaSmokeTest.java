package com.campus.market;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.PageResult;
import com.campus.market.entity.Category;
import com.campus.market.entity.Product;
import com.campus.market.entity.User;
import com.campus.market.enums.CategoryStatus;
import com.campus.market.enums.ProductCondition;
import com.campus.market.enums.ProductStatus;
import com.campus.market.enums.TradeMethod;
import com.campus.market.enums.UserRole;
import com.campus.market.enums.UserStatus;
import com.campus.market.mapper.AgentAuditLogMapper;
import com.campus.market.mapper.CategoryMapper;
import com.campus.market.mapper.ConversationMapper;
import com.campus.market.mapper.FavoriteMapper;
import com.campus.market.mapper.MessageMapper;
import com.campus.market.mapper.ProductAuditMapper;
import com.campus.market.mapper.ProductImageMapper;
import com.campus.market.mapper.ProductMapper;
import com.campus.market.mapper.ReviewMapper;
import com.campus.market.mapper.TradeMapper;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P1 数据库与持久层冒烟测试。
 *
 * <p>覆盖四件事：
 * <ol>
 *   <li>12 张表都存在且 Mapper 能查（防止表名/字段名与实体对不上）；</li>
 *   <li>分页插件真的生效（LIMIT 被拼接、total 正确）；</li>
 *   <li>枚举按名称落库并能读回（防止存成序号、或与前端枚举不一致）；</li>
 *   <li>逻辑删除与 create_time/update_time 自动填充生效。</li>
 * </ol>
 *
 * <p>前提：MySQL 容器在 3308 运行，且已执行 database/schema.sql 与 init_data.sql。
 * 写操作的方法标注 @Transactional，跑完回滚，不留脏数据。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SchemaSmokeTest {

    @Autowired private UserMapper userMapper;
    @Autowired private CategoryMapper categoryMapper;
    @Autowired private ProductMapper productMapper;
    @Autowired private ProductImageMapper productImageMapper;
    @Autowired private FavoriteMapper favoriteMapper;
    @Autowired private ConversationMapper conversationMapper;
    @Autowired private MessageMapper messageMapper;
    @Autowired private TradeMapper tradeMapper;
    @Autowired private ReviewMapper reviewMapper;
    @Autowired private UserCreditMapper userCreditMapper;
    @Autowired private ProductAuditMapper productAuditMapper;
    @Autowired private AgentAuditLogMapper agentAuditLogMapper;

    @Test
    void allTwelveTablesAreReachable() {
        assertEquals(44, categoryMapper.selectCount(null),
                "基础分类应为 44 条（10 个一级 + 34 个二级），说明 init_data.sql 已执行");

        // 其余 11 张表只要能查通即可：表名或字段名对不上会直接抛 SQL 异常
        assertDoesNotThrow(() -> userMapper.selectCount(null));
        assertDoesNotThrow(() -> productMapper.selectCount(null));
        assertDoesNotThrow(() -> productImageMapper.selectCount(null));
        assertDoesNotThrow(() -> favoriteMapper.selectCount(null));
        assertDoesNotThrow(() -> conversationMapper.selectCount(null));
        assertDoesNotThrow(() -> messageMapper.selectCount(null));
        assertDoesNotThrow(() -> tradeMapper.selectCount(null));
        assertDoesNotThrow(() -> reviewMapper.selectCount(null));
        assertDoesNotThrow(() -> userCreditMapper.selectCount(null));
        assertDoesNotThrow(() -> productAuditMapper.selectCount(null));
        assertDoesNotThrow(() -> agentAuditLogMapper.selectCount(null));
    }

    @Test
    void paginationPluginWorks() {
        Page<Category> page = categoryMapper.selectPage(
                new Page<>(2, 5),
                new LambdaQueryWrapper<Category>().orderByAsc(Category::getId));

        PageResult<Category> result = PageResult.of(page);
        assertEquals(44, result.getTotal());
        assertEquals(2, result.getPageNum());
        assertEquals(5, result.getPageSize());
        assertEquals(5, result.getRecords().size(), "第 2 页应返回 5 条");
        assertEquals(9, result.getPages(), "44 条 / 每页 5 条 = 9 页");
    }

    @Test
    @Transactional
    void enumsPersistByNameAndTimeAutoFills() {
        User user = new User();
        user.setUsername("smoke_" + System.nanoTime());
        user.setPassword("not-a-real-password");
        user.setNickname("冒烟用户");
        user.setRole(UserRole.ADMIN);
        user.setStatus(UserStatus.ACTIVE);
        userMapper.insert(user);

        User saved = userMapper.selectById(user.getId());
        assertEquals(UserRole.ADMIN, saved.getRole(), "角色枚举应按名称 ADMIN 落库，不能存成序号");
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertNotNull(saved.getCreateTime(), "create_time 应由 MyMetaObjectHandler 自动填充");
        assertNotNull(saved.getUpdateTime(), "update_time 应由 MyMetaObjectHandler 自动填充");

        Category category = categoryMapper.selectById(1L);
        assertEquals(CategoryStatus.ENABLED, category.getStatus());

        Product product = new Product();
        product.setUserId(user.getId());
        product.setCategoryId(category.getId());
        product.setTitle("冒烟商品");
        product.setPrice(new BigDecimal("99.90"));
        product.setConditionLevel(ProductCondition.LIKE_NEW);
        product.setTradeMethod(TradeMethod.FACE_TO_FACE);
        product.setStatus(ProductStatus.PENDING_REVIEW);
        productMapper.insert(product);

        Product savedProduct = productMapper.selectById(product.getId());
        assertEquals(ProductCondition.LIKE_NEW, savedProduct.getConditionLevel());
        assertEquals(TradeMethod.FACE_TO_FACE, savedProduct.getTradeMethod());
        assertEquals(ProductStatus.PENDING_REVIEW, savedProduct.getStatus());
        assertEquals(0, new BigDecimal("99.90").compareTo(savedProduct.getPrice()), "DECIMAL 金额精度不能丢");
        assertTrue(savedProduct.getStatus().isUnderAudit(), "待审核属于审核中");
        assertFalse(savedProduct.getStatus().isPubliclyVisible(), "待审核不得出现在公开列表");
    }

    @Test
    @Transactional
    void logicDeleteWorks() {
        User user = new User();
        user.setUsername("smoke_del_" + System.nanoTime());
        user.setPassword("x");
        user.setNickname("待删除用户");
        user.setRole(UserRole.USER);
        user.setStatus(UserStatus.ACTIVE);
        userMapper.insert(user);

        Long id = user.getId();
        assertNotNull(userMapper.selectById(id));

        userMapper.deleteById(id);
        assertNull(userMapper.selectById(id), "逻辑删除后（deleted=1）按 id 查应查不到，行本身仍在库里");
    }
}
