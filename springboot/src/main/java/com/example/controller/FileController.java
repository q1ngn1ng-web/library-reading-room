package com.example.controller;

import com.example.common.Result;
import com.example.service.AvatarFileService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * 头像文件的上传与下载。
 * 下载只按完整文件名返回、只返回图片类型，并且禁止浏览器嗅探类型；
 * 它对外公开（img 标签发请求时带不了令牌头），所以不能留下任何能探测服务器文件的口子。
 */
@RestController
@RequestMapping("/files")
public class FileController {

    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "gif", "image/gif");

    @Resource
    private AvatarFileService avatarFileService;

    /**
     * 上传头像，返回可访问的相对路径 /files/{文件名}
     */
    @PostMapping("/upload")
    public Result upload(@RequestParam("file") MultipartFile file) {
        return Result.success(avatarFileService.store(file));
    }

    /**
     * 按完整文件名取回图片；名字不合规、不是图片类型或文件不存在，一律 404 且响应体为空
     */
    @GetMapping("/{name}")
    public ResponseEntity<FileSystemResource> download(@PathVariable String name) {
        Path path = avatarFileService.find(name);
        MediaType type = contentTypeOf(name);
        if (path == null || type == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(type)
                .header("X-Content-Type-Options", "nosniff")
                .header("Cache-Control", "public, max-age=86400")
                .body(new FileSystemResource(path));
    }

    private static MediaType contentTypeOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        String type = IMAGE_TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return type == null ? null : MediaType.parseMediaType(type);
    }
}
