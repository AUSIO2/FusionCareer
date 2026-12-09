package com.fusioncareer.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.beans.factory.annotation.Value;
import com.fusioncareer.adminai.AdminAiProperties;

/**
 * 全局跨域及 Web 拦截器配置
 *
 * @author Xiong Heng
 */
@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final UploadProperties uploadProperties;
    private final ResumeFileAccessInterceptor resumeFileAccessInterceptor;
    private final AdminAiProperties adminAiProperties;
    @Value("${admin-ai.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
    private String adminAllowedOrigins;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(resumeFileAccessInterceptor).addPathPatterns("/files/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        for (String path : new String[]{"/admin/ai/**", "/admin/access/**", "/admin/change-sets/**"}) {
            registry.addMapping(path)
                    .allowedOrigins(java.util.Arrays.stream(adminAllowedOrigins.split(","))
                            .map(String::trim).filter(value -> !value.isEmpty()).toArray(String[]::new))
                    .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                    .allowedHeaders("Fusion-Token", "Content-Type", "Idempotency-Key")
                    .allowCredentials(true).maxAge(3600);
        }
        if (adminAiProperties.isEnabled()) registry.addMapping("/admin/**")
                .allowedOrigins(java.util.Arrays.stream(adminAllowedOrigins.split(","))
                        .map(String::trim).filter(value -> !value.isEmpty()).toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("Fusion-Token", "Content-Type", "Idempotency-Key")
                .allowCredentials(true).maxAge(3600);
        registry.addMapping("/**")
                .allowedOriginPatterns("*") // 允许所有来源
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true) // 允许携带 Cookie
                .maxAge(3600); // 预检请求的有效期
    }

    /**
     * 保留旧文件地址；上面的拦截器限制为文件所有者或超级管理员。
     * 例如：http://localhost:8080/files/resumes/1/2026-05-03/abc.pdf
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/files/**")
                .addResourceLocations("file:" + uploadProperties.getBaseDir() + "/");
    }
}
