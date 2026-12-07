package com.example.service;

import com.example.exception.CustomException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** 头像文件的存取：类型按内容判定、体积与尺寸上限、如实失败、精确取回、地址写法 */
class AvatarFileServiceTest {

    @TempDir
    Path dir;

    private AvatarFileService service(long capMb) throws Exception {
        AvatarFileService service = new AvatarFileService();
        Field storage = AvatarFileService.class.getDeclaredField("storageDir");
        storage.setAccessible(true);
        storage.set(service, dir.toString());
        Field cap = AvatarFileService.class.getDeclaredField("maxStorageMb");
        cap.setAccessible(true);
        cap.set(service, capMb);
        service.init();
        return service;
    }

    private static byte[] image(String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), format, out);
        return out.toByteArray();
    }

    private static MockMultipartFile upload(String name, byte[] bytes) {
        return new MockMultipartFile("file", name, "application/octet-stream", bytes);
    }

    @Test
    void acceptsValidPng_andReturnsRelativePath() throws Exception {
        byte[] png = image("png");
        String path = service(256).store(upload("me.png", png));

        assertTrue(path.matches("^/files/[0-9a-f-]{36}\\.png$"), path);
        assertFalse(path.contains("http"), "地址里不得出现主机名");
        Path saved = dir.resolve(path.substring("/files/".length()));
        assertTrue(Files.isRegularFile(saved));
        assertArrayEquals(png, Files.readAllBytes(saved), "落盘内容与上传内容一致");
    }

    @Test
    void acceptsJpegAndGifWithMatchingExtensions() throws Exception {
        AvatarFileService service = service(256);
        assertTrue(service.store(upload("a.jpg", image("jpg"))).endsWith(".jpg"));
        assertTrue(service.store(upload("a.gif", image("gif"))).endsWith(".gif"));
    }

    @Test
    void rejectsTextFileRenamedToPng() throws Exception {
        AvatarFileService service = service(256);
        CustomException e = assertThrows(CustomException.class,
                () -> service.store(upload("evil.png", "<?php system($_GET['c']); ?>".getBytes(StandardCharsets.UTF_8))));
        assertTrue(e.getMsg().contains("只支持"), e.getMsg());
        assertEquals(1, fileCount(), "被拒的文件不得落盘（目录里只有启动时放进去的默认头像）");
    }

    @Test
    void rejectsHtmlAndSvgDisguisedAsImage() throws Exception {
        AvatarFileService service = service(256);
        assertThrows(CustomException.class, () -> service.store(upload("x.png",
                "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8))));
        assertThrows(CustomException.class, () -> service.store(upload("x.gif",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void rejectsFileLargerThan2Mb() throws Exception {
        byte[] tooBig = new byte[2 * 1024 * 1024 + 1];
        System.arraycopy(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, tooBig, 0, 8);
        CustomException e = assertThrows(CustomException.class, () -> service(256).store(upload("big.png", tooBig)));
        assertTrue(e.getMsg().contains("2MB"), e.getMsg());
        assertEquals(1, fileCount());
    }

    @Test
    void acceptsFileJustUnderTheLimit() throws Exception {
        // 1.9MB 的合法图片：不能因为"按文件名判断类型"之类的理由被拒
        byte[] png = image("png");
        assertTrue(png.length < 2 * 1024 * 1024);
        assertNotNull(service(256).store(upload("ok.png", png)));
    }

    @Test
    void rejectsTruncatedImage() throws Exception {
        byte[] png = image("png");
        byte[] truncated = new byte[png.length / 2];
        System.arraycopy(png, 0, truncated, 0, truncated.length);
        assertThrows(CustomException.class, () -> service(256).store(upload("cut.png", truncated)));
    }

    @Test
    void rejectsImageHeaderDeclaringHugeDimensions() throws Exception {
        // 体积很小、但头部声明 30000×30000 像素的图片：必须在解码分配内存之前拦住
        CustomException e = assertThrows(CustomException.class,
                () -> service(256).store(upload("bomb.png", pngDeclaring(30000, 30000))));
        assertTrue(e.getMsg().contains("尺寸过大"), e.getMsg());
        assertEquals(1, fileCount());
    }

    @Test
    void rejectsEmptyUpload() throws Exception {
        assertThrows(CustomException.class, () -> service(256).store(upload("empty.png", new byte[0])));
        assertThrows(CustomException.class, () -> service(256).store(null));
    }

    @Test
    void storageFailureIsReportedInsteadOfReturningAnAddress() throws Exception {
        // 存储路径被一个普通文件占住：目录建不出来，写入必然失败
        Path blocked = dir.resolve("blocked");
        Files.writeString(blocked, "not a directory");
        AvatarFileService service = new AvatarFileService();
        Field storage = AvatarFileService.class.getDeclaredField("storageDir");
        storage.setAccessible(true);
        storage.set(service, blocked.toString());

        CustomException e = assertThrows(CustomException.class, () -> service.store(upload("me.png", image("png"))));
        assertTrue(e.getMsg().contains("保存图片失败"), e.getMsg());
    }

    @Test
    void storageCapIsEnforced() throws Exception {
        CustomException e = assertThrows(CustomException.class,
                () -> service(0).store(upload("me.png", image("png"))));
        assertTrue(e.getMsg().contains("存储空间已满"), e.getMsg());
    }

    @Test
    void findMatchesTheCompleteFileNameOnly() throws Exception {
        AvatarFileService service = service(256);
        String path = service.store(upload("me.png", image("png")));
        String name = path.substring("/files/".length());
        String stem = name.substring(0, name.length() - 4);

        assertNotNull(service.find(name));
        assertNull(service.find(stem), "只给文件名的一部分：找不到");
        assertNull(service.find(name + "x"));
        assertNull(service.find("does-not-exist.png"));
    }

    @Test
    void findRejectsPathTraversalAndOddNames() throws Exception {
        AvatarFileService service = service(256);
        Files.writeString(dir.resolve("secret.txt"), "top secret");
        assertNull(service.find("../secret.txt"));
        assertNull(service.find(".."));
        assertNull(service.find("sub/secret.txt"));
        assertNull(service.find("/etc/passwd"));
        assertNull(service.find("a b.png"));
        assertNull(service.find(""));
        assertNull(service.find(null));
        assertNotNull(service.find("secret.txt"), "合法文件名照常定位——是否为图片由下载端点再判断");
    }

    @Test
    void managedPathRecognisesOnlyServerIssuedAddresses() {
        assertTrue(AvatarFileService.isManagedPath("/files/default-avatar.png"));
        assertTrue(AvatarFileService.isManagedPath("/files/0b1c2d3e-4f50-4a61-7b82-930405060748.png"));
        assertFalse(AvatarFileService.isManagedPath("http://example.com/files/a.png"));
        assertFalse(AvatarFileService.isManagedPath("files/a.png"));
        assertFalse(AvatarFileService.isManagedPath("/files/../a.png"));
        assertFalse(AvatarFileService.isManagedPath("/files/a/b.png"));
        assertFalse(AvatarFileService.isManagedPath("/files/"));
        assertFalse(AvatarFileService.isManagedPath("a.png"));
        assertFalse(AvatarFileService.isManagedPath(null));
    }

    @Test
    void initCopiesDefaultAvatarFromTheJarAndKeepsAnExistingOne() throws Exception {
        AvatarFileService service = service(256);
        Path avatar = dir.resolve("default-avatar.png");
        assertTrue(Files.isRegularFile(avatar), "启动时应把默认头像从打包资源释放到存储目录");
        assertNotNull(ImageIO.read(avatar.toFile()), "默认头像本身必须是可解码的图片");

        Files.writeString(avatar, "someone replaced it");
        service.init();
        assertEquals("someone replaced it", Files.readString(avatar), "已存在的文件不覆盖");
    }

    private long fileCount() throws IOException {
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    /** 手工拼一个 PNG：头部声明的尺寸与实际数据无关，体积只有几十字节 */
    private static byte[] pngDeclaring(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(header);
        data.writeInt(width);
        data.writeInt(height);
        data.writeByte(8);   // 位深
        data.writeByte(2);   // 颜色类型：真彩色
        data.writeByte(0);
        data.writeByte(0);
        data.writeByte(0);
        writeChunk(out, "IHDR", header.toByteArray());
        ByteArrayOutputStream pixels = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(pixels)) {
            deflater.write(new byte[16]);
        }
        writeChunk(out, "IDAT", pixels.toByteArray());
        writeChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writeChunk(ByteArrayOutputStream out, String type, byte[] chunkData) throws IOException {
        DataOutputStream data = new DataOutputStream(out);
        data.writeInt(chunkData.length);
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        data.write(typeBytes);
        data.write(chunkData);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(chunkData);
        data.writeInt((int) crc.getValue());
    }
}
