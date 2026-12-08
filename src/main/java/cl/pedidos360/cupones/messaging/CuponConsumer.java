package cl.pedidos360.cupones.messaging;

import cl.pedidos360.cupones.config.RabbitMQConfig;
import cl.pedidos360.cupones.cupon.Cupon;
import cl.pedidos360.cupones.cupon.CuponRepository;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.Instant;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Cuenta el canje cuando una orden registrada trae codigoCupon.
 * Órdenes sin cupón hacen ACK sin efectos. Código inexistente, vencido,
 * desactivado o agotado = error PERMANENTE (→ DLQ, ver BaseConsumer).
 * Falla de BD = TRANSITORIA (reintenta hasta MAX_REINTENTOS).
 * La orden y el canje quedan registrados en la misma transacción antes del ACK.
 */
@Component
public class CuponConsumer extends BaseConsumer {

  private static final Logger log = LoggerFactory.getLogger(CuponConsumer.class);

  private final CuponRepository repo;

  private final TransactionOperations transacciones;

  public CuponConsumer(CuponRepository repo, TransactionOperations transacciones) {
    this.repo = repo;
    this.transacciones = transacciones;
  }

  @Override
  protected int maxReintentos() {
    return RabbitMQConfig.MAX_REINTENTOS;
  }

  @RabbitListener(queues = RabbitMQConfig.CUPONES_QUEUE)
  public void onOrdenRegistrada(OrdenRegistradaEvent event, Channel channel,
      @Header(AmqpHeaders.DELIVERY_TAG) long tag, Message raw) throws IOException {
    consumir(channel, tag, raw, () -> {
      if (event == null || event.codigoCupon() == null || event.codigoCupon().isBlank()) {
        return;
      }
      if (event.ordenId() == null) {
        throw new IllegalArgumentException("Falta el identificador de la orden");
      }
      transacciones.executeWithoutResult(estado -> registrarCanje(event));
    });
  }

  private void registrarCanje(OrdenRegistradaEvent event) {
    if (repo.registrarOrden(event.ordenId()) == 0) return;
    String codigo = event.codigoCupon().toUpperCase(Locale.ROOT);
    Cupon cupon = repo.findParaCanjeByCodigo(codigo)
        .orElseThrow(() -> new IllegalArgumentException("cupon no existe: " + codigo));
    String motivo = cupon.motivoNoCanjeable(Instant.now());
    if (motivo != null) {
      throw new IllegalArgumentException("cupon no canjeable (" + motivo + "): " + codigo);
    }
    cupon.registrarCanje();
    repo.save(cupon);
    log.info("canje contado codigo={} orden={} usos={}/{}",
        codigo, event.ordenId(), cupon.getUsosActuales(), cupon.getUsosMaximos());
  }
}
