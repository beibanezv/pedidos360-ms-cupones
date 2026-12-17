package cl.pedidos360.cupones.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cl.pedidos360.cupones.cupon.Cupon;
import cl.pedidos360.cupones.cupon.CuponRepository;
import cl.pedidos360.cupones.cupon.CuponReservaService;
import com.rabbitmq.client.Channel;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Eventos de stock/pago por la misma cola: liberacion una sola vez en el
 * servicio (aqui se verifica el despacho), y orden.registrada sin doble
 * conteo cuando la orden ya reservo su cupon.
 */
@ExtendWith(MockitoExtension.class)
class StockEventosConsumerTest {
  static { System.setProperty("p360.retry.espera-ms", "0"); }

    @Mock CuponRepository cupones;
    @Mock CuponReservaService reservas;
    @Mock Channel channel;

    CuponConsumer consumer;
    final UUID ordenId = UUID.randomUUID();

    @BeforeEach
    void setup() {
        consumer = new CuponConsumer(cupones, reservas, TransactionOperations.withoutTransaction());
    }

    private Message mensaje(String routingKey, String json) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setReceivedRoutingKey(routingKey);
        return new Message(json.getBytes(StandardCharsets.UTF_8), props);
    }

    @Test
    void stockLiberado_cancelada_liberaReserva() throws Exception {
        consumer.onEvento(mensaje("stock.liberado",
                "{\"ordenId\":\"" + ordenId + "\",\"motivo\":\"CANCELADA\"}"), channel, 1L);

        verify(reservas).liberar(ordenId);
        verify(channel).basicAck(1L, false);
    }

    @Test
    void stockLiberado_expirada_liberaReserva() throws Exception {
        consumer.onEvento(mensaje("stock.liberado",
                "{\"ordenId\":\"" + ordenId + "\",\"motivo\":\"EXPIRADA\"}"), channel, 2L);

        verify(reservas).liberar(ordenId);
        verify(channel).basicAck(2L, false);
    }

    @Test
    void stockLiberado_otroMotivo_mantieneReserva() throws Exception {
        consumer.onEvento(mensaje("stock.liberado",
                "{\"ordenId\":\"" + ordenId + "\",\"motivo\":\"DEVUELTA\"}"), channel, 3L);

        verify(reservas, never()).liberar(any());
        verify(channel).basicAck(3L, false);
    }

    @Test
    void stockRechazado_liberaReserva() throws Exception {
        consumer.onEvento(mensaje("stock.rechazado",
                "{\"ordenId\":\"" + ordenId + "\"}"), channel, 4L);

        verify(reservas).liberar(ordenId);
        verify(channel).basicAck(4L, false);
    }

    @Test
    void pagoRechazadoReintentable_mantieneReserva() throws Exception {
        consumer.onEvento(mensaje("pago.rechazado",
                "{\"ordenId\":\"" + ordenId + "\",\"reintentable\":true}"), channel, 5L);

        verify(reservas, never()).liberar(any());
        verify(channel).basicAck(5L, false);
    }

    @Test
    void ordenRegistrada_yaReservada_noCuentaDosVecesNiExigeCupo() throws Exception {
        // Cupon agotado por la propia reserva: aun asi ACK sin contar de nuevo.
        Cupon c = new Cupon("COD10", 10, 1, null);
        c.registrarCanje();
        when(cupones.registrarOrden(ordenId)).thenReturn(1);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        when(reservas.reservaActivaPara(ordenId, "COD10")).thenReturn(true);

        consumer.onEvento(mensaje("orden.registrada",
                "{\"ordenId\":\"" + ordenId + "\",\"codigoCupon\":\"cod10\"}"), channel, 6L);

        assertThat(c.getUsosActuales()).isEqualTo(1);
        verify(cupones, never()).save(any());
        verify(channel).basicAck(6L, false);
    }

    @Test
    void ordenRegistrada_sinReserva_cuentaComoAntes() throws Exception {
        Cupon c = new Cupon("COD10", 10, 5, null);
        when(cupones.registrarOrden(ordenId)).thenReturn(1);
        when(cupones.findParaCanjeByCodigo("COD10")).thenReturn(Optional.of(c));
        when(reservas.reservaActivaPara(ordenId, "COD10")).thenReturn(false);

        consumer.onEvento(mensaje("orden.registrada",
                "{\"ordenId\":\"" + ordenId + "\",\"codigoCupon\":\"cod10\"}"), channel, 7L);

        assertThat(c.getUsosActuales()).isEqualTo(1);
        verify(channel).basicAck(7L, false);
    }
}
