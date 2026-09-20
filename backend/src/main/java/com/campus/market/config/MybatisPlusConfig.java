package com.campus.market.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置。
 *
 * <p>只注册必需的一项能力：分页插件。分页插件是 P1「统一分页结构」的地基，
 * 后续 P5 商品搜索、P11 我的交易、P9 后台列表全部复用它。
 *
 * <p>刻意不引入：多租户、数据权限、乐观锁、SQL 性能分析等插件——
 * 本项目为课程综合设计，遵循「不过度开发」原则，用到再加。
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 分页插件。MySQL 方言；单页上限 500 条，防止前端传超大 pageSize 打爆内存。
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setMaxLimit(500L);
        pagination.setOverflow(false); // 页码超过最大页时回到首页，避免空列表
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
