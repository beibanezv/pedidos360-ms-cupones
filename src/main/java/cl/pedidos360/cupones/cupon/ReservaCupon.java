package cl.pedidos360.cupones.cupon;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Reserva de UN uso de un cupon para UNA orden (PK = ordenId).
 * ACTIVA ya conto el uso en Cupon.usosActuales; LIBERADA lo devolvio una
 * sola vez. Se conserva la fila liberada (tombstone) para que reintentos y
 * liberaciones repetidas sean no-op y para poder reactivar la misma orden.
 * El codigo es snapshot al momento de reservar.
 */
@Entity
@Table(name = "cupon_reservas")
public class ReservaCupon {

    public enum Estado { ACTIVA, LIBERADA }

    @Id
    @Column(name = "orden_id")
    private UUID ordenId;

    @Column(nullable = false)
    private String codigo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Estado estado = Estado.ACTIVA;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant liberadaAt;

    protected ReservaCupon() {
    }

    public ReservaCupon(UUID ordenId, String codigo) {
        this.ordenId = ordenId;
        this.codigo = codigo.toUpperCase();
        this.createdAt = Instant.now();
    }

    public boolean isActiva() {
        return estado == Estado.ACTIVA;
    }

    /** Solo ACTIVA -> LIBERADA; repetir no cambia nada. */
    public void liberar() {
        if (isActiva()) {
            estado = Estado.LIBERADA;
            liberadaAt = Instant.now();
        }
    }

    public void reactivar(String nuevoCodigo) {
        this.codigo = nuevoCodigo.toUpperCase();
        this.estado = Estado.ACTIVA;
        this.liberadaAt = null;
    }

    public UUID getOrdenId() { return ordenId; }
    public String getCodigo() { return codigo; }
    public Estado getEstado() { return estado; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLiberadaAt() { return liberadaAt; }
}
