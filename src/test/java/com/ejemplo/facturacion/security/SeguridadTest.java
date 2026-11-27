package com.ejemplo.facturacion.security;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Date;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestClassOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;

/**
 * Pruebas de la configuración de seguridad (GestionUsuariosConfig y JwtFilter).
 * Cada prueba envía una solicitud HTTP simulada con MockMvc y revisa el código de respuesta.
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Seguridad del API con JWT")
@TestClassOrder(ClassOrderer.OrderAnnotation.class)
class SeguridadTest {

    private static final String ORDEN = """
            {"articulos": [
                {"producto": "PANTALON", "cantidad": 2, "precioUnitario": 4.55},
                {"producto": "CAMISA", "cantidad": 3, "precioUnitario": 7.88}
            ]}""";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Value("${jwt.service.key}")
    private String llaveJwt;

    @Nested
    @Order(1)
    @DisplayName("Rutas públicas")
    class RutasPublicas {

        @Test
        @DisplayName("POST /autenticar con developer/12345 regresa un token JWT (200)")
        void autenticarConCredencialesCorrectas() throws Exception {
            mockMvc.perform(credenciales("developer", "12345"))
                    .andExpect(status().isOk())
                    // Un JWT tiene tres partes separadas por puntos: encabezado, contenido y firma.
                    .andExpect(content().string(matchesPattern("[\\w-]+\\.[\\w-]+\\.[\\w-]+")));
        }

        @Test
        @DisplayName("POST /autenticar con una contraseña incorrecta responde 401")
        void autenticarConContrasenaIncorrecta() throws Exception {
            mockMvc.perform(credenciales("developer", "incorrecta"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Usuario o contraseña incorrectos"));
        }

        @Test
        @DisplayName("POST /autenticar con un usuario inexistente responde 401 con el mismo mensaje")
        void autenticarConUsuarioInexistente() throws Exception {
            mockMvc.perform(credenciales("intruso", "12345"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("Usuario o contraseña incorrectos"));
        }

        @Test
        @DisplayName("GET /actuator/health sin token responde 200 sin mostrar detalles internos")
        void healthEsPublico() throws Exception {
            mockMvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components").doesNotExist());
        }
    }

    @Nested
    @Order(2)
    @DisplayName("Rutas protegidas sin un token válido")
    class SinTokenValido {

        @Test
        @DisplayName("POST /v1/factura sin token responde 401 y pide un token Bearer")
        void v1SinToken() throws Exception {
            mockMvc.perform(orden("/v1/factura"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        }

        @Test
        @DisplayName("POST /v2/factura sin token responde 401")
        void v2SinToken() throws Exception {
            mockMvc.perform(orden("/v2/factura"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("GET /v2/factura/{id} sin token responde 401")
        void consultaV2SinToken() throws Exception {
            mockMvc.perform(get("/v2/factura/1"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Un token mal formado responde 401, no 500")
        void tokenMalFormado() throws Exception {
            mockMvc.perform(orden("/v2/factura").header(HttpHeaders.AUTHORIZATION, "Bearer token-invalido"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Un token vencido responde 401, no 500")
        void tokenVencido() throws Exception {
            Date haceDosHoras = new Date(System.currentTimeMillis() - 2 * 60 * 60 * 1000);
            Date haceUnaHora = new Date(System.currentTimeMillis() - 60 * 60 * 1000);
            String tokenVencido = Jwts.builder()
                    .subject("developer")
                    .issuedAt(haceDosHoras)
                    .expiration(haceUnaHora)
                    .signWith(llave(llaveJwt))
                    .compact();

            mockMvc.perform(orden("/v2/factura").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenVencido))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Un token firmado con otra llave responde 401")
        void tokenConFirmaDeOtraLlave() throws Exception {
            String tokenFalsificado = Jwts.builder()
                    .subject("developer")
                    .expiration(new Date(System.currentTimeMillis() + 60 * 60 * 1000))
                    .signWith(Jwts.SIG.HS256.key().build())
                    .compact();

            mockMvc.perform(orden("/v2/factura").header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFalsificado))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Usuario y contraseña por HTTP Basic ya no dan acceso: responde 401")
        void httpBasicNoDaAcceso() throws Exception {
            mockMvc.perform(orden("/v2/factura").with(httpBasic("developer", "12345")))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @Order(3)
    @DisplayName("Rutas protegidas con un token válido")
    class ConTokenValido {

        @Test
        @DisplayName("POST /v1/factura con token responde 201 Created")
        void v1ConToken() throws Exception {
            mockMvc.perform(orden("/v1/factura").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.total").value(37.98));
        }

        @Test
        @DisplayName("POST /v2/factura con token responde 202 Accepted")
        void v2ConToken() throws Exception {
            mockMvc.perform(orden("/v2/factura").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isAccepted())
                    .andExpect(header().exists(HttpHeaders.LOCATION));
        }

        @Test
        @DisplayName("GET /v2/factura/999 con token responde 404 Not Found")
        void consultaV2InexistenteConToken() throws Exception {
            mockMvc.perform(get("/v2/factura/999").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @Order(4)
    @DisplayName("Autorización")
    class Autorizacion {

        @Test
        @DisplayName("Un usuario autenticado sin la autoridad facturar recibe 403 Forbidden")
        void usuarioSinAutoridadFacturar() throws Exception {
            mockMvc.perform(orden("/v2/factura").with(user("consulta").authorities(new SimpleGrantedAuthority("consultar"))))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("Las rutas no declaradas, como la consola de H2, se niegan aunque haya token")
        void rutasNoDeclaradasSeNiegan() throws Exception {
            mockMvc.perform(get("/h2-console").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isForbidden());
        }
    }

    // ------------------------------------------------------------------ utilerías

    private MockHttpServletRequestBuilder credenciales(String usuario, String contrasena) {
        return post("/autenticar")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"usuario\": \"" + usuario + "\", \"contraseña\": \"" + contrasena + "\"}");
    }

    private MockHttpServletRequestBuilder orden(String ruta) {
        return post(ruta).contentType(MediaType.APPLICATION_JSON).content(ORDEN);
    }

    private String bearer() {
        return "Bearer " + jwtService.generarToken("developer");
    }

    private static SecretKey llave(String llaveBase64) {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(llaveBase64));
    }
}
