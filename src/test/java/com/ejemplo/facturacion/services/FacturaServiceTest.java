package com.ejemplo.facturacion.services;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestClassOrder;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.util.ReflectionTestUtils;

import com.ejemplo.facturacion.valueobjects.Articulo;
import com.ejemplo.facturacion.valueobjects.Factura;
import com.ejemplo.facturacion.valueobjects.Orden;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Pruebas de los cuatro métodos públicos de FacturaService.
 *
 * Las pruebas unitarias crean el servicio con "new", sin Spring, y sustituyen el proxy
 * (autoReferencia) por un simulacro de Mockito. Así cada método se prueba de forma aislada.
 * La última prueba levanta el contexto de Spring para comprobar que @Async realmente
 * ejecuta la generación de la factura en otro hilo.
 *
 * Algunas pruebas tardan unos 5 segundos porque el servicio simula un proceso pesado
 * con Thread.sleep(5000).
 */
@DisplayName("FacturaService")
@TestClassOrder(ClassOrderer.OrderAnnotation.class)
class FacturaServiceTest {

    private FacturaService facturaService;
    private FacturaService proxySimulado;

    @BeforeEach
    void prepararServicio() {
        facturaService = new FacturaService();
        proxySimulado = mock(FacturaService.class);
        ReflectionTestUtils.setField(facturaService, "autoReferencia", proxySimulado);
    }

    @Nested
    @Order(1)
    @DisplayName("generarFactura (v1, síncrona)")
    class GenerarFactura {

        @Test
        @DisplayName("calcula subtotal, IVA y total, y responde hasta que la factura está lista")
        void calculaLaFacturaDeFormaSincrona() throws Exception {
            Orden orden = ordenDeReferencia();

            long inicio = System.nanoTime();
            Factura factura = facturaService.generarFactura(orden);
            long milisegundos = Duration.ofNanos(System.nanoTime() - inicio).toMillis();

            assertNotNull(factura.getId());
            assertSame(orden.getArticulos(), factura.getArticulos());
            assertMonto("32.74", factura.getSubtotal());
            assertMonto("5.24", factura.getIva());
            assertMonto("37.98", factura.getTotal());
            assertTrue(milisegundos >= 4_900,
                    "La v1 debe seguir siendo síncrona (unos 5 s), pero tardó " + milisegundos + " ms");
            assertEquals(Optional.of(factura), facturaService.getFacturas().get(factura.getId()));
        }
    }

    @Nested
    @Order(2)
    @DisplayName("iniciarFacturaAsincrona")
    class IniciarFacturaAsincrona {

        @Test
        @DisplayName("regresa el id de inmediato y deja la factura en proceso")
        void regresaElIdDeInmediato() {
            Orden orden = ordenDeReferencia();

            String idFactura = assertTimeout(Duration.ofSeconds(1),
                    () -> facturaService.iniciarFacturaAsincrona(orden));

            assertNotNull(idFactura);
            assertEquals(Optional.empty(), facturaService.getFacturas().get(idFactura));
        }

        @Test
        @DisplayName("delega la generación al proxy de Spring para que @Async funcione")
        void delegaLaGeneracionAlProxy() throws Exception {
            Orden orden = ordenDeReferencia();

            String idFactura = facturaService.iniciarFacturaAsincrona(orden);

            verify(proxySimulado).crearFacturaAsincrona(idFactura, orden);
            verifyNoMoreInteractions(proxySimulado);
        }

        @Test
        @DisplayName("genera ids únicos aunque lleguen 2000 solicitudes al mismo tiempo")
        void generaIdsUnicosConSolicitudesSimultaneas() throws Exception {
            int totalSolicitudes = 2000;
            Orden orden = ordenDeReferencia();
            Callable<String> solicitud = () -> facturaService.iniciarFacturaAsincrona(orden);
            Set<String> ids = new HashSet<>();

            ExecutorService hilos = Executors.newFixedThreadPool(8);
            try (LogCapturado log = new LogCapturado(false)) {
                for (Future<String> resultado : hilos.invokeAll(Collections.nCopies(totalSolicitudes, solicitud))) {
                    ids.add(resultado.get());
                }
            } finally {
                hilos.shutdownNow();
            }

            assertEquals(totalSolicitudes, ids.size(), "Se repitieron ids");
            assertEquals(totalSolicitudes, facturaService.getFacturas().size(), "Una factura sobrescribió a otra");
        }
    }

    @Nested
    @Order(3)
    @DisplayName("crearFacturaAsincrona")
    class CrearFacturaAsincrona {

        @Test
        @DisplayName("genera la factura y la marca como lista, con el IVA redondeado hacia arriba")
        void generaLaFacturaYLaMarcaComoLista() throws Exception {
            String idFactura = "100";
            facturaService.getFacturas().put(idFactura, Optional.empty());
            // 10.01 x 0.16 = 1.6016: con redondeo hacia arriba el IVA debe ser 1.61 (no 1.60).
            Orden orden = orden(articulo("LIBRETA", 1, "10.01"));

            facturaService.crearFacturaAsincrona(idFactura, orden);

            Factura factura = facturaService.getFacturas().get(idFactura).orElseThrow();
            assertEquals(idFactura, factura.getId());
            assertSame(orden.getArticulos(), factura.getArticulos());
            assertMonto("10.01", factura.getSubtotal());
            assertMonto("1.61", factura.getIva());
            assertMonto("11.62", factura.getTotal());
        }

        @Test
        @DisplayName("descarta la factura y registra el error si la orden trae datos inválidos")
        void descartaLaFacturaConUnaOrdenInvalida() throws Exception {
            String idFactura = "200";
            facturaService.getFacturas().put(idFactura, Optional.empty());
            Orden ordenSinPrecio = orden(articulo("SIN PRECIO", 1, null));

            try (LogCapturado log = new LogCapturado(false)) {
                facturaService.crearFacturaAsincrona(idFactura, ordenSinPrecio);

                assertTrue(log.contiene(Level.ERROR, "No se pudo generar la factura " + idFactura));
            }

            assertFalse(facturaService.getFacturas().containsKey(idFactura),
                    "La factura no debe quedar en proceso para siempre");
            assertThrows(FacturaNoEncontradaException.class,
                    () -> facturaService.obtenerFacturaAsincrona(idFactura));
        }
    }

    @Nested
    @Order(4)
    @DisplayName("obtenerFacturaAsincrona")
    class ObtenerFacturaAsincrona {

        @Test
        @DisplayName("regresa un Optional vacío mientras la factura se genera (el API responde 204)")
        void regresaVacioMientrasSeGenera() {
            facturaService.getFacturas().put("300", Optional.empty());

            assertEquals(Optional.empty(), facturaService.obtenerFacturaAsincrona("300"));
        }

        @Test
        @DisplayName("regresa la factura cuando ya está lista (el API responde 200)")
        void regresaLaFacturaCuandoEstaLista() {
            Factura factura = new Factura("400", List.of(), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE);
            facturaService.getFacturas().put("400", Optional.of(factura));

            assertSame(factura, facturaService.obtenerFacturaAsincrona("400").orElseThrow());
        }

        @Test
        @DisplayName("lanza FacturaNoEncontradaException si el id no existe (el API responde 404)")
        void lanzaExcepcionSiElIdNoExiste() {
            FacturaNoEncontradaException error = assertThrows(FacturaNoEncontradaException.class,
                    () -> facturaService.obtenerFacturaAsincrona("999"));

            assertEquals("No existe una factura con el id 999", error.getMessage());
        }

        @Test
        @DisplayName("lanza FacturaNoEncontradaException si el id es nulo")
        void lanzaExcepcionSiElIdEsNulo() {
            assertThrows(FacturaNoEncontradaException.class,
                    () -> facturaService.obtenerFacturaAsincrona(null));
        }
    }

    @Nested
    @Order(5)
    @SpringBootTest
    @DisplayName("Flujo asíncrono completo con el contexto de Spring")
    class FlujoAsincronoConSpring {

        @Autowired
        private FacturaService servicioDeSpring;

        @Test
        @DisplayName("responde de inmediato y un hilo del pool async-task genera la factura")
        void generaLaFacturaEnOtroHilo() throws Exception {
            Orden orden = ordenDeReferencia();

            try (LogCapturado log = new LogCapturado(true)) {
                long inicio = System.nanoTime();
                String idFactura = servicioDeSpring.iniciarFacturaAsincrona(orden);
                long milisegundos = Duration.ofNanos(System.nanoTime() - inicio).toMillis();

                assertTrue(milisegundos < 1_000, "Debe responder sin esperar los 5 s, pero tardó " + milisegundos + " ms");
                assertEquals(Optional.empty(), servicioDeSpring.obtenerFacturaAsincrona(idFactura));

                Factura factura = await()
                        .atMost(Duration.ofSeconds(10))
                        .pollInterval(Duration.ofMillis(200))
                        .until(() -> servicioDeSpring.obtenerFacturaAsincrona(idFactura), Optional::isPresent)
                        .orElseThrow();

                assertMonto("32.74", factura.getSubtotal());
                assertMonto("5.24", factura.getIva());
                assertMonto("37.98", factura.getTotal());

                String hiloQueRecibio = log.hiloDelMensaje("Factura " + idFactura + " recibida");
                String hiloQueGenero = log.hiloDelMensaje("Generando la factura " + idFactura);
                assertEquals(Thread.currentThread().getName(), hiloQueRecibio);
                assertTrue(hiloQueGenero.startsWith("async-task-"),
                        "La factura debió generarse en el pool async-task, no en " + hiloQueGenero);
            }
        }
    }

    // ------------------------------------------------------------------ utilerías

    // Misma orden que se usa en Postman: 2 x 4.55 + 3 x 7.88 = 32.74; IVA 5.24; total 37.98.
    private static Orden ordenDeReferencia() {
        return orden(articulo("PANTALON", 2, "4.55"), articulo("CAMISA", 3, "7.88"));
    }

    private static Orden orden(Articulo... articulos) {
        return new Orden(1L, "developer", null, List.of(articulos));
    }

    private static Articulo articulo(String producto, long cantidad, String precioUnitario) {
        return new Articulo(producto, cantidad, precioUnitario == null ? null : new BigDecimal(precioUnitario));
    }

    // Compara importes por su valor: para BigDecimal, equals() considera distintos 5.2 y 5.20.
    private static void assertMonto(String esperado, BigDecimal real) {
        assertNotNull(real, "El importe no debe ser nulo");
        assertEquals(0, new BigDecimal(esperado).compareTo(real),
                () -> "Se esperaba " + esperado + " pero se obtuvo " + real);
    }

    /**
     * Captura en memoria los mensajes de log de FacturaService para poder verificarlos.
     * Con mostrarEnConsola en false evita que errores esperados ensucien la salida de las pruebas.
     */
    private static final class LogCapturado implements AutoCloseable {
        private final Logger logger = (Logger) LoggerFactory.getLogger(FacturaService.class);
        private final ListAppender<ILoggingEvent> eventos = new ListAppender<>();
        private final boolean aditivoOriginal = logger.isAdditive();

        LogCapturado(boolean mostrarEnConsola) {
            eventos.start();
            logger.addAppender(eventos);
            logger.setAdditive(mostrarEnConsola);
        }

        boolean contiene(Level nivel, String mensaje) {
            return copiaDeEventos().stream()
                    .anyMatch(evento -> evento.getLevel() == nivel && evento.getFormattedMessage().contains(mensaje));
        }

        String hiloDelMensaje(String mensaje) {
            return copiaDeEventos().stream()
                    .filter(evento -> evento.getFormattedMessage().contains(mensaje))
                    .map(ILoggingEvent::getThreadName)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No se registró el mensaje: " + mensaje));
        }

        // Otros hilos escriben en la lista mientras se lee; el appender sincroniza sobre sí mismo.
        private List<ILoggingEvent> copiaDeEventos() {
            synchronized (eventos) {
                return new ArrayList<>(eventos.list);
            }
        }

        @Override
        public void close() {
            logger.detachAppender(eventos);
            logger.setAdditive(aditivoOriginal);
        }
    }
}
