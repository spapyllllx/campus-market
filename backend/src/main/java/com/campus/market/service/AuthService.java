package com.campus.market.service;

import com.campus.market.dto.LoginRequest;
import com.campus.market.dto.LoginResponse;
import com.campus.market.dto.UserVO;

/**
 * 认证服务 —— 登录、令牌签发、当前用户、退出。
 *
 * <p>与 {@link UserService} 的分工：UserService 管"用户数据"，AuthService 管"这一次登录"。
 * 校验密码、判断账号状态、签发令牌都属于后者。
 */
public interface AuthService {

    /** 登录：校验账号密码后签发 JWT */
    LoginResponse login(LoginRequest request);

    /** 当前登录用户的完整资料 */
    UserVO getCurrentUser();

    /**
     * 退出登录。
     *
     * <p>JWT 无状态，服务端不维护黑名单，因此这里只做语义确认与审计日志，
     * 真正的"失效"由前端丢弃本地令牌完成。若将来需要服务端强失效，
     * 最小改动是引入带 TTL 的令牌黑名单（见 LoginResponse 注释）。
     */
    void logout();
}
