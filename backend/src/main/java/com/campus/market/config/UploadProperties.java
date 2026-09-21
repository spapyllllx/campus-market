package com.campus.market.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 图片上传配置 —— 对应 application.yml 的 {@code campus.upload.*}。
 *
 * <p>三个关键约定：
 * <ol>
 *   <li>{@link #dir} 是<b>本机磁盘</b>存储根目录（不引入对象存储，符合"不过度开发"原则），
 *       相对路径以 JVM 工作目录为基准 —— 从 backend/ 启动时即 {@code backend/uploads}；</li>
 *   <li>{@link #urlPrefix} 是<b>对外可访问的 URL 前缀，包含 {@code /api} 上下文</b>。
 *       两者必须区分清楚：
 *       <pre>
 *       磁盘路径      : backend/uploads/products/20260921/xxx.jpg
 *       静态映射(内部): /uploads/**                （WebConfig，不含 context-path）
 *       对外访问 URL  : /api/uploads/products/20260921/xxx.jpg   （含 context-path）
 *       </pre>
 *       前端只认后者；写成 {@code /uploads/...} 会绕过 Vite 代理（只代理 {@code /api}）而 404。
 *       这也是本类把 {@code /api} 写进默认值的原因。</li>
 *   <li>{@link #maxSize} 与 {@code spring.servlet.multipart.max-file-size} 保持一致（5MB）。
 *       Servlet 层先拦一次，本类再兜一次 —— 两层都有，换容器/换配置时不容易漏。</li>
 * </ol>
 */
@Data
@Component
@ConfigurationProperties(prefix = "campus.upload")
public class UploadProperties {

    /** 磁盘存储根目录 */
    private String dir = "uploads";

    /** 对外访问 URL 前缀（含 context-path /api） */
    private String urlPrefix = "/api/uploads";

    /** 单张图片大小上限（字节） */
    private long maxSize = 5 * 1024 * 1024L;

    /** 单件商品相册图片数量上限 */
    private int maxImagesPerProduct = 9;
}
