package com.fusioncareer.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fusioncareer.exception.ResultCode;
import com.fusioncareer.exception.ServiceException;

/**
 * Strict contract for the Fudan v3 OAuth2 userInfo endpoint.
 *
 * <p>Only root-level fields observed from the real v3 endpoint are accepted.
 * Unknown fields are ignored for forward compatibility, but aliases and nested
 * wrappers never participate in identity or profile mapping.</p>
 */
public record FudanV3UserInfo(
        String userId,
        String userName,
        String mobile,
        String email,
        String userType,
        String sessionId,
        String department) {

    public static FudanV3UserInfo parse(JsonNode readRoot) {
        if (readRoot == null || !readRoot.isObject()) {
            throw invalid("UIS userInfo 必须是 JSON 对象");
        }
        String readUserId = readRequiredText(readRoot, "user_id");
        return new FudanV3UserInfo(
                readUserId,
                readOptionalText(readRoot, "user_name"),
                readOptionalText(readRoot, "mobile"),
                readOptionalText(readRoot, "email"),
                readOptionalText(readRoot, "user_type"),
                readOptionalText(readRoot, "sessionId"),
                readOptionalText(readRoot, "department"));
    }

    private static String readRequiredText(JsonNode readRoot, String readField) {
        String readValue = readOptionalText(readRoot, readField);
        if (readValue == null) {
            throw invalid("UIS userInfo 缺少必需字段 " + readField);
        }
        return readValue;
    }

    private static String readOptionalText(JsonNode readRoot, String readField) {
        JsonNode readValue = readRoot.get(readField);
        if (readValue == null || readValue.isNull()) return null;
        if (!readValue.isTextual()) {
            throw invalid("UIS userInfo 字段类型错误 " + readField);
        }
        String readText = readValue.asText().strip();
        if (readText.isEmpty()
                || "null".equalsIgnoreCase(readText)
                || "undefined".equalsIgnoreCase(readText)) {
            return null;
        }
        return readText;
    }

    private static ServiceException invalid(String readMessage) {
        return ServiceException.of(ResultCode.VALIDATE_FAILED, readMessage);
    }
}
