package com.example.exception;

import com.example.common.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import javax.servlet.http.HttpServletRequest;

@ControllerAdvice(basePackages="com.example.controller")
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    //统一异常处理@ExceptionHandler,主要用于Exception
    @ExceptionHandler(Exception.class)
    @ResponseBody
    public Result error(HttpServletRequest request, Exception e){
        log.error("异常信息：",e);
        return Result.error("系统异常，请稍后再试");
    }

    @ExceptionHandler(CustomException.class)
    @ResponseBody
    public Result customError(HttpServletRequest request, CustomException e){
        return Result.error(e.getMsg());
    }

    /** 认证失效：返回 HTTP 401 + code "401"（前端据此统一登出跳转；区别于 200 业务错误） */
    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<Result> unauthorized(HttpServletRequest request, UnauthorizedException e) {
        log.warn("认证失败: {} {}", request.getMethod(), request.getRequestURI());
        Result result = Result.error(e.getMessage());
        result.setCode("401");
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(result);
    }

    /** 请求体字段校验失败（@Valid）：返回第一条校验消息，而非"系统异常" */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseBody
    public Result validError(HttpServletRequest request, MethodArgumentNotValidException e){
        String msg = e.getBindingResult().getFieldErrors().isEmpty()
                ? "参数校验失败"
                : e.getBindingResult().getFieldErrors().get(0).getDefaultMessage();
        return Result.error(msg);
    }

    /** 缺少必填请求参数（如登录的 key）：友好提示 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseBody
    public Result missingParam(HttpServletRequest request, MissingServletRequestParameterException e){
        return Result.error("缺少必填参数：" + e.getParameterName());
    }

    /** 请求体不是合法 JSON，或字段类型对不上：这是客户端的错误，不该报成"系统异常"，也不必打堆栈 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseBody
    public Result unreadableBody(HttpServletRequest request, HttpMessageNotReadableException e){
        log.warn("请求体无法解析: {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
        return Result.error("请求体格式不正确");
    }

    /**
     * 上传超过大小限制。按项目约定返回 200 + 业务错误码，前端上传组件的成功回调里能直接提示 msg。
     * 需要开启 spring.servlet.multipart.resolve-lazily，让解析发生在进入控制器之后，这里才接得到。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseBody
    public Result uploadTooLarge(HttpServletRequest request, MaxUploadSizeExceededException e){
        return Result.error("文件大小超过限制，最大 2MB");
    }

    @ExceptionHandler(MultipartException.class)
    @ResponseBody
    public Result multipartError(HttpServletRequest request, MultipartException e){
        log.warn("上传内容无法解析: {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
        return Result.error("上传内容无法解析，请重新选择文件");
    }
}
