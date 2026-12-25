package dev.trackyard.account;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** Decides which requests are allowed. */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http, Accounts accounts) throws Exception {
        return http
                .addFilterBefore(new AuthFilter(accounts), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(allow -> allow
                        // Follow-up steps of requests that were already checked. Live updates need ASYNC.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.FORWARD, DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/team").hasAuthority("USER")
                        .requestMatchers("/api/team/**").hasAuthority("OWNER")
                        .requestMatchers("/api/**").authenticated()
                        // The dashboard's files, and health checks. Metrics are on another, private port.
                        .anyRequest().permitAll())
                // Stops other websites from sending requests with the visitor's cookie.
                // API keys aren't sent by browsers on their own, so they don't need it.
                .csrf(csrf -> csrf.spa()
                        .ignoringRequestMatchers(request -> request.getHeader("Authorization") != null))
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) -> {
                    response.setStatus(401);
                    response.setContentType("application/problem+json");
                    response.getWriter().write("""
                            {"status":401,"title":"Unauthorized","detail":"Log in, or send a valid API key"}""");
                }))
                // Sessions are in our own table, so they survive a restart. This stops Spring from
                // starting its own. Don't set SessionCreationPolicy.STATELESS here: with it, Spring
                // takes every request for a new login and replaces the CSRF token each time, so
                // requests that overlap get refused.
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** Accounts checks passwords itself. Without this, Spring Boot would create a user of its own. */
    @Bean
    UserDetailsService noOtherUsers() {
        return name -> {
            throw new UsernameNotFoundException(name);
        };
    }
}
