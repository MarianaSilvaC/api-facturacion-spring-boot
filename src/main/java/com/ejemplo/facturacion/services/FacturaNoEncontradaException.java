package com.ejemplo.facturacion.services;

/**
 * Indica que se consultó una factura con un id que no existe.
 */
public class FacturaNoEncontradaException extends RuntimeException {

    public FacturaNoEncontradaException(String idFactura) {
        super("No existe una factura con el id " + idFactura);
    }
}
