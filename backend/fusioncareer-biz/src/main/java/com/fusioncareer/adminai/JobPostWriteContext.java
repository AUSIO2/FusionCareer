package com.fusioncareer.adminai;

import java.util.function.Supplier;

/** Server-only domain context. Never populated from HTTP headers or model arguments. */
public final class JobPostWriteContext {
  private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

  private JobPostWriteContext() {}

  public static <T> T trusted(long actor, String origin, Long changeSetId, Supplier<T> work) {
    Context previous = CURRENT.get();
    CURRENT.set(new Context(actor, origin, changeSetId));
    try {
      return work.get();
    } finally {
      if (previous == null) CURRENT.remove();
      else CURRENT.set(previous);
    }
  }

  public static boolean active() {
    return CURRENT.get() != null;
  }

  public static Long actor() {
    return active() ? CURRENT.get().actor() : null;
  }

  public static String origin() {
    return active() ? CURRENT.get().origin() : null;
  }

  public static Long changeSetId() {
    return active() ? CURRENT.get().changeSetId() : null;
  }

  private record Context(long actor, String origin, Long changeSetId) {}
}
