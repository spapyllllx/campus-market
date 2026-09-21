package com.campus.market.dto;

import com.campus.market.entity.Category;
import com.campus.market.enums.CategoryStatus;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 分类视图对象 —— 公开分类树与管理员分类管理共用。
 *
 * <p>树形结构：一级分类的 {@code children} 挂二级分类，二级分类的 {@code children} 恒为空列表。
 * 返回空列表而不是 null，前端遍历时无需判空。
 */
@Data
public class CategoryVO {

    private Long id;

    private String name;

    /** 分类编码，前端与程序按 code 取值 */
    private String code;

    /** 父分类ID，0 表示一级 */
    private Long parentId;

    private String icon;

    private Integer sortOrder;

    private CategoryStatus status;

    /** 状态中文文案（后端统一产出，前端不自行翻译枚举） */
    private String statusLabel;

    private LocalDateTime createTime;

    private List<CategoryVO> children = new ArrayList<>();

    /** 实体 → VO（不填 children，树形关系由 Service 组装） */
    public static CategoryVO from(Category category) {
        CategoryVO vo = new CategoryVO();
        vo.setId(category.getId());
        vo.setName(category.getName());
        vo.setCode(category.getCode());
        vo.setParentId(category.getParentId());
        vo.setIcon(category.getIcon());
        vo.setSortOrder(category.getSortOrder());
        vo.setStatus(category.getStatus());
        vo.setStatusLabel(category.getStatus() == null ? null : category.getStatus().getLabel());
        vo.setCreateTime(category.getCreateTime());
        return vo;
    }
}
