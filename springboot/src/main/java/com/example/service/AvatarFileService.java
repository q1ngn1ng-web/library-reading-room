package com.example.service;

import com.example.exception.CustomException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.PostConstruct;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Iterator;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 头像文件的存取：只接受能完整解码的 PNG / JPEG / GIF，随机文件名，按完整文件名取回。
 *
 * 地址约定：对外一律返回相对本服务的路径 /files/{文件名}。服务自己不知道浏览器是怎么访问到它的
 * （线上要经过反向代理），所以不在这里拼主机和端口——拼出来的是服务自己的视角，浏览器用不了。
 */
@Service
public class AvatarFileService {

    private static final Logger log = LoggerFactory.getLogger(AvatarFileService.class);

    /** 新用户的默认头像（相对路径） */
    public static final String DEFAULT_AVATAR = "/files/default-avatar.png";
    /** 默认头像的文件名；打包在 jar 里，启动时若存储目录没有就释放一份 */
    private static final String DEFAULT_AVATAR_FILE = "default-avatar.png";

    private static final long MAX_BYTES = 2L * 1024 * 1024;
    /** 解码前的尺寸上限：几 MB 的高压缩比图片可以解码出上 GB 的像素，必须在分配内存之前拦住 */
    private static final long MAX_PIXELS = 2048L * 2048;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final String GIF_87A = "GIF87a";
    private static final String GIF_89A = "GIF89a";

    /** 存储目录里的文件名：UUID 加扩展名，或内置的几个默认头像名 */
    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    /** 本服务签发的头像地址：只认这一种写法 */
    private static final Pattern MANAGED_PATH = Pattern.compile("^/files/([A-Za-z0-9][A-Za-z0-9._-]{0,127})$");

    private static final String SIZE_MESSAGE = "图片大小不能超过 2MB";
    private static final String TYPE_MESSAGE = "只支持 JPG、PNG、GIF 格式的图片";

    @Value("${file.storage-dir:./file/}")
    private String storageDir;

    /** 存储目录的总大小上限：上传入口在修复前端之前仍对未登录开放，先给磁盘损失封个顶 */
    @Value("${file.max-storage-mb:256}")
    private long maxStorageMb;

    @PostConstruct
    public void init() {
        try {
            Path root = root();
            Files.createDirectories(root);
            Path target = root.resolve(DEFAULT_AVATAR_FILE);
            if (Files.notExists(target)) {
                try (InputStream in = getClass().getClassLoader().getResourceAsStream(DEFAULT_AVATAR_FILE)) {
                    if (in == null) {
                        log.error("打包资源里缺少默认头像 {}，新用户的头像会是裂图", DEFAULT_AVATAR_FILE);
                    } else {
                        Files.copy(in, target);
                    }
                }
            }
        } catch (IOException e) {
            log.error("初始化头像存储目录失败，头像上传与默认头像将不可用: {}", storageDir, e);
        }
    }

    /**
     * 保存一张头像。
     *
     * @return 头像的访问路径 /files/{文件名}
     * @throws CustomException 文件不是合规图片、超过大小、或写入失败（如实返回，不给出指向不存在文件的地址）
     */
    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new CustomException("上传的文件为空");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new CustomException(SIZE_MESSAGE);
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new CustomException("读取上传文件失败");
        }
        String extension = detectImage(bytes);
        // 文件名由服务端生成：客户端给的文件名可能带路径、脚本后缀或超长字符，一概不用
        String name = UUID.randomUUID() + "." + extension;
        Path root = root();
        try {
            Files.createDirectories(root);
            if (usedBytes(root) + bytes.length > maxStorageMb * 1024 * 1024) {
                throw new CustomException("头像存储空间已满，请联系管理员清理");
            }
            Files.write(root.resolve(name), bytes, StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            log.error("保存上传的头像文件失败: {}", name, e);
            throw new CustomException("保存图片失败，请稍后再试");
        }
        return "/files/" + name;
    }

    /** 按完整文件名定位文件；名字不合规或文件不存在返回 null */
    public Path find(String name) {
        if (name == null || !FILE_NAME.matcher(name).matches()) {
            return null;
        }
        Path root = root();
        Path path = root.resolve(name).normalize();
        if (!path.startsWith(root) || !Files.isRegularFile(path)) {
            return null;
        }
        return path;
    }

    /** 是否为本服务签发的头像地址（上传接口的返回值，或默认头像） */
    public static boolean isManagedPath(String avatar) {
        return avatar != null && MANAGED_PATH.matcher(avatar).matches();
    }

    /** 判断文件内容的真实类型：先看魔数，再完整解码一遍。返回扩展名，不合规抛 CustomException。 */
    private String detectImage(byte[] bytes) {
        String expected;
        if (startsWith(bytes, PNG)) {
            expected = "png";
        } else if (startsWith(bytes, JPEG)) {
            expected = "jpg";
        } else if (startsWith(bytes, GIF_87A.getBytes()) || startsWith(bytes, GIF_89A.getBytes())) {
            expected = "gif";
        } else {
            throw new CustomException(TYPE_MESSAGE);
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new CustomException(TYPE_MESSAGE);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_PIXELS) {
                    throw new CustomException("图片尺寸过大，最多 2048×2048 像素");
                }
                // 魔数对得上但内容损坏、或"图片头 + 其它东西"的文件，会在完整解码时露馅
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw new CustomException(TYPE_MESSAGE);
                }
                String detected = reader.getFormatName().toLowerCase();
                boolean consistent = "png".equals(expected) ? detected.contains("png")
                        : "gif".equals(expected) ? detected.contains("gif")
                        : detected.contains("jpeg") || detected.contains("jpg");
                if (!consistent) {
                    throw new CustomException(TYPE_MESSAGE);
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new CustomException("图片文件已损坏，或不是有效的图片");
        }
        return expected;
    }

    private static long usedBytes(Path root) throws IOException {
        try (Stream<Path> files = Files.list(root)) {
            return files.filter(Files::isRegularFile).mapToLong(path -> {
                try {
                    return Files.size(path);
                } catch (IOException e) {
                    return 0L;
                }
            }).sum();
        }
    }

    private Path root() {
        return Paths.get(storageDir).toAbsolutePath().normalize();
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
