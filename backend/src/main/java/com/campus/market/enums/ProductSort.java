package com.campus.market.enums;

/**
 * 公开商品列表的排序方式（P5 新增）。
 *
 * <p><b>为什么不做成"成对返回的枚举"</b>：接口契约第四节要求"枚举字段一律成对返回
 * 原值 + 中文文案"，但本枚举是<b>查询入参</b>而不是落库字段 —— 它不随任何 VO 返回，
 * 前端下拉框自带中文文案（{@code frontend/src/constants/enums.js} 的 PRODUCT_SORT_LABEL）。
 * 因此这里刻意不带 label，避免出现一个永远没人读的字段。
 *
 * <p>取值经 Spring 类型转换直接绑定（{@code ?sort=PRICE_ASC}）；
 * 非法值会被 {@code MethodArgumentTypeMismatchException} 转成 400
 * "参数 sort 的值不合法"（见接口契约 7.9）。
 *
 * <p><b>每一种排序都追加 {@code id} 倒序作为兜底排序键</b>（实现见
 * {@code ProductServiceImpl#listPublic}）：当多条记录的主排序值相同时
 * （例如一堆价格都是 88.00 的商品），没有兜底键的分页在两次查询间可能返回
 * 重复或漏掉的记录 —— 这是分页 + 非唯一排序键的经典缺陷。
 */
public enum ProductSort {

    /** 最新发布（按 create_time 倒序） */
    LATEST,

    /** 价格从低到高 */
    PRICE_ASC,

    /** 价格从高到低 */
    PRICE_DESC,

    /** 最多浏览（按 view_count 倒序） */
    VIEWS
}
