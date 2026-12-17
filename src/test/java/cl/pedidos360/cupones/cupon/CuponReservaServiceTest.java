package cl.pedidos360.cupones.cupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class CuponReservaServiceTest {

    @Mock CuponRepository cupones;
    @Mock ReservaCuponRepository reservas;

    CuponReservaService servicio;
    final UUID ordenId = UUID.randomUUID();

    @BeforeEach
    void setup() {
        servicio = new CuponReservaService(cupones, reservas);
        lenient().when(cupones.existeCanjeHistorico(any())).thenReturn(false);
        lenient().when(reservas.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private Cupon cuponConUsos(String codigo, int usosMaximos, int usosActuales) {
        Cupon c = new Cupon(codigo, 10, usosMaximos, null);
        for (int i = 0; i < usosActuales; i++) c.registrarCanje();
        return c;
    }

    private void reservaExistente(ReservaCupon reserva) {
        lenient().when(reservas.findForUpdateByOrdenId(ordenId)).thenReturn(Optional.of(reserva));
    }

    @Test
    void reservar_nuevo_incrementaUsosYpersisteReservaActiva() {
        Cupon c = cuponConUsos("COD10", 5, 0);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));

        var r = servicio.reservar(ordenId, "cod10");

        assertThat(r.codigo()).isEqualTo("COD10");
        assertThat(r.descuentoPct()).isEqualTo(10);
        assertThat(c.getUsosActuales()).isEqualTo(1);
        ArgumentCaptor<ReservaCupon> captor = ArgumentCaptor.forClass(ReservaCupon.class);
        verify(reservas).save(captor.capture());
        assertThat(captor.getValue().getOrdenId()).isEqualTo(ordenId);
        assertThat(captor.getValue().getCodigo()).isEqualTo("COD10");
        assertThat(captor.getValue().isActiva()).isTrue();
    }

    @Test
    void reservar_repetidoMismoCodigo_esIdempotente_sinDobleConteo() {
        Cupon c = cuponConUsos("COD10", 5, 1);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        reservaExistente(new ReservaCupon(ordenId, "COD10"));

        var r = servicio.reservar(ordenId, "COD10");

        assertThat(r.descuentoPct()).isEqualTo(10);
        assertThat(c.getUsosActuales()).isEqualTo(1);
        verify(reservas, never()).save(any());
    }

    @Test
    void reservar_activaConOtroCodigo_retorna409() {
        Cupon c = cuponConUsos("OTRO", 5, 0);
        when(cupones.findParaCanjeByCodigo("OTRO")).thenReturn(Optional.of(c));
        reservaExistente(new ReservaCupon(ordenId, "COD10"));

        assertThatThrownBy(() -> servicio.reservar(ordenId, "OTRO"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
            .isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(c.getUsosActuales()).isZero();
        verify(reservas, never()).save(any());
    }

    @Test
    void reservar_agotado_retorna409SinReservar() {
        Cupon c = cuponConUsos("COD10", 1, 1);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));

        assertThatThrownBy(() -> servicio.reservar(ordenId, "COD10"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
            .isEqualTo(HttpStatus.CONFLICT.value());
        verify(reservas, never()).save(any());
    }

    @Test
    void reservar_inexistente_retorna404() {
        when(cupones.findParaCanjeByCodigo("NADA")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.reservar(ordenId, "NADA"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting(e -> ((ResponseStatusException) e).getStatusCode().value())
            .isEqualTo(HttpStatus.NOT_FOUND.value());
    }

    @Test
    void reservar_liberada_reactivaYvuelveAContar() {
        Cupon c = cuponConUsos("COD10", 5, 0);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        ReservaCupon previa = new ReservaCupon(ordenId, "COD10");
        previa.liberar();
        reservaExistente(previa);

        servicio.reservar(ordenId, "COD10");

        assertThat(c.getUsosActuales()).isEqualTo(1);
        assertThat(previa.isActiva()).isTrue();
        assertThat(previa.getLiberadaAt()).isNull();
    }

    @Test
    void reservar_liberadaConOtroCodigo_actualizaCodigoYcuentaEnElNuevo() {
        Cupon c = cuponConUsos("NUEVO", 5, 0);
        when(cupones.findParaCanjeByCodigo("NUEVO")).thenReturn(Optional.of(c));
        ReservaCupon previa = new ReservaCupon(ordenId, "VIEJO");
        previa.liberar();
        reservaExistente(previa);

        servicio.reservar(ordenId, "NUEVO");

        assertThat(c.getUsosActuales()).isEqualTo(1);
        assertThat(previa.getCodigo()).isEqualTo("NUEVO");
        assertThat(previa.isActiva()).isTrue();
    }

    @Test
    void reservar_conCanjeHistoricoPrevio_noCuentaDosVeces() {
        // Orden antigua: ya contada vía orden.registrada sin reserva nueva.
        Cupon c = cuponConUsos("COD10", 5, 1);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        when(cupones.existeCanjeHistorico(ordenId)).thenReturn(true);

        var r = servicio.reservar(ordenId, "COD10");

        assertThat(r.codigo()).isEqualTo("COD10");
        assertThat(c.getUsosActuales()).isEqualTo(1);
        verify(reservas).save(any(ReservaCupon.class));
    }

    @Test
    void liberar_activa_decrementaUsosUnaSolaVez() {
        Cupon c = cuponConUsos("COD10", 5, 2);
        when(reservas.findCodigoByOrdenId(ordenId)).thenReturn(Optional.of("COD10"));
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        ReservaCupon previa = new ReservaCupon(ordenId, "COD10");
        reservaExistente(previa);

        servicio.liberar(ordenId);

        assertThat(c.getUsosActuales()).isEqualTo(1);
        assertThat(previa.isActiva()).isFalse();
        assertThat(previa.getLiberadaAt()).isNotNull();
    }

    @Test
    void liberar_yaLiberada_esNoOpSinDecrementar() {
        Cupon c = cuponConUsos("COD10", 5, 1);
        when(reservas.findCodigoByOrdenId(ordenId)).thenReturn(Optional.of("COD10"));
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        ReservaCupon previa = new ReservaCupon(ordenId, "COD10");
        previa.liberar();
        reservaExistente(previa);

        servicio.liberar(ordenId);
        servicio.liberar(ordenId);

        assertThat(c.getUsosActuales()).isEqualTo(1);
    }

    @Test
    void liberar_sinReserva_esNoOp() {
        // findCodigoByOrdenId sin stub: Mockito devuelve Optional.empty.
        servicio.liberar(ordenId);

        verify(cupones, never()).findParaCanjeByCodigo(any());
    }

    @Test
    void reservaActivaPara_soloActivaYMismoCodigo() {
        ReservaCupon activa = new ReservaCupon(ordenId, "COD10");
        when(reservas.findByOrdenId(ordenId)).thenReturn(Optional.of(activa));
        assertThat(servicio.reservaActivaPara(ordenId, "cod10")).isTrue();
        assertThat(servicio.reservaActivaPara(ordenId, "OTRO")).isFalse();

        ReservaCupon liberada = new ReservaCupon(ordenId, "COD10");
        liberada.liberar();
        when(reservas.findByOrdenId(ordenId)).thenReturn(Optional.of(liberada));
        assertThat(servicio.reservaActivaPara(ordenId, "COD10")).isFalse();
    }
}
