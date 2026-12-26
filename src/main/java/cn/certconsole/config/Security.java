package cn.certconsole.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class Security {
  /** 启动时散列管理员密码，拒绝空密码或过短密码。 */
  @Bean
  public InMemoryUserDetailsManager users(@Value("${CERT_ADMIN_PASSWORD}") String password) {
    if (password.isBlank()
        || password.length() < 16
        || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
      throw new IllegalArgumentException("管理员密码至少16个字符且不超过72字节");
    return new InMemoryUserDetailsManager(
        User.withUsername("admin")
            .password("{bcrypt}" + new BCryptPasswordEncoder(12).encode(password))
            .roles("ADMIN")
            .build());
  }

  /** 静态登录页允许匿名访问，写操作始终要求会话 CSRF 令牌。 */
  @Bean
  public SecurityFilterChain chain(HttpSecurity http) throws Exception {
    return http.authorizeHttpRequests(
            a ->
                a.requestMatchers("/", "/index.html", "/assets/**", "/api/session")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .requestCache(c -> c.disable())
        .formLogin(
            f ->
                f.loginPage("/")
                    .loginProcessingUrl("/login")
                    .successHandler((r, s, u) -> s.setStatus(204))
                    .failureHandler((r, s, e) -> s.setStatus(401))
                    .permitAll())
        .logout(l -> l.logoutSuccessHandler((r, s, u) -> s.setStatus(204)))
        .exceptionHandling(e -> e.authenticationEntryPoint((r, s, x) -> s.setStatus(401)))
        .headers(
            h ->
                h.contentSecurityPolicy(
                    c ->
                        c.policyDirectives(
                            "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")))
        .build();
  }
}
