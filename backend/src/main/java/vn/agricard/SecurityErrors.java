package vn.agricard;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Api has local handlers; security endpoints need the same safe error contract. */
@RestControllerAdvice(assignableTypes = SecurityApi.class)
public class SecurityErrors {
  @ExceptionHandler(Api.Fault.class)
  ResponseEntity<?> fault(Api.Fault error) {
    return ResponseEntity.status(error.status).body(Map.of("error", error.getMessage()));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ResponseEntity<?> invalid(IllegalArgumentException error) {
    return ResponseEntity.badRequest().body(Map.of("error", "Yêu cầu bảo mật không hợp lệ."));
  }
}
