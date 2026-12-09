package com.fusioncareer.adminai;

import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class AdminAiExceptionHandler {
  @ExceptionHandler(AdminAiException.class)
  public ResponseEntity<?> handle(AdminAiException error) {
    return ResponseEntity.status(error.status)
        .body(
            Map.of(
                "code",
                error.status,
                "message",
                error.getMessage(),
                "data",
                Map.of("reason", error.reason)));
  }
}
