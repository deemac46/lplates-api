package com.dmc.lplates.config;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final UserDetailsServiceImpl userDetailsService;
    private final JwtAuthFilter jwtAuthFilter;
    private final ServiceTokenFilter serviceTokenFilter;
    private final PasswordEncoder passwordEncoder;
    private final List<String> corsOriginPatterns;

    public SecurityConfig(UserDetailsServiceImpl userDetailsService,
                          JwtAuthFilter jwtAuthFilter,
                          ServiceTokenFilter serviceTokenFilter,
                          PasswordEncoder passwordEncoder,
                          @Value("${app.cors.allowed-origin-patterns:}") String corsOriginPatterns) {
        this.userDetailsService = userDetailsService;
        this.jwtAuthFilter = jwtAuthFilter;
        this.serviceTokenFilter = serviceTokenFilter;
        this.passwordEncoder = passwordEncoder;
        this.corsOriginPatterns = Arrays.stream(corsOriginPatterns.split(","))
                .map(String::trim).filter(pattern -> !pattern.isEmpty()).toList();
    }

    /**
     * Lets browser clients on the configured origins (the Expo web preview) call the API.
     * Phones and server-side callers send no Origin header and never needed this.
     * The payment endpoints are for the web client's server only, so browsers get no access to them.
     */
    private CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration browsers = new CorsConfiguration();
        browsers.setAllowedOriginPatterns(corsOriginPatterns);
        browsers.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        browsers.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept"));
        browsers.setMaxAge(3600L);
        return request -> request.getRequestURI().startsWith(request.getContextPath() + "/internal/")
                ? null : browsers;
    }

    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        if (!corsOriginPatterns.isEmpty()) {
            http.cors(cors -> cors.configurationSource(corsConfigurationSource()));
        }
        http
            .csrf(csrf -> csrf.disable())
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, exception) -> {
                    response.setStatus(401);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write("{\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Authentication is required\"}");
                })
                .accessDeniedHandler((request, response, exception) -> {
                    response.setStatus(403);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write("{\"status\":403,\"error\":\"Forbidden\",\"message\":\"Access is denied\"}");
                }))
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // Public endpoints
                .requestMatchers("/auth/**").permitAll()
                .requestMatchers("/swagger-ui/**", "/v3/api-docs/**").permitAll()
                // Instructor photos are public content and are loaded by browsers without a token.
                .requestMatchers(HttpMethod.GET, "/uploads/**").permitAll()
                // Payment state for the trusted web client only; user JWTs never carry ROLE_SERVICE.
                .requestMatchers("/internal/**").hasRole("SERVICE")
                // Instructors - the public directory is open; other reads need a signed-in user
                .requestMatchers(HttpMethod.GET, "/instructors/public").permitAll()
                .requestMatchers(HttpMethod.GET, "/instructors/all").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PATCH, "/instructors/*").hasAnyRole("ADMIN", "INSTRUCTOR")
                .requestMatchers(HttpMethod.GET, "/instructors/pending").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PATCH, "/instructors/*/approval").hasRole("ADMIN")
                .requestMatchers(HttpMethod.PATCH, "/instructors/*/availability").hasAnyRole("ADMIN", "INSTRUCTOR")
                .requestMatchers(HttpMethod.POST, "/instructors/*/profile-picture").hasAnyRole("ADMIN", "INSTRUCTOR")
                .requestMatchers(HttpMethod.DELETE, "/instructors/*").hasAnyRole("ADMIN", "INSTRUCTOR")
                .requestMatchers(HttpMethod.GET, "/instructors/**").authenticated()
                // Any signed-in user may apply; a learner becomes an instructor account on creation.
                .requestMatchers(HttpMethod.POST, "/instructors/create").authenticated()
                // Instructor accounts may also book as learners; ownership is enforced by the controller.
                .requestMatchers(HttpMethod.POST, "/lessons/create").hasAnyRole("ADMIN", "LEARNER", "INSTRUCTOR")
                .requestMatchers("/lessons/**").authenticated()
                // EDT reads are owner-scoped; assigned instructors perform completion writes
                .requestMatchers(HttpMethod.POST, "/edt/**").hasAnyRole("ADMIN", "INSTRUCTOR")
                .requestMatchers(HttpMethod.PUT, "/edt/**").hasAnyRole("ADMIN", "INSTRUCTOR")
                .requestMatchers(HttpMethod.GET, "/edt/**").hasAnyRole("ADMIN", "LEARNER", "INSTRUCTOR")
                .requestMatchers(HttpMethod.GET, "/pricing/instructor/*").authenticated()
                // Pricing mutations and individual records remain owner/admin-scoped.
                .requestMatchers("/pricing/**").hasAnyRole("ADMIN", "INSTRUCTOR")
                // Users
                .requestMatchers("/users/**").authenticated()
                .anyRequest().authenticated()
            )
            .authenticationProvider(authenticationProvider())
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(serviceTokenFilter, JwtAuthFilter.class);
        return http.build();
    }
}
