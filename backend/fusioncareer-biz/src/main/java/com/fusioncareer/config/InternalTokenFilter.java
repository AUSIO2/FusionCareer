package com.fusioncareer.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import com.fusioncareer.adminai.AdminAiProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Component
@RequiredArgsConstructor
public class InternalTokenFilter extends OncePerRequestFilter {

    private static final String TOKEN_HEADER = "X-Internal-Token";

    private final InternalServiceProperties readProperties;
    private final AdminAiProperties adminAiProperties;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest readRequest) {
        return !readRequest.getRequestURI().startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest readRequest,
            HttpServletResponse updateResponse,
            FilterChain updateChain) throws ServletException, IOException {
        boolean adminTool = readRequest.getRequestURI().startsWith("/internal/admin-ai/");
        String readExpected = adminTool ? adminAiProperties.getServiceToken() : readProperties.getToken();
        String readActual = readRequest.getHeader(adminTool ? "X-Admin-AI-Service-Token" : TOKEN_HEADER);
        if (readExpected == null || readExpected.isBlank()) {
            writeError(updateResponse, 503, "internal service token is not configured");
            return;
        }
        if (readActual == null || !MessageDigest.isEqual(
                readExpected.getBytes(StandardCharsets.UTF_8),
                readActual.getBytes(StandardCharsets.UTF_8))) {
            writeError(updateResponse, 403, "invalid internal service token");
            return;
        }
        String path = readRequest.getRequestURI();
        boolean write = !"GET".equals(readRequest.getMethod()) && !"HEAD".equals(readRequest.getMethod());
        boolean privileged = "DELETE".equals(readRequest.getMethod()) && path.startsWith("/internal/job-post/")
                || write && (path.equals("/internal/user") || path.startsWith("/internal/user/"));
        if (adminAiProperties.isEnabled() && privileged) {
            String maintenance = readProperties.getMaintenanceToken();
            String actual = readRequest.getHeader("X-Maintenance-Token");
            if (maintenance == null || maintenance.isBlank() || actual == null || !MessageDigest.isEqual(
                    maintenance.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8))) {
                writeError(updateResponse, 403, "maintenance credential required");
                return;
            }
        }
        updateChain.doFilter(readRequest, updateResponse);
    }

    private void writeError(
            HttpServletResponse updateResponse,
            int updateStatus,
            String updateMessage) throws IOException {
        updateResponse.setStatus(updateStatus);
        updateResponse.setContentType(MediaType.APPLICATION_JSON_VALUE);
        updateResponse.setCharacterEncoding(StandardCharsets.UTF_8.name());
        updateResponse.getWriter().write(
                "{\"code\":" + updateStatus + ",\"message\":\"" + updateMessage
                        + "\",\"data\":null}");
    }
}
