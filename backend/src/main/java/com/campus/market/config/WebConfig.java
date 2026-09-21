package com.campus.market.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Web 层配置 —— 目前只做一件事：把本机上传目录映射成可公开访问的静态资源。
 *
 * <p><b>路径三层关系（最容易踩坑的地方，务必看清）：</b>
 * <pre>
 *   upload.dir      = uploads                                  ← 磁盘目录（相对 JVM 工作目录）
 *   handler pattern = /uploads/**                              ← Servlet 内部路径，不含 context-path
 *   对外 URL        = /api/uploads/**                          ← 浏览器/前端实际访问的地址
 * </pre>
 * Spring 的静态资源处理器匹配的是<b>去掉 context-path 之后</b>的路径，
 * 与本项目 SecurityConfig 里写 {@code /auth/login} 而不是 {@code /api/auth/login} 是同一条规则。
 *
 * <p>安全边界：该目录只放"已通过白名单校验的图片"，文件名由服务端 UUID 生成
 * （见 {@code ImageStorageServiceImpl}），不接受客户端指定的路径，
 * 因此不存在 {@code ../} 路径穿越与执行风险。放行规则见
 * {@code SecurityConfig#PUBLIC_GET}，只放行 GET。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private static final String UPLOAD_URL_PATTERN = "/uploads/**";

    private final UploadProperties uploadProperties;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path root = Paths.get(uploadProperties.getDir()).toAbsolutePath().normalize();

        // 目录可能在容器/新机器上还不存在：Spring 会因 location 不存在而 404，
        // 且日志里只有一句"NoResourceFoundException"，很难看出是"目录没建"。
        // 这里主动创建，把问题消灭在启动阶段。
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            log.error("[upload] 上传目录创建失败，图片将无法访问：{}", root, e);
            throw new IllegalStateException("上传目录不可用：" + root, e);
        }

        String location = root.toUri().toString();
        if (!location.endsWith("/")) {
            // 结尾少斜杠会让 Spring 把最后一段当文件名，拼出的路径必然不存在
            location = location + "/";
        }

        registry.addResourceHandler(UPLOAD_URL_PATTERN).addResourceLocations(location);
        log.info("[upload] 静态资源映射 {} -> {}（对外访问 {}/**）",
                UPLOAD_URL_PATTERN, location, uploadProperties.getUrlPrefix());
    }
}
