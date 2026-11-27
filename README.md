# API de facturación con Spring Boot

API REST que genera facturas a partir de una orden de compra. Este proyecto parte de un código base y lo mejora para que sea **eficiente, seguro, de alta calidad y listo para su despliegue**. Se desarrolló como solución del reto *Mejoramiento de un API para hacerla segura, eficiente, con alta calidad y lista para su despliegue* (The Learning Gate | Tecnológico de Monterrey).

| Mejora | Qué se hizo |
|---|---|
| Desempeño | Nueva versión asíncrona (`/v2/factura`): responde en milisegundos con `202 Accepted` y la factura se genera en segundo plano. |
| Calidad | Pruebas automatizadas con JUnit 5, Mockito y Awaitility: 28 pruebas, todas exitosas. |
| Seguridad | Autenticación con tokens JWT y autorización por autoridad en `GestionUsuariosConfig`. |
| Despliegue | *Scripts* de inicio y fin en `bin/`, con bitácora y apagado ordenado, para Linux, macOS y Windows. |

## Tecnologías

- Java 21 y Spring Boot 3.4.1 (Spring Web, Spring Security, Spring Data JPA y Actuator)
- JJWT 0.12.6 para generar y validar los tokens JWT
- Base de datos H2 en memoria
- JUnit 5, Mockito, Awaitility y MockMvc para las pruebas
- Maven para compilar y empaquetar

## Requisitos

- **JDK 21.** Si tienes varias versiones instaladas, define `JAVA_HOME` con la ruta del JDK 21.
- **Maven 3.9 o superior.** También puedes usar el Maven Wrapper incluido: `./mvnw` en Linux y macOS, o `mvnw.cmd` en Windows.

## Compilar y probar

```bash
mvn clean package
```

El comando compila el código, ejecuta las 28 pruebas y, solo si todas pasan, genera el archivo ejecutable `target/facturacion-0.0.1-SNAPSHOT.jar`. Para ejecutar únicamente las pruebas:

```bash
mvn test
```

## Ejecutar el servicio

### Con los scripts de `bin/` (recomendado)

| Sistema | Iniciar | Detener |
|---|---|---|
| Linux y macOS | `bin/iniciar.sh [puerto]` | `bin/detener.sh` |
| Windows | `bin\iniciar.cmd [puerto]` | `bin\detener.cmd` |

El puerto es opcional; por omisión se usa el **8080**. Por ejemplo, `bin/iniciar.sh 8081` inicia el servicio en `http://localhost:8081`.

- **Iniciar** evita levantar una segunda instancia, arranca el servicio en segundo plano, guarda su PID en `facturacion.pid` y espera a que Spring Boot termine de arrancar.
- **Detener** solicita un apagado ordenado (`SIGTERM` en Linux y macOS, Ctrl+C en Windows): el servicio termina las solicitudes en curso antes de cerrarse. Si no se detiene en 40 segundos, se fuerza su cierre.
- **Bitácora:** `logs/facturacion.log`. En cada inicio, la bitácora anterior se renombra con la fecha y la hora, y se conservan las 10 más recientes.
- En Git Bash para Windows, los *scripts* `.sh` usan automáticamente la versión de PowerShell.

Variables de entorno opcionales:

| Variable | Uso |
|---|---|
| `JAVA_HOME` | JDK que se usará. Si no se define, se usa el comando `java` del `PATH`. |
| `JAVA_OPTS` | Opciones de la JVM, por ejemplo `-Xms256m -Xmx512m`. |
| `JWT_SERVICE_KEY` | Llave para firmar los tokens, en Base64 y de al menos 256 bits; se puede generar con `openssl rand -base64 48`. **Obligatoria en producción.** |
| `APP_JAR` | Ruta del *jar*, si no está en `target/`. |

### Sin scripts

```bash
java -jar target/facturacion-0.0.1-SNAPSHOT.jar --server.port=8081
```

## Endpoints

| Método | Ruta | Acceso | Respuestas |
|---|---|---|---|
| `POST` | `/autenticar` | Público | `200` con el token JWT · `401` si las credenciales son incorrectas |
| `GET` | `/actuator/health` | Público | `200` con `{"status":"UP"}`; con un token válido incluye los detalles de la base de datos y del disco |
| `POST` | `/v1/factura` | Token | `201` con la factura (versión síncrona: tarda unos 5 segundos) |
| `POST` | `/v2/factura` | Token | `202` con el id de la factura y los encabezados `Location` y `Retry-After` |
| `GET` | `/v2/factura/{id}` | Token | `200` con la factura · `204` si aún se está generando · `404` si el id no existe |

Las rutas protegidas responden `401 Unauthorized` sin un token válido (ausente, vencido, alterado o mal formado) y `403 Forbidden` si el usuario no tiene la autoridad `facturar`. Cualquier ruta que no aparezca en la tabla se niega.

### Credenciales de desarrollo

| Usuario | Contraseña | Autoridad |
|---|---|---|
| `developer` | `12345` | `facturar` |

El usuario se carga desde `src/main/resources/data.sql`, con la contraseña cifrada con BCrypt. Los tokens vencen una hora después de emitirse.

## Ejemplo de uso

Con el servicio iniciado en el puerto 8081 (Linux, macOS o Git Bash):

```bash
# 1. Obtener el token
TOKEN=$(curl -s -X POST http://localhost:8081/autenticar \
  -H "Content-Type: application/json" \
  -d '{"usuario": "developer", "contraseña": "12345"}')

# 2. Solicitar una factura a la v2: responde 202 de inmediato
curl -i -X POST http://localhost:8081/v2/factura \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"articulos": [
        {"producto": "PANTALON", "cantidad": 2, "precioUnitario": 4.55},
        {"producto": "CAMISA", "cantidad": 3, "precioUnitario": 7.88}
      ]}'

# 3. Consultar la factura con el id del encabezado Location:
#    204 mientras se genera; después de unos 5 segundos, 200 con subtotal 32.74, IVA 5.24 y total 37.98
curl -i http://localhost:8081/v2/factura/ID_DE_LA_FACTURA \
  -H "Authorization: Bearer $TOKEN"
```

En Windows, la consola puede alterar la «ñ» de `contraseña` al enviarla en línea; en ese caso, usa la colección de Postman o guarda el JSON en un archivo UTF-8 y envíalo con `--data-binary @credenciales.json`.

### Colección de Postman

El archivo `postman/Facturacion.postman_collection.json` contiene todas las peticiones, incluidas las que deben fallar (sin token, con un token inválido o con una contraseña incorrecta).

1. Importa el archivo en Postman. La variable `baseUrl` apunta a `http://localhost:8081`.
2. Ejecuta **Autenticar (developer/12345)**: guarda el token en la variable `token`, que usan las demás peticiones.
3. Si usas Postman en el navegador, selecciona el **Desktop Agent** para que pueda llegar a `localhost`.

## Pruebas

| Clase | Pruebas | Qué cubre |
|---|---|---|
| `FacturaServiceTest` | 11 | Los cuatro métodos públicos de `FacturaService` (`generarFactura`, `iniciarFacturaAsincrona`, `crearFacturaAsincrona` y `obtenerFacturaAsincrona`) y el flujo asíncrono completo con Spring, incluido que la factura se genere en un hilo del *pool* `async-task-`. |
| `SeguridadTest` | 16 | Rutas públicas y protegidas, tokens vencidos, alterados y mal formados, HTTP Basic deshabilitado y autorización por autoridad (403). |
| `FacturacionApplicationTests` | 1 | Que el contexto de Spring se cargue correctamente. |

## Estructura del proyecto

```text
.
├── bin/                         Scripts de inicio y fin (.sh, .cmd y .ps1)
├── postman/                     Colección de Postman para pruebas manuales
├── src/main/java/com/ejemplo/facturacion/
│   ├── config/                  GestionUsuariosConfig: reglas de seguridad
│   ├── controllers/             /autenticar, /v1/factura y /v2/factura
│   ├── entities/                Entidad Usuario (JPA)
│   ├── repositories/            Acceso a los usuarios en H2
│   ├── security/                Filtro y servicio JWT, carga de usuarios
│   ├── services/                FacturaService: generación síncrona y asíncrona
│   └── valueobjects/            Orden, Artículo, Factura, Credenciales y Dirección
├── src/main/resources/
│   ├── application.properties   Configuración (pool asíncrono, seguridad, apagado ordenado)
│   └── data.sql                 Usuario inicial
└── src/test/java/...            Pruebas automatizadas
```

## Configuración relevante

| Propiedad | Valor | Para qué sirve |
|---|---|---|
| `spring.task.execution.pool.*` | 5 hilos base, 10 máximo, cola de 100 | *Pool* de hilos que genera las facturas de la v2 |
| `server.shutdown` | `graceful` | Al detener el servicio, termina las solicitudes en curso (hasta 30 s) |
| `management.endpoint.health.show-details` | `when-authorized` | Oculta los detalles internos del estado a quien no tiene token |
| `jwt.service.key` | `${JWT_SERVICE_KEY:...}` | Llave de los tokens; toma la variable de entorno si existe |

## Notas para producción

- Define `JWT_SERVICE_KEY` con una llave nueva y secreta: la llave por omisión es pública en este repositorio y solo sirve para desarrollo.
- La base de datos H2 vive en memoria: los usuarios se vuelven a cargar y las facturas se pierden al reiniciar el servicio. En producción debe usarse una base de datos persistente.
- En un servidor Linux, conviene registrar el servicio en systemd para que se inicie con el sistema y se reinicie si falla.
