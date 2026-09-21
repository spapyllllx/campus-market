package com.campus.market.service.impl;

import com.campus.market.common.BusinessException;
import com.campus.market.common.ResultCode;
import com.campus.market.config.UploadProperties;
import com.campus.market.service.ImageStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 图片存储实现 —— 本机磁盘 + 按日期分目录 + 魔术字节校验。
 *
 * <p>三个设计取舍：
 * <ul>
 *   <li><b>文件名一律服务端生成</b>（UUID + 嗅探出的扩展名），绝不采用客户端文件名 ——
 *       既避免重名覆盖，也彻底断掉 {@code ../../} 路径穿越与"上传 .jsp/.html 被当静态资源执行"的风险。</li>
 *   <li><b>扩展名取嗅探结果，不取原文件名</b>：原文件名只是展示信息，不是可信输入。</li>
 *   <li><b>按 yyyyMMdd 分目录</b>：单目录文件数不会无限膨胀，未来做清理/迁移也方便。</li>
 * </ul>
 *
 * <p>注意这里用 {@code Files.copy} 落盘而不是 {@code transferTo}：
 * Tomcat 的 {@code transferTo} 在目标文件已存在/跨文件系统时行为不一致，
 * 而 UUID 命名让"目标已存在"几乎不可能，用 Files.copy 语义更可预期（REPLACE_EXISTING 兜底）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImageStorageServiceImpl implements ImageStorageService {

    private static final DateTimeFormatter DATE_DIR = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 商品图片的子目录名 */
    private static final String PRODUCT_SUBDIR = "products";

    /** 嗅探文件头所需字节数（WEBP 需要读到第 12 字节） */
    private static final int HEAD_LENGTH = 12;

    private final UploadProperties uploadProperties;

    @Override
    public String storeProductImage(MultipartFile file) {
        validate(file);

        String format = sniffFormat(file);
        String filename = UUID.randomUUID().toString().replace("-", "") + "." + format;
        String dateDir = LocalDate.now().format(DATE_DIR);

        Path root = Paths.get(uploadProperties.getDir()).toAbsolutePath().normalize();
        Path targetDir = root.resolve(PRODUCT_SUBDIR).resolve(dateDir);
        Path target = targetDir.resolve(filename);

        // 双保险：即便 WebConfig 已建过根目录，子目录仍需按需创建
        try {
            Files.createDirectories(targetDir);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("[upload] 图片写入失败：{}", target, e);
            throw new BusinessException(ResultCode.ERROR, "图片保存失败，请稍后重试");
        }

        String url = uploadProperties.getUrlPrefix() + "/" + PRODUCT_SUBDIR + "/" + dateDir + "/" + filename;
        log.info("[upload] 图片已保存 {} <- {} ({} bytes, {})",
                url, file.getOriginalFilename(), file.getSize(), format);
        return url;
    }

    // ------------------------------------------------------------------ 校验

    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择要上传的图片");
        }
        if (file.getSize() > uploadProperties.getMaxSize()) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "图片大小不能超过 " + (uploadProperties.getMaxSize() / 1024 / 1024) + "MB");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.toLowerCase().startsWith("image/")) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "只允许上传图片文件（jpg / png / gif / webp）");
        }
    }

    /** @return 规范化扩展名（jpg/png/gif/webp） */
    private String sniffFormat(MultipartFile file) {
        byte[] head = new byte[HEAD_LENGTH];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.readNBytes(head, 0, HEAD_LENGTH);
        } catch (IOException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "图片内容读取失败，请重新上传");
        }

        String format = detectByMagic(head, read);
        if (format == null) {
            // 客户端声明的 image/* 与真实内容不符（例如把 .txt 改名成 .jpg 再伪造 Content-Type）
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件内容不是有效的图片");
        }
        return format;
    }

    /**
     * 按文件头魔术字节判断真实图片格式。
     * 只信客户端声明的 Content-Type 等于没校验 —— 这是"上传非图片文件被拒"这条验收项的落点。
     */
    private String detectByMagic(byte[] head, int len) {
        if (len >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "jpg";           // JPEG
        }
        if (len >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G'
                && (head[4] & 0xFF) == 0x0D && (head[5] & 0xFF) == 0x0A
                && (head[6] & 0xFF) == 0x1A && (head[7] & 0xFF) == 0x0A) {
            return "png";           // PNG
        }
        if (len >= 6 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F'
                && head[3] == '8' && (head[4] == '7' || head[4] == '9') && head[5] == 'a') {
            return "gif";           // GIF87a / GIF89a
        }
        if (len >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return "webp";          // RIFF....WEBP
        }
        return null;
    }
}
