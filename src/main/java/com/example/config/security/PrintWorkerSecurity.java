package com.example.config.security;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
@Configuration
public class PrintWorkerSecurity {
    /** Machine-only bearer API: never accepts browser session cookies. Each method validates its worker token. */
    @Bean @Order(1)
    SecurityFilterChain printWorkerChain(HttpSecurity http)throws Exception{
        return http.securityMatcher("/api/print-worker/**")
            .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(c->c.disable()).cors(c->c.disable()).requestCache(c->c.disable())
            .authorizeHttpRequests(a->a.anyRequest().permitAll())
            .headers(h->h.cacheControl(c->{})).build();
    }
}
