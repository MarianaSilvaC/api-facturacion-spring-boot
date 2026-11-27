package com.ejemplo.facturacion.security;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class JwtFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(JwtFilter.class);
    private static final String PREFIJO_TOKEN_JW_STRING = "Bearer ";
    private static final String NOMBRE_ENCABEZADO_AUTORIZACION = "Authorization";

    @Autowired private JwtService jwtService;
    @Autowired private ApplicationContext contextoAplicacion;

    private JPADetalleUsuariosService getJPADetalleUsuariosService() {
        return contextoAplicacion.getBean(JPADetalleUsuariosService.class);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String encabezadoAutorizacion = request.getHeader(NOMBRE_ENCABEZADO_AUTORIZACION);

        if (encabezadoAutorizacion != null && encabezadoAutorizacion.startsWith(PREFIJO_TOKEN_JW_STRING)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = encabezadoAutorizacion.substring(PREFIJO_TOKEN_JW_STRING.length());

            try {
                autenticarConToken(token, request);
            } catch (JwtException | IllegalArgumentException | UsernameNotFoundException e) {
                /*
                 * Token vencido, con la firma alterada, mal formado o de un usuario que ya no existe.
                 * La solicitud continúa sin autenticar: si la ruta está protegida, Spring Security
                 * responde 401 Unauthorized en lugar de un error 500 del servidor.
                 */
                log.warn("Token JWT rechazado en {}: {}", request.getRequestURI(), e.getMessage());
            }
        }

        filterChain.doFilter(request, response);
    }

    private void autenticarConToken(String token, HttpServletRequest request) {
        String nombreUsuario = jwtService.extraerNombreUsuario(token);
        UserDetails detallesUsuario = getJPADetalleUsuariosService().loadUserByUsername(nombreUsuario);

        if (jwtService.validarToken(token, detallesUsuario)) {
            UsernamePasswordAuthenticationToken tokenAutenticado = new UsernamePasswordAuthenticationToken(detallesUsuario,
                    null, detallesUsuario.getAuthorities());
            tokenAutenticado.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(tokenAutenticado);
        }
    }
}
