package com.fusioncareer.config;

import com.fusioncareer.adminai.AdminAiProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Administrative writes require the explicit token header, never ambient cookies alone. */
@Component
public class AdminWriteOriginFilter extends OncePerRequestFilter {
  private final AdminAiProperties properties;
  private final Set<String> allowedOrigins;

  public AdminWriteOriginFilter(
      AdminAiProperties properties,
      @Value("${admin-ai.allowed-origins:http://localhost:5173,http://127.0.0.1:5173}")
          String origins) {
    this.properties = properties;
    this.allowedOrigins =
        Arrays.stream(origins.split(","))
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI();
    boolean protectedDomain =
        properties.isEnabled()
            || path.startsWith("/admin/ai/")
            || path.startsWith("/admin/access/")
            || path.startsWith("/admin/change-sets");
    return !protectedDomain
        || !path.startsWith("/admin/")
        || Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String token = request.getHeader("Fusion-Token");
    String origin = request.getHeader("Origin");
    if (token == null || token.isBlank() || origin != null && !allowedOrigins.contains(origin)) {
      response.setStatus(403);
      response.setContentType(MediaType.APPLICATION_JSON_VALUE);
      response.setCharacterEncoding("UTF-8");
      response
          .getWriter()
          .write(
              "{\"code\":403,\"message\":\"ADMIN_WRITE_ORIGIN_OR_TOKEN_REQUIRED\",\"data\":null}");
      return;
    }
    chain.doFilter(request, response);
  }
}
