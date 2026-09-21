package com.campus.market.service;

import com.campus.market.dto.CategorySaveRequest;
import com.campus.market.dto.CategoryVO;

import java.util.List;

/**
 * 商品分类服务 —— P3。
 *
 * <p>两级分类结构（parent_id = 0 为一级）。读操作分两路：
 * 公开树（只含启用分类，游客可见）与管理员树（全量含停用）。
 */
public interface CategoryService {

    /**
     * 公开分类树：只含启用分类。
     *
     * <p>停用的一级分类连同其全部子分类不出现在公开树中
     * （父级被停用，子级即使启用也不可选）。
     */
    List<CategoryVO> listEnabledTree();

    /** 管理员分类树：全量（含停用），用于后台管理页 */
    List<CategoryVO> listAllTree();

    /** 创建分类（管理员）。code 全局唯一、name 同级唯一、父分类合法 */
    CategoryVO create(CategorySaveRequest request);

    /** 修改分类（管理员）。校验规则同创建，另禁止把父分类设为自己 */
    CategoryVO update(Long id, CategorySaveRequest request);

    /**
     * 删除分类（管理员，逻辑删除）。
     *
     * <p>保护策略（P3 明确决策，见项目纪要）：
     * <ol>
     *   <li>存在子分类 → 拒绝（先处理子分类）；</li>
     *   <li>被任何商品引用（含已删除商品，保证历史数据可追溯）→ 拒绝，提示改用停用；</li>
     *   <li>否则逻辑删除。</li>
     * </ol>
     */
    void delete(Long id);
}
