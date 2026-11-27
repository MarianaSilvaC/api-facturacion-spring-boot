package com.ejemplo.facturacion.config;

import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.ejemplo.facturacion.security.JwtFilter;

import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class GestionUsuariosConfig {
    // Autoridad que data.sql asigna al usuario developer y que se exige para generar facturas.
    private static final String AUTORIDAD_FACTURAR = "facturar";

    @Bean
    public PasswordEncoder passwordEncoder() throws NoSuchAlgorithmException {
        SecureRandom s = SecureRandom.getInstanceStrong();
        return new BCryptPasswordEncoder(4, s);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtFilter jwtFilter)
            throws Exception {

        // El token viaja en el encabezado Authorization y no en una cookie, por lo que el
        // ataque CSRF no aplica a esta API.
        http.csrf(csrf -> csrf.disable());

        // Sin sesiones en el servidor: cada solicitud se autentica con su propio token.
        http.sessionManagement(sesion -> sesion.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        http.authorizeHttpRequests(c -> c
                // Públicos: obtener el token y revisar el estado del servicio.
                .requestMatchers(HttpMethod.POST, "/autenticar").permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                // Spring Boot usa /error para escribir las respuestas de error (400, 401, 404...).
                .requestMatchers("/error").permitAll()
                // Protegidos: solo con un token válido de un usuario con la autoridad "facturar".
                .requestMatchers("/v1/**", "/v2/**").hasAuthority(AUTORIDAD_FACTURAR)
                // Cualquier otra ruta se niega hasta que se autorice de forma explícita.
                .anyRequest().denyAll());

        // Sin token (o con uno inválido) se responde 401 Unauthorized, indicando que se espera
        // un token Bearer, en lugar de la ventana de usuario y contraseña de HTTP Basic.
        http.exceptionHandling(e -> e.authenticationEntryPoint((request, response, excepcion) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
        }));

        // El filtro JWT se ejecuta antes del filtro de usuario y contraseña de Spring Security.
        http.addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /*
     * JwtFilter es un @Component, por lo que Spring Boot también lo registraría como filtro
     * general del servidor, fuera de Spring Security. Se desactiva ese registro para que solo
     * se ejecute dentro de la cadena de seguridad configurada arriba.
     */
    @Bean
    public FilterRegistrationBean<JwtFilter> registroJwtFilter(JwtFilter jwtFilter) {
        FilterRegistrationBean<JwtFilter> registro = new FilterRegistrationBean<>(jwtFilter);
        registro.setEnabled(false);
        return registro;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }
}
