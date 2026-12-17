package cl.pedidos360.cupones.cupon;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservaCuponRepository extends JpaRepository<ReservaCupon, UUID> {

    Optional<ReservaCupon> findByOrdenId(UUID ordenId);

    /** Bloqueo pesimista: llamar DESPUES de bloquear la fila del cupon (mismo orden en todo el servicio). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ReservaCupon> findForUpdateByOrdenId(UUID ordenId);

    /** Solo el codigo, sin cargar la entidad (para bloquear primero el cupon al liberar). */
    @Query("select r.codigo from ReservaCupon r where r.ordenId = :ordenId")
    Optional<String> findCodigoByOrdenId(@Param("ordenId") UUID ordenId);
}
