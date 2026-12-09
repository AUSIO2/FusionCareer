package com.fusioncareer.adminai;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fusioncareer.service.ChangeSnapshotCipher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class AdminStore {
  public final JdbcTemplate jdbc;
  private final ObjectMapper mapper;
  private final ChangeSnapshotCipher cipher;
  public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  public long id() {
    return IdWorker.getId();
  }

  public Map<String, Object> one(String sql, Object... args) {
    var rows = jdbc.queryForList(sql, args);
    return rows.isEmpty() ? null : rows.get(0);
  }

  public Map<String, Object> required(String sql, Object... args) {
    var r = one(sql, args);
    if (r == null) throw new AdminAiException(404, "NOT_FOUND", "记录不存在或不可见");
    return r;
  }

  public String json(Object x) {
    try {
      return mapper.writeValueAsString(x);
    } catch (Exception e) {
      throw AdminAiException.invalid("INVALID_JSON");
    }
  }

  public Map<String, Object> map(Object x) {
    try {
      if (x == null) return new LinkedHashMap<>();
      return mapper.readValue(x.toString(), new TypeReference<>() {});
    } catch (Exception e) {
      throw AdminAiException.invalid("INVALID_JSON");
    }
  }

  public List<Map<String, Object>> maps(Object x) {
    if (x == null) return new ArrayList<>();
    return mapper.convertValue(x, new TypeReference<>() {});
  }

  public String hash(Object x) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(json(sorted(x)).getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private Object sorted(Object x) {
    if (x instanceof Map<?, ?> m) {
      var r = new TreeMap<String, Object>();
      m.forEach((k, v) -> r.put(k.toString(), sorted(v)));
      return r;
    }
    if (x instanceof Collection<?> c) return c.stream().map(this::sorted).toList();
    return x;
  }

  public String encrypt(String aad, Object x) {
    var r = cipher.encryptSnapshot(x, "admin-ai:" + aad);
    return json(
        Map.of(
            "keyVersion",
            r.keyVersion(),
            "payload",
            Base64.getEncoder().encodeToString(r.payload())));
  }

  public Map<String, Object> decrypt(String aad, Object x) {
    var r = map(x);
    return cipher.decryptSnapshot(
        Base64.getDecoder().decode(r.get("payload").toString()),
        Short.parseShort(r.get("keyVersion").toString()),
        "admin-ai:" + aad);
  }

  public static long number(Object x) {
    if (x == null) throw AdminAiException.invalid("MISSING_NUMBER");
    try {
      return Long.parseLong(x.toString());
    } catch (Exception e) {
      throw AdminAiException.invalid("INVALID_NUMBER");
    }
  }

  public static String text(Object x) {
    return x == null ? "" : x.toString();
  }

  public static String requiredText(Object x, int max) {
    String v = text(x).trim();
    if (v.isEmpty() || v.length() > max) throw AdminAiException.invalid("INVALID_TEXT");
    return v;
  }

  public static Instant instant(Object x) {
    if (x instanceof java.sql.Timestamp t) return t.toInstant();
    if (x instanceof LocalDateTime t) return t.toInstant(ZoneOffset.UTC);
    return Instant.parse(x.toString());
  }

  public void fields(Map<String, Object> body, String... allowed) {
    var set = Set.of(allowed);
    if (body.keySet().stream().anyMatch(k -> !set.contains(k)))
      throw AdminAiException.invalid("UNKNOWN_FIELD");
  }

  public Map<String, Object> page(List<?> rows, long total, int page, int size) {
    return Map.of("items", rows, "total", total, "page", page, "size", size);
  }

  public static Map<String, Object> publicJob(Map<String, Object> row) {
    var out = new LinkedHashMap<String, Object>();
    for (var e : row.entrySet()) {
      if (Set.of(
              "internal_compensation",
              "contact_name",
              "contact_info",
              "internal_remark",
              "created_by",
              "recycle_reason",
              "recycled_at")
          .contains(e.getKey())) continue;
      Object v = e.getValue();
      if (v instanceof java.sql.Timestamp t) v = t.toInstant().toString();
      else if (v instanceof java.sql.Date d) v = d.toLocalDate().toString();
      else if (v instanceof LocalDate || v instanceof LocalDateTime) v = v.toString();
      if (Set.of("id", "version").contains(e.getKey())) v = text(v);
      String[] parts = e.getKey().split("_");
      var key = new StringBuilder(parts[0]);
      for (int i = 1; i < parts.length; i++)
        key.append(Character.toUpperCase(parts[i].charAt(0))).append(parts[i].substring(1));
      out.put(key.toString(), v);
    }
    out.put("jobId", text(row.get("id")));
    return out;
  }
}
