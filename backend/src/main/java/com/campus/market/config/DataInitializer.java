package com.campus.market.config;

import com.campus.market.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动数据初始化 —— P2 只负责管理员初始账号。
 *
 * <p>为什么用 ApplicationRunner 而不是把 INSERT 写进 SQL 脚本：
 * 密码必须是 BCrypt 哈希，而哈希只能由程序算出来（写死一个哈希到 SQL 里，
 * 换个人部署就不知道明文是什么了）。放在启动器里可以保证
 * 「有则跳过、无则创建」的幂等语义，且明文密码可从环境变量注入。
 *
 * <p>账号信息来自 {@code campus.admin.*}：用户名默认 {@code admin}，
 * 口令由环境变量 {@code CAMPUS_ADMIN_PASSWORD} 提供（值在 {@code docker/.env}，不入库；
 * 模板见 {@code docker/.env.example}），可用 {@code CAMPUS_ADMIN_USERNAME} 覆盖用户名。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final UserService userService;

    @Override
    public void run(ApplicationArguments args) {
        // 幂等：账号已存在时不改动任何字段（不重置密码，避免覆盖人工修改过的密码）
        userService.initAdminAccount();
    }
}
