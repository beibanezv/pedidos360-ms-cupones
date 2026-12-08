package cl.pedidos360.cupones.cupon;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CuponRepository extends JpaRepository<Cupon, UUID> {
    Optional<Cupon> findByCodigo(String codigo);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Cupon> findParaCanjeByCodigo(String codigo);

    @Modifying
    @Query(value = "insert into cupon_canjes (orden_id) values (:ordenId) on conflict do nothing", nativeQuery = true)
    int registrarOrden(UUID ordenId);

    List<Cupon> findByActivoTrueAndExpiraEnNotNull();
}
