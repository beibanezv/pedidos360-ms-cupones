package cl.pedidos360.cupones.cupon;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reserva atomica de UN uso por orden.
 *
 * Orden de bloqueos en TODAS las rutas (evita ciclos): primero la fila del
 * cupon (findParaCanjeByCodigo, PESSIMISTIC_WRITE) y despues la reserva.
 * Como el cupon serializa, al tomar la reserva en la misma transaccion ya se
 * ven los commits previos: misma orden+codigo concurrente = la segunda
 * encuentra la reserva ACTIVA y responde igual sin contar de nuevo.
 *
 * Limite de huerfanos: si el caller cae despues de reservar y antes de
 * registrar la orden, no llega stock.liberado ni orden.registrada: la
 * reserva queda ACTIVA consumiendo 1 uso hasta el DELETE de rollback (o un
 * stock.liberado si el stock si se reservo). A proposito NO hay barrido por
 * tiempo: liberar por antiguedad soltaria reservas pagadas/en curso.
 * Maximo dano: 1 uso por orden huerfana, recuperable con el DELETE.
 */
@Service
public class CuponReservaService {

    public record Resultado(String codigo, int descuentoPct) {
    }

    private final CuponRepository cupones;
    private final ReservaCuponRepository reservas;

    public CuponReservaService(CuponRepository cupones, ReservaCuponRepository reservas) {
        this.cupones = cupones;
        this.reservas = reservas;
    }

    @Transactional
    public Resultado reservar(UUID ordenId, String codigoSolicitado) {
        String codigo = codigoSolicitado.trim().toUpperCase(Locale.ROOT);
        Cupon cupon = cupones.findParaCanjeByCodigo(codigo)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "cupon no existe"));

        // Canje historico previo (orden antigua via orden.registrada): ese uso
        // ya conto; crear/reactivar la reserva sin incrementarlo otra vez.
        boolean historico = cupones.existeCanjeHistorico(ordenId);

        Optional<ReservaCupon> existente = reservas.findForUpdateByOrdenId(ordenId);
        if (existente.isPresent()) {
            ReservaCupon reserva = existente.get();
            if (reserva.isActiva()) {
                if (!reserva.getCodigo().equals(codigo)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "la orden ya tiene reserva con otro cupon");
                }
                return new Resultado(codigo, cupon.getDescuentoPct()); // idempotente
            }
            if (!historico) {
                validarCanjeable(cupon);
                cupon.registrarCanje();
            }
            reserva.reactivar(codigo);
            return new Resultado(codigo, cupon.getDescuentoPct());
        }

        if (!historico) {
            validarCanjeable(cupon);
            cupon.registrarCanje();
        }
        reservas.save(new ReservaCupon(ordenId, codigo));
        return new Resultado(codigo, cupon.getDescuentoPct());
    }

    /** Rollback idempotente: sin reserva o ya liberada = no-op. Libera UNA sola vez. */
    @Transactional
    public void liberar(UUID ordenId) {
        Optional<String> codigo = reservas.findCodigoByOrdenId(ordenId);
        if (codigo.isEmpty()) return;

        // Cupon primero (mismo orden de bloqueo que reservar), reserva despues.
        Optional<Cupon> cupon = cupones.findParaCanjeByCodigo(codigo.get());
        ReservaCupon reserva = reservas.findForUpdateByOrdenId(ordenId).orElse(null);
        if (reserva == null || !reserva.isActiva()) return;

        cupon.ifPresent(Cupon::liberarUso);
        reserva.liberar();
    }

    @Transactional(readOnly = true)
    public boolean reservaActivaPara(UUID ordenId, String codigo) {
        return reservas.findByOrdenId(ordenId)
            .filter(ReservaCupon::isActiva)
            .map(r -> r.getCodigo().equals(codigo.trim().toUpperCase(Locale.ROOT)))
            .orElse(false);
    }

    private static void validarCanjeable(Cupon cupon) {
        String motivo = cupon.motivoNoCanjeable(Instant.now());
        if (motivo != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "cupon no canjeable (" + motivo + "): " + cupon.getCodigo());
        }
    }
}
