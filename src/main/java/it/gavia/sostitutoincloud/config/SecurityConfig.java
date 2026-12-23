package it.gavia.sostitutoincloud.config;

import lombok.extern.log4j.Log4j2;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.config.Customizer;

@Log4j2
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final DatabaseUserDetailsService databaseUserDetailsService;
    private final JwtAuthFilter jwtAuthFilter;

    public SecurityConfig(DatabaseUserDetailsService databaseUserDetailsService,
                          JwtAuthFilter jwtAuthFilter) {
        this.databaseUserDetailsService = databaseUserDetailsService;
        this.jwtAuthFilter = jwtAuthFilter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(Customizer.withDefaults())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .userDetailsService(databaseUserDetailsService)
            .authorizeHttpRequests(auth -> auth
                // Risorse statiche frontend e index.html — pubbliche, servite da Tomcat/SPA
                .requestMatchers(
                    "/",
                    "/index.html",
                    "/assets/**",
                    "/*.js",
                    "/*.css",
                    "/*.ico",
                    "/*.png",
                    "/*.svg",
                    "/*.json"
                ).permitAll()
                .requestMatchers("/api/public/**").permitAll()
                .requestMatchers("/api/admin/**").hasRole("SUPER_ADMIN")
                // Portale proprietario: solo owner_user. Un tenant_admin riceve 403.
                // L'authority è ROLE_OWNER_USER (DatabaseUserDetailsService.mapRuoloToRole()).
                .requestMatchers("/api/owner/**").hasRole("OWNER_USER")
                // Back-office del tenant: precluso a owner_user, che ha i propri
                // endpoint sotto /api/owner/**. Deve stare PRIMA di /api/** perché in
                // Spring Security vince la prima regola che corrisponde.
                .requestMatchers(
                    "/api/bookings/**",
                    "/api/settlements/**",
                    "/api/documents/**",
                    "/api/cu/**",
                    "/api/owners/**",
                    "/api/properties/**",
                    "/api/f24/**",
                    "/api/users/**",
                    "/api/sdi/**",
                    "/api/dashboard/**",
                    "/api/settings/**",
                    "/api/audit-log/**",
                    "/api/tourist-tax/**",
                    "/api/withholding-ledger/**"
                ).hasAnyRole("TENANT_ADMIN", "PM_USER", "SUPER_ADMIN")
                // Endpoint di supporto ai test (@Profile("local")): sono distruttivi,
                // quindi non basta essere autenticati come fa la regola generica sotto —
                // un owner_user non deve poterli invocare.
                .requestMatchers("/api/test/**").hasAnyRole("TENANT_ADMIN", "SUPER_ADMIN")
                // Canali OTA: anagrafica GLOBALE (canale_ota non ha fk_tenant_id), condivisa da
                // tutti i tenant. Lettura per ogni utente autenticato (menu di prenotazioni e
                // contratti); creazione, modifica e cambio stato solo SUPER_ADMIN, altrimenti un
                // tenant cambierebbe le regole di import di tutti gli altri.
                .requestMatchers(HttpMethod.GET, "/api/canali-ota", "/api/canali-ota/**").authenticated()
                .requestMatchers("/api/canali-ota", "/api/canali-ota/**").hasRole("SUPER_ADMIN")
                .requestMatchers("/api/**").authenticated()
                .anyRequest().permitAll()
            )
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
