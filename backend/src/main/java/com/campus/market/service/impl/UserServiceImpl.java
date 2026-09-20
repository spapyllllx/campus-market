package com.campus.market.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.market.common.BusinessException;
import com.campus.market.common.PageQuery;
import com.campus.market.common.PageResult;
import com.campus.market.common.ResultCode;
import com.campus.market.dto.PasswordUpdateRequest;
import com.campus.market.dto.RegisterRequest;
import com.campus.market.dto.UserProfileUpdateRequest;
import com.campus.market.dto.UserPublicVO;
import com.campus.market.dto.UserVO;
import com.campus.market.entity.User;
import com.campus.market.entity.UserCredit;
import com.campus.market.enums.UserRole;
import com.campus.market.enums.UserStatus;
import com.campus.market.mapper.UserCreditMapper;
import com.campus.market.mapper.UserMapper;
import com.campus.market.security.SecurityUtils;
import com.campus.market.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    /** 信誉分初始值（总指令第十九条：默认 100，范围 0~100） */
    private static final int DEFAULT_CREDIT_SCORE = 100;

    private final UserMapper userMapper;
    private final UserCreditMapper userCreditMapper;
    private final PasswordEncoder passwordEncoder;

    // ---- 管理员初始账号配置（DataInitializer 调用 initAdminAccount 时使用） ----
    @Value("${campus.admin.username}")
    private String adminUsername;

    @Value("${campus.admin.password}")
    private String adminPassword;

    @Value("${campus.admin.nickname}")
    private String adminNickname;

    // ------------------------------------------------------------------ 注册

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long register(RegisterRequest request) {
        // 先查后插：给前端一个明确可读的冲突提示，而不是让它去解析数据库错误码
        if (getByUsername(request.getUsername()) != null) {
            throw new BusinessException(ResultCode.CONFLICT, "用户名已被注册");
        }
        if (StringUtils.hasText(request.getStudentNo()) && existsStudentNo(request.getStudentNo(), null)) {
            throw new BusinessException(ResultCode.CONFLICT, "该学号已被注册");
        }

        User user = new User();
        user.setUsername(request.getUsername());
        // BCrypt：注册入口唯一的加密点，明文密码绝不落库
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setNickname(request.getNickname());
        // 注册永远只能产出普通用户，防止自我提权
        user.setRole(UserRole.USER);
        user.setStatus(UserStatus.ACTIVE);
        user.setCollege(blankToNull(request.getCollege()));
        user.setStudentNo(blankToNull(request.getStudentNo()));
        user.setPhone(blankToNull(request.getPhone()));
        user.setEmail(blankToNull(request.getEmail()));

        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 并发注册同一个用户名时，先查后插会有极小的竞态窗口，这里兜住
            throw new BusinessException(ResultCode.CONFLICT, "用户名或学号已被注册");
        }

        initCredit(user.getId());
        log.info("[user] 新用户注册成功 id={}, username={}", user.getId(), user.getUsername());
        return user.getId();
    }

    // ------------------------------------------------------------------ 查询

    @Override
    public User getById(Long id) {
        if (id == null) {
            return null;
        }
        return userMapper.selectById(id);
    }

    @Override
    public User getByIdRequired(Long id) {
        User user = getById(id);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    @Override
    public User getByUsername(String username) {
        if (!StringUtils.hasText(username)) {
            return null;
        }
        return userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username));
    }

    @Override
    public UserVO getUserProfile(Long userId) {
        User user = getByIdRequired(userId);
        return UserVO.from(user, getCreditScore(userId));
    }

    @Override
    public UserPublicVO getPublicProfile(Long userId) {
        User user = getByIdRequired(userId);
        return UserPublicVO.from(user, getCreditScore(userId));
    }

    // ------------------------------------------------------------------ 更新

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO updateProfile(Long userId, UserProfileUpdateRequest request) {
        User user = getByIdRequired(userId);

        if (StringUtils.hasText(request.getStudentNo())
                && !request.getStudentNo().equals(user.getStudentNo())
                && existsStudentNo(request.getStudentNo(), userId)) {
            throw new BusinessException(ResultCode.CONFLICT, "该学号已被其他账号绑定");
        }

        user.setNickname(request.getNickname());
        user.setAvatar(blankToNull(request.getAvatar()));
        user.setCollege(blankToNull(request.getCollege()));
        user.setStudentNo(blankToNull(request.getStudentNo()));
        user.setPhone(blankToNull(request.getPhone()));
        user.setEmail(blankToNull(request.getEmail()));
        user.setBio(blankToNull(request.getBio()));

        try {
            userMapper.updateById(user);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.CONFLICT, "该学号已被其他账号绑定");
        }

        return UserVO.from(user, getCreditScore(userId));
    }

    @Override
    public UserVO updateCurrentUserProfile(UserProfileUpdateRequest request) {
        // 本人入口：用户ID取自 SecurityContext，前端传什么都不作数
        return updateProfile(SecurityUtils.getCurrentUserId(), request);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePassword(Long userId, PasswordUpdateRequest request) {
        User user = getByIdRequired(userId);

        // 必须校验原密码，防止令牌泄露后被直接改密夺号
        if (!passwordEncoder.matches(request.getOldPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "原密码不正确");
        }
        if (passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "新密码不能与原密码相同");
        }

        User update = new User();
        update.setId(user.getId());
        update.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userMapper.updateById(update);
        log.info("[user] 用户修改密码成功 userId={}", userId);
    }

    // ------------------------------------------------------------------ 管理员

    @Override
    public PageResult<UserVO> listUsers(PageQuery query) {
        IPage<User> page = userMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<User>().orderByDesc(User::getId));

        List<User> users = page.getRecords();
        Map<Long, Integer> creditMap = batchCreditScore(users.stream().map(User::getId).collect(Collectors.toSet()));
        return PageResult.of(page, user -> UserVO.from(user, creditMap.get(user.getId())));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void initAdminAccount() {
        if (getByUsername(adminUsername) != null) {
            log.info("[user] 管理员账号 {} 已存在，跳过初始化", adminUsername);
            return;
        }

        User admin = new User();
        admin.setUsername(adminUsername);
        admin.setPassword(passwordEncoder.encode(adminPassword));
        admin.setNickname(adminNickname);
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);

        try {
            userMapper.insert(admin);
            initCredit(admin.getId());
            log.warn("[user] 已初始化管理员账号：{} / {}（首次启动后请尽快修改密码）", adminUsername, adminPassword);
        } catch (DuplicateKeyException e) {
            // 极端情况：存在同名但已逻辑删除的记录（唯一索引不含 deleted）会撞键。
            // 这里不抛异常，避免整个应用起不来。
            log.warn("[user] 管理员账号初始化失败（可能已存在同名历史记录），请检查 user 表：{}", adminUsername);
        }
    }

    // ------------------------------------------------------------------ 私有

    /** 注册时初始化信誉记录。信誉分的唯一写入起点 */
    private void initCredit(Long userId) {
        UserCredit credit = new UserCredit();
        credit.setUserId(userId);
        credit.setCreditScore(DEFAULT_CREDIT_SCORE);
        credit.setTotalTrades(0);
        credit.setCompletedTrades(0);
        credit.setCancelledTrades(0);
        credit.setReceivedReviews(0);
        credit.setTotalRating(0);
        credit.setGoodReviews(0);
        credit.setBadReviews(0);
        // 这些列是 NOT NULL DEFAULT 0，但 MyBatis-Plus 会把 null 显式写进 INSERT，
        // 触发 1048 而不是走默认值，所以必须全部显式赋值
        userCreditMapper.insert(credit);
    }

    /** 查单个用户的信誉分，无记录返回 null（不抛异常，页面显示"-"即可） */
    private Integer getCreditScore(Long userId) {
        UserCredit credit = userCreditMapper.selectOne(new LambdaQueryWrapper<UserCredit>()
                .eq(UserCredit::getUserId, userId));
        return credit == null ? null : credit.getCreditScore();
    }

    /** 批量查信誉分，避免列表接口 N+1 */
    private Map<Long, Integer> batchCreditScore(Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return new HashMap<>();
        }
        List<UserCredit> credits = userCreditMapper.selectList(new LambdaQueryWrapper<UserCredit>()
                .in(UserCredit::getUserId, userIds));
        return credits.stream()
                .collect(Collectors.toMap(UserCredit::getUserId, UserCredit::getCreditScore, (a, b) -> a));
    }

    /**
     * 选填文本字段的空白归一化：空白一律落库为 {@code null}。
     *
     * <p><b>为什么必须做</b>：前端表单未填写的选填项会提交空字符串 {@code ""}，而
     * {@code user.student_no} 上有唯一索引 {@code uk_user_student_no}。
     * MySQL 的唯一索引把 {@code ""} 当作一个**确定值**（不像 {@code NULL} 可以重复出现），
     * 于是"第一个空学号用户占住了 ''，之后每一个新用户注册都撞唯一键、被 409 拒绝"。
     * 这是 P2 前后端联调时实测到的**阻断性缺陷**（第一个用户注册成功，第二个开始全部失败）。
     *
     * <p>注意 {@code @Pattern} 那类注解只解决"格式校验"，解决不了"空串 vs NULL"的语义差异，
     * 所以归一化必须在入库前做。
     */
    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    /**
     * 学号是否已被占用。
     *
     * @param excludeUserId 排除的用户（更新资料时排除自己）
     */
    private boolean existsStudentNo(String studentNo, Long excludeUserId) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<User>()
                .eq(User::getStudentNo, studentNo);
        if (excludeUserId != null) {
            wrapper.ne(User::getId, excludeUserId);
        }
        return userMapper.selectCount(wrapper) > 0;
    }
}
