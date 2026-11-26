package com.ejemplo.facturacion.controllers;

import java.net.URI;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.ejemplo.facturacion.services.FacturaNoEncontradaException;
import com.ejemplo.facturacion.services.FacturaService;
import com.ejemplo.facturacion.valueobjects.Factura;
import com.ejemplo.facturacion.valueobjects.Orden;

@RestController
public class FacturacionV2Controller {
    // Segundos que se sugiere esperar al cliente antes de consultar la factura.
    private static final String SEGUNDOS_PARA_CONSULTAR = "5";

    @Autowired FacturaService facturaService;

    /**
     * Responde de inmediato 202 Accepted: la orden fue aceptada, pero la factura aún no
     * está lista. El encabezado Location indica dónde consultarla y Retry-After cuántos
     * segundos conviene esperar antes de hacerlo.
     */
    @PostMapping("/v2/factura")
    public ResponseEntity<String> calcularFactura(@RequestBody Orden orden) throws InterruptedException {
        String idFactura = facturaService.iniciarFacturaAsincrona(orden);

        URI ubicacion = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{idFactura}")
                .buildAndExpand(idFactura)
                .toUri();

        return ResponseEntity.accepted()
                .location(ubicacion)
                .header(HttpHeaders.RETRY_AFTER, SEGUNDOS_PARA_CONSULTAR)
                .body(idFactura);
    }

    /**
     * 200 OK con la factura si ya se generó, 204 No Content si aún se está generando
     * y 404 Not Found si el id no existe.
     */
    @GetMapping("/v2/factura/{idFactura}")
    public ResponseEntity<Factura> buscarFactura(@PathVariable String idFactura) {
        try {
            Optional<Factura> factura = facturaService.obtenerFacturaAsincrona(idFactura);

            return factura.map(ResponseEntity::ok)
                    .orElseGet(() -> ResponseEntity.noContent().build());
        } catch (FacturaNoEncontradaException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
