package com.campus.market.common;

import lombok.Data;

/**
 * 分页入参基类。
 *
 * <p>所有列表接口的查询对象继承本类即可获得分页能力：
 * {@code /api/products?pageNum=1&pageSize=12}
 *
 * <p>边界处理：pageNum &lt; 1 归 1；pageSize 为空归 10；超过 100 截断为 100
 * （MyBatis-Plus 插件侧另设了 500 的硬上限）。
 */
@Data
public class PageQuery {

    /** 页码，从 1 开始 */
    private Long pageNum = 1L;

    /** 每页条数 */
    private Long pageSize = 10L;

    public Long getPageNum() {
        if (pageNum == null || pageNum < 1) {
            return 1L;
        }
        return pageNum;
    }

    public Long getPageSize() {
        if (pageSize == null || pageSize < 1) {
            return 10L;
        }
        // 防止前端传超大值打爆内存
        return Math.min(pageSize, 100L);
    }
}
