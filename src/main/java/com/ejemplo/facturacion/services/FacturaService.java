package com.ejemplo.facturacion.services;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import com.ejemplo.facturacion.valueobjects.Articulo;
import com.ejemplo.facturacion.valueobjects.Factura;
import com.ejemplo.facturacion.valueobjects.Orden;

@Service
public class FacturaService {
    private static final Logger log = LoggerFactory.getLogger(FacturaService.class);

    /*
     * Los hilos de Tomcat y los del pool asíncrono leen y escriben este mapa al mismo
     * tiempo, por eso se usa ConcurrentHashMap en lugar de HashMap.
     * Cada factura pasa por tres estados:
     *   - el id no está en el mapa -> la factura no existe
     *   - Optional.empty()         -> la factura se está generando
     *   - Optional.of(factura)     -> la factura ya está lista
     */
    private Map<String, Optional<Factura>> facturas = new ConcurrentHashMap<>();

    // Garantiza ids únicos aunque lleguen dos solicitudes en el mismo milisegundo.
    private final AtomicLong ultimoIdFactura = new AtomicLong();

    /*
     * Referencia al proxy de Spring de este mismo servicio. @Async solo funciona cuando el
     * método se invoca a través del proxy: con this.crearFacturaAsincrona(...) la llamada
     * se ejecutaría de forma síncrona. @Lazy evita la dependencia circular al arrancar.
     */
    @Autowired @Lazy
    private FacturaService autoReferencia;

    public Factura generarFactura(final Orden orden) throws InterruptedException {
        Factura factura = new Factura();

        String idFactura = generarIdFactura();
        facturas.put(idFactura, Optional.empty());

        Thread.sleep(5000);

        BigDecimal subtotal = calcularSubtotal(orden.getArticulos());
        BigDecimal iva = subtotal.multiply(BigDecimal.valueOf(0.16)).setScale(2, RoundingMode.UP);
        BigDecimal total = subtotal.add(iva);

        factura.setId(idFactura);
        factura.setArticulos(orden.getArticulos());
        factura.setSubtotal(subtotal);
        factura.setIva(iva);
        factura.setTotal(total);

        facturas.put(factura.getId(), Optional.of(factura));

        return factura;
    }

    /**
     * Registra la factura como "en proceso", delega su generación a un hilo del pool
     * asíncrono y regresa de inmediato el id para que el cliente consulte su estado.
     */
    public String iniciarFacturaAsincrona(final Orden orden) throws InterruptedException {
        String idFactura = generarIdFactura();
        facturas.put(idFactura, Optional.empty());
        log.info("Factura {} recibida; se generará en segundo plano", idFactura);

        autoReferencia.crearFacturaAsincrona(idFactura, orden);

        return idFactura;
    }

    /**
     * Consulta el estado de una factura generada de forma asíncrona.
     *
     * @return un Optional vacío si la factura aún se está generando, o la factura si ya está lista
     * @throws FacturaNoEncontradaException si no existe una factura con ese id
     */
    public Optional<Factura> obtenerFacturaAsincrona(final String idFactura) {
        Optional<Factura> factura = (idFactura == null) ? null : facturas.get(idFactura);

        if (factura == null) {
            throw new FacturaNoEncontradaException(idFactura);
        }

        return factura;
    }

    /**
     * Genera la factura en un hilo del pool "async-task-" configurado en
     * application.properties y, al terminar, la guarda en el mapa como lista.
     */
    @Async
    public void crearFacturaAsincrona(final String idFactura, final Orden orden) throws InterruptedException {
        log.info("Generando la factura {} en segundo plano", idFactura);

        Thread.sleep(5000);

        try {
            Factura factura = construirFactura(idFactura, orden);
            facturas.put(idFactura, Optional.of(factura));
            log.info("Factura {} generada con total {}", idFactura, factura.getTotal());
        } catch (RuntimeException e) {
            // Si la orden trae datos inválidos, se descarta para que no quede "en proceso" para siempre.
            facturas.remove(idFactura);
            log.error("No se pudo generar la factura {}", idFactura, e);
        }
    }

    // Mismo cálculo que generarFactura (v1), que se dejó sin cambios para no alterar su funcionalidad.
    private Factura construirFactura(final String idFactura, final Orden orden) {
        BigDecimal subtotal = calcularSubtotal(orden.getArticulos());
        BigDecimal iva = subtotal.multiply(BigDecimal.valueOf(0.16)).setScale(2, RoundingMode.UP);
        BigDecimal total = subtotal.add(iva);

        return new Factura(idFactura, orden.getArticulos(), subtotal, iva, total);
    }

    private BigDecimal calcularSubtotal(List<Articulo> articulos) {
        BigDecimal subtotal = BigDecimal.ZERO;

        if (articulos != null) {
            for (final Articulo articulo : articulos) {
                BigDecimal precioUnitario = articulo.getPrecioUnitario();
                BigDecimal cantidad = BigDecimal.valueOf(articulo.getCantidad());
                BigDecimal totalArticulo = precioUnitario.multiply(cantidad);
                subtotal = subtotal.add(totalArticulo);
            }
        }

        return subtotal;
    }

    private String generarIdFactura() {
        long ahora = Instant.now().toEpochMilli();
        return String.valueOf(ultimoIdFactura.updateAndGet(anterior -> Math.max(anterior + 1, ahora)));
    }

    public Map<String, Optional<Factura>> getFacturas() {
        return facturas;
    }

    public void setFacturas(Map<String, Optional<Factura>> facturas) {
        this.facturas = facturas;
    }
}
