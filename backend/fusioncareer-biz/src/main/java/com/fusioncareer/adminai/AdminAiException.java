package com.fusioncareer.adminai;

public class AdminAiException extends RuntimeException {
  public final int status;
  public final String reason;

  public AdminAiException(int status, String reason, String message) {
    super(message);
    this.status = status;
    this.reason = reason;
  }

  public static AdminAiException forbidden() {
    return new AdminAiException(403, "FORBIDDEN", "管理权限不足或授权已失效");
  }

  public static AdminAiException conflict(String reason) {
    return new AdminAiException(409, reason, "数据或操作前提已变化，请刷新后重新确认");
  }

  public static AdminAiException invalid(String reason) {
    return new AdminAiException(422, reason, "请求参数不符合管理接口契约");
  }
}
