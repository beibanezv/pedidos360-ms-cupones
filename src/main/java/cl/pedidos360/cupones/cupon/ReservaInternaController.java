package cl.pedidos360.cupones.cupon;

import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Contrato INTERNO servicio-a-servicio (checkout -> cupones). El gateway NO
 * debe publicar /cupones/interno/**: solo red interna. La autorizacion es el
 * header X-P360-Cupon-Internal contra CUPONES_INTERNAL_TOKEN, comparada en
 * tiempo constante y con fallo cerrado si la variable no esta configurada.
 * Los roles JWT publicos (Cliente/Admin) NO habilitan estos endpoints.
 */
@RestController
@RequestMapping("/cupones/interno/reservas")
public class ReservaInternaController {

    static final String HEADER_TOKEN = "X-P360-Cupon-Internal";

    private final CuponReservaService reservas;
    private final String tokenEsperado;

    public ReservaInternaController(CuponReservaService reservas,
            @Value("${cupones.internal-token:}") String tokenEsperado) {
        this.reservas = reservas;
        this.tokenEsperado = tokenEsperado;
    }

    @PostMapping
    public Map<String, Object> reservar(
            @RequestHeader(value = HEADER_TOKEN, required = false) String provisto,
            @Valid @RequestBody ReservarCuponRequest req) {
        validarToken(provisto);
        CuponReservaService.Resultado r = reservas.reservar(req.ordenId(), req.codigo());
        return Map.of("codigo", r.codigo(), "descuentoPct", r.descuentoPct());
    }

    /** Rollback idempotente: libera la reserva de la orden si existe; si no, no-op 204. */
    @DeleteMapping("/{ordenId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void liberar(
            @RequestHeader(value = HEADER_TOKEN, required = false) String provisto,
            @PathVariable UUID ordenId) {
        validarToken(provisto);
        reservas.liberar(ordenId);
    }

    private void validarToken(String provisto) {
        if (!tokenValido(tokenEsperado, provisto)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "token interno invalido");
        }
    }

    /** Fallo cerrado: sin token configurado (null/blanco) nada valida, ni el header vacio. */
    static boolean tokenValido(String esperado, String provisto) {
        if (esperado == null || esperado.isBlank() || provisto == null) return false;
        return MessageDigest.isEqual(
            esperado.getBytes(StandardCharsets.UTF_8),
            provisto.getBytes(StandardCharsets.UTF_8));
    }
}
