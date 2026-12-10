package vn.agricard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Only the exact admin origin may call the cloud API from a browser. */
@Configuration
public class WebCors implements WebMvcConfigurer {
  private final String origin;

  public WebCors(@Value("${AGRI_WEB_ORIGIN:}") String origin) {
    this.origin = origin;
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    if (!origin.isBlank())
      registry.addMapping("/api/**")
          .allowedOrigins(origin)
          .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
          .allowedHeaders("Authorization", "Content-Type")
          .allowCredentials(false)
          .maxAge(3600);
  }
}
