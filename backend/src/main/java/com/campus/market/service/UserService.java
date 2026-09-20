package com.campus.market.service;

import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.dto.PasswordUpdateRequest;
import com.campus.market.dto.UserProfileUpdateRequest;
import com.campus.market.dto.UserPublicVO;
import com.campus.market.dto.UserVO;
import com.campus.market.entity.User;

/**
 * 用户服务 —— 用户模块的业务入口。
 *
 * <p>关于权限：Service <b>不判断</b>"谁能调用它"，那是 Controller 通过
 * {@code SecurityUtils} 做的事；Service 只保证"被调用时数据正确、事务完整"。
 * 这样分层是为了让后续脚本/定时任务/Agent 复用同一套业务逻辑时不受权限拦截。
 */
public interface UserService {

    /**
     * 注册普通用户。同时初始化 user_credit 一行（信誉分默认 100）。
     *
     * @return 新用户ID
     */
    Long register(com.campus.market.dto.RegisterRequest request);

    /** 按ID查用户，不存在返回 null（供 JWT 过滤器使用，不能用抛异常版本） */
    User getById(Long id);

    /** 按ID查用户，不存在抛 404 业务异常 */
    User getByIdRequired(Long id);

    /** 按用户名查用户，不存在返回 null */
    User getByUsername(String username);

    /** 本人/管理员视角的完整资料 */
    UserVO getUserProfile(Long userId);

    /** 他人视角的脱敏资料（商品详情页展示卖家信息用） */
    UserPublicVO getPublicProfile(Long userId);

    /** 修改资料（指定用户）—— 调用方需先做归属校验 */
    UserVO updateProfile(Long userId, UserProfileUpdateRequest request);

    /** 修改本人资料 */
    UserVO updateCurrentUserProfile(UserProfileUpdateRequest request);

    /** 修改密码（必须校验原密码） */
    void updatePassword(Long userId, PasswordUpdateRequest request);

    /** 管理员分页查询用户列表 */
    PageResult<UserVO> listUsers(PageQuery query);

    /** 启动时幂等创建管理员初始账号 */
    void initAdminAccount();
}
