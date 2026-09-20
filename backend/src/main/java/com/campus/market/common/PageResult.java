package com.campus.market.common;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.Data;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * 统一分页返回结构。
 *
 * <pre>
 * {
 *   "records": [...],   // 当前页数据
 *   "total": 128,       // 总记录数
 *   "pageNum": 1,       // 当前页码
 *   "pageSize": 10,     // 每页条数
 *   "pages": 13         // 总页数
 * }
 * </pre>
 *
 * <p>刻意不把 MyBatis-Plus 的 IPage 直接序列化给前端：IPage 有大量内部字段，
 * 且一旦换分页实现就会污染契约。这里做一层转换，保持稳定。
 */
@Data
public class PageResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 当前页数据 */
    private List<T> records;

    /** 总记录数 */
    private long total;

    /** 当前页码 */
    private long pageNum;

    /** 每页条数 */
    private long pageSize;

    /** 总页数 */
    private long pages;

    public PageResult() {
    }

    public PageResult(List<T> records, long total, long pageNum, long pageSize) {
        this.records = records == null ? Collections.emptyList() : records;
        this.total = total;
        this.pageNum = pageNum;
        this.pageSize = pageSize;
        this.pages = pageSize <= 0 ? 0 : (total + pageSize - 1) / pageSize;
    }

    /** 从 MyBatis-Plus 的 IPage 直接转换 */
    public static <T> PageResult<T> of(IPage<T> page) {
        if (page == null) {
            return empty(1L, 10L);
        }
        return new PageResult<>(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 从 MyBatis-Plus 的 IPage 转换，并把 Entity 转成 VO/DTO。
     * 例：PageResult.of(productPage, ProductVO::from)
     */
    public static <E, V> PageResult<V> of(IPage<E> page, Function<E, V> converter) {
        if (page == null) {
            return empty(1L, 10L);
        }
        List<V> list = page.getRecords().stream().map(converter).toList();
        return new PageResult<>(list, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /** 空页（无数据时返回，避免前端判 null） */
    public static <T> PageResult<T> empty(long pageNum, long pageSize) {
        return new PageResult<>(Collections.emptyList(), 0L, pageNum, pageSize);
    }
}
