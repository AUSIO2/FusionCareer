package com.fusioncareer.exception;

import com.fusioncareer.common.R;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.exception.NotRoleException;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.multipart.MultipartException;


/**
 * 全局异常处理 (进阶规范版)
 *
 * @author Xiong Heng
 */
@Slf4j
@RequiredArgsConstructor
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private final Environment environment;

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            @NonNull Exception e, @Nullable Object body, @NonNull HttpHeaders headers, @NonNull HttpStatusCode status, @NonNull WebRequest request) {
        if (status.is5xxServerError()) {
            log.error("系统内部错误(Spring), Status={}", status.value(), e);
            return new ResponseEntity<>(R.failed(ResultCode.INTERNAL_SERVER_ERROR), headers, status);
        }

        log.warn("请求处理失败(Spring), Status={}, Type={}", status.value(), e.getClass().getSimpleName());
        R<Void> customBody = new R<>(status.value(), resolveMessage(status.value()), null);
        return new ResponseEntity<>(customBody, headers, status);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            @NonNull MethodArgumentNotValidException ex, @NonNull HttpHeaders headers, @NonNull HttpStatusCode status, @NonNull WebRequest request) {
        String errorMsg = "参数错误";
        if (ex.getBindingResult().hasErrors() && !ex.getBindingResult().getAllErrors().isEmpty()) {
            errorMsg = ex.getBindingResult().getAllErrors().get(0).getDefaultMessage();
        }
        log.warn("请求参数错误: {}", errorMsg);
        R<Void> customBody = R.validateFailed("参数错误: " + errorMsg);
        return new ResponseEntity<>(customBody, headers, status);
    }

    /**
     * 捕获业务异常 (ServiceException)
     */
    @ExceptionHandler(ServiceException.class)
    public R<Void> handleServiceException(ServiceException e, HttpServletResponse response) {
        response.setStatus(resolveHttpStatus(e.getCode()));
        log.warn("业务异常: code={}, msg={}", e.getCode(), e.getMessage());
        return new R<>(e.getCode(), e.getMessage(), null);
    }

    /** Malformed multipart headers must be a client error, including on GET requests. */
    @ExceptionHandler(MultipartException.class)
    public R<Void> handleMultipartException(
            MultipartException readError,
            HttpServletResponse updateResponse) {
        updateResponse.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        log.warn("无效 multipart 请求: {}", readError.getClass().getSimpleName());
        return R.validateFailed("multipart 请求格式无效");
    }

    /**
     * 捕获未登录异常 (NotLoginException)
     */
    @ExceptionHandler(NotLoginException.class)
    public R<Void> handleNotLoginException(NotLoginException e, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        log.warn("鉴权失败 - 未登录: type={}, msg={}", e.getType(), e.getMessage());
        return new R<>(ResultCode.USER_NOT_LOGGED_IN.getCode(), e.getMessage(), null);
    }

    /**
     * 捕获无角色异常 (NotRoleException)
     */
    @ExceptionHandler(NotRoleException.class)
    public R<Void> handleNotRoleException(NotRoleException e, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        log.warn("鉴权失败 - 缺少角色: role={}", e.getRole());
        return new R<>(ResultCode.FORBIDDEN.getCode(), "缺少角色: " + e.getRole(), null);
    }

    /**
     * 捕获无权限异常 (NotPermissionException)
     */
    @ExceptionHandler(NotPermissionException.class)
    public R<Void> handleNotPermissionException(NotPermissionException e, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        log.warn("鉴权失败 - 缺少权限: permission={}", e.getPermission());
        return new R<>(ResultCode.FORBIDDEN.getCode(), "缺少权限: " + e.getPermission(), null);
    }

    /**
     * 兜底异常
     */
    @ExceptionHandler(Exception.class)
    public R<Void> handleException(Exception e, HttpServletResponse response) {
        log.error("系统内部错误", e);

        // 原始异常
        int httpStatus = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        String errorMessage = String.format("System Error (%s): %s", e.getClass().getSimpleName(), e.getMessage());
        response.setStatus(httpStatus);

        // 判断当前是否处于 'dev' 或 'test' 环境
        boolean isDev = environment.acceptsProfiles(Profiles.of("dev", "test"));
        if (isDev) {
            return new R<>(ResultCode.INTERNAL_SERVER_ERROR.getCode(), errorMessage, null);
        } else {
            return R.failed(ResultCode.INTERNAL_SERVER_ERROR);
        }
    }

    private int resolveHttpStatus(int code) {
        return switch (code) {
            case 400, 401, 403, 404, 409, 429, 500 -> code;
            default -> HttpServletResponse.SC_OK;
        };
    }

    private String resolveMessage(int status) {
        return switch (status) {
            case 400 -> ResultCode.VALIDATE_FAILED.getMessage();
            case 401 -> ResultCode.USER_NOT_LOGGED_IN.getMessage();
            case 403 -> ResultCode.FORBIDDEN.getMessage();
            case 404 -> ResultCode.NOT_FOUND.getMessage();
            case 409 -> ResultCode.CONFLICT.getMessage();
            default -> "请求处理失败";
        };
    }
}
