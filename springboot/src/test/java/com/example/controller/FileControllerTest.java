package com.example.controller;

import com.example.common.Result;
import com.example.service.AvatarFileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 头像下载端点：精确匹配、图片类型、禁止嗅探、不存在时 404 且不泄露任何文件名 */
class FileControllerTest {

    @TempDir
    Path dir;

    private AvatarFileService service;
    private FileController controller;

    @BeforeEach
    void setUp() throws Exception {
        service = new AvatarFileService();
        Field storage = AvatarFileService.class.getDeclaredField("storageDir");
        storage.setAccessible(true);
        storage.set(service, dir.toString());
        Field cap = AvatarFileService.class.getDeclaredField("maxStorageMb");
        cap.setAccessible(true);
        cap.set(service, 256L);
        service.init();

        controller = new FileController();
        Field injected = FileController.class.getDeclaredField("avatarFileService");
        injected.setAccessible(true);
        injected.set(controller, service);
    }

    private static byte[] image(String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    @Test
    void downloadPng_returnsImageTypeWithSafeHeaders() throws Exception {
        String path = service.store(new MockMultipartFile("file", "me.png", "image/png", image("png")));
        String name = path.substring("/files/".length());

        ResponseEntity<FileSystemResource> response = controller.download(name);

        assertEquals(200, response.getStatusCodeValue());
        assertEquals("image/png", response.getHeaders().getFirst("Content-Type"));
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals("public, max-age=86400", response.getHeaders().getFirst("Cache-Control"));
        assertNotNull(response.getBody());
        assertEquals(dir.resolve(name), response.getBody().getFile().toPath());
    }

    @Test
    void downloadJpeg_returnsJpegType() throws Exception {
        String path = service.store(new MockMultipartFile("file", "me.jpg", "image/jpeg", image("jpg")));
        ResponseEntity<FileSystemResource> response = controller.download(path.substring("/files/".length()));
        assertEquals("image/jpeg", response.getHeaders().getFirst("Content-Type"));
    }

    @Test
    void downloadWithFragmentOfName_returns404() throws Exception {
        String path = service.store(new MockMultipartFile("file", "me.png", "image/png", image("png")));
        String stem = path.substring("/files/".length()).replace(".png", "");

        ResponseEntity<FileSystemResource> response = controller.download(stem);

        assertEquals(404, response.getStatusCodeValue());
        assertNull(response.getBody());
    }

    @Test
    void downloadUnknownName_returns404WithEmptyBody() {
        ResponseEntity<FileSystemResource> response = controller.download("00000000-0000-0000-0000-000000000000.png");
        assertEquals(404, response.getStatusCodeValue());
        assertNull(response.getBody(), "响应体不得包含任何其它文件名");
    }

    @Test
    void downloadNonImageFile_returns404() throws Exception {
        Files.writeString(dir.resolve("notes.txt"), "not an image");
        ResponseEntity<FileSystemResource> response = controller.download("notes.txt");
        assertEquals(404, response.getStatusCodeValue(), "下载端点只返回图片");
    }

    @Test
    void downloadCannotEscapeTheStorageDirectory() throws Exception {
        Files.writeString(dir.getParent().resolve("outside.txt"), "top secret");
        assertEquals(404, controller.download("../outside.txt").getStatusCodeValue());
        assertEquals(404, controller.download("..%2Foutside.txt").getStatusCodeValue());
        assertEquals(404, controller.download(".").getStatusCodeValue());
    }

    @Test
    void uploadReturnsRelativePathWithoutHost() throws Exception {
        Result result = controller.upload(new MockMultipartFile("file", "me.png", "image/png", image("png")));
        assertEquals("0", result.getCode());
        String path = (String) result.getData();
        assertTrue(path.startsWith("/files/"), path);
        assertFalse(path.contains("://"), "同源部署下后端不拼主机与端口");
        assertNotNull(service.find(path.substring("/files/".length())), "返回的地址对应一个真实存在的文件");
    }

    @Test
    void uploadFailureIsReportedAsError() {
        Result result;
        try {
            result = controller.upload(new MockMultipartFile("file", "evil.png", "image/png", "not an image".getBytes()));
        } catch (com.example.exception.CustomException e) {
            return; // 业务异常由全局异常处理器转成 code=-1 的响应
        }
        assertEquals("-1", result.getCode(), "失败时不得返回成功与地址");
    }
}
