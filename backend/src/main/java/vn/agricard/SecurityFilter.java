package vn.agricard;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bounded per-IP windows; never trust arbitrary X-Forwarded-For from the client. */
@Component
public class SecurityFilter extends OncePerRequestFilter {
  private record Window(long start, int count) {}

  private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

  @Override
  protected void doFilterInternal(HttpServletRequest r, HttpServletResponse s, FilterChain chain)
      throws ServletException, IOException {
    s.setHeader("Referrer-Policy", "no-referrer");
    s.setHeader("X-Frame-Options", "DENY");
    if (r.isSecure()) s.setHeader("Strict-Transport-Security", "max-age=31536000");
    if (r.getRequestURI().startsWith("/api/") && r.getContentLengthLong() > 350000) {
      reject(s, 413, "Yêu cầu quá lớn.");
      return;
    }
    String path = r.getRequestURI();
    if (r.getMethod().equals("POST")
        && (path.endsWith("/login") || path.startsWith("/api/security/"))) {
      long now = System.currentTimeMillis();
      windows.entrySet().removeIf(e -> now - e.getValue().start > 60000);
      if (windows.size() > 10000) {
        reject(s, 429, "Vui lòng thử lại sau.");
        return;
      }
      var w =
          windows.compute(
              r.getRemoteAddr() + path,
              (k, v) ->
                  v == null || now - v.start > 60000
                      ? new Window(now, 1)
                      : new Window(v.start, v.count + 1));
      if (w.count > 15) {
        s.setHeader("Retry-After", "60");
        reject(s, 429, "Quá nhiều yêu cầu. Thử lại sau một phút.");
        return;
      }
    }
    chain.doFilter(r, s);
  }

  private void reject(HttpServletResponse s, int code, String message) throws IOException {
    s.setStatus(code);
    s.setContentType("application/json;charset=UTF-8");
    s.getWriter().write("{\"error\":\"" + message + "\"}");
  }
}
