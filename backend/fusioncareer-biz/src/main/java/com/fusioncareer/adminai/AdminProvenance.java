package com.fusioncareer.adminai;

import java.util.Map;
import java.util.function.Supplier;

/** Trusted service metadata, never populated from model tool arguments. */
public final class AdminProvenance {
  private static final ThreadLocal<Map<String, Object>> CURRENT = new ThreadLocal<>();

  private AdminProvenance() {}

  public static Map<String, Object> current() {
    var value = CURRENT.get();
    return value == null ? Map.of() : value;
  }

  public static <T> T with(Map<String, Object> metadata, Supplier<T> work) {
    var old = CURRENT.get();
    CURRENT.set(Map.copyOf(metadata));
    try {
      return work.get();
    } finally {
      if (old == null) CURRENT.remove();
      else CURRENT.set(old);
    }
  }
}
