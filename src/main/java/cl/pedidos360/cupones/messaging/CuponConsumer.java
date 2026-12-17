package cl.pedidos360.cupones.messaging;

import cl.pedidos360.cupones.config.RabbitMQConfig;
import cl.pedidos360.cupones.cupon.Cupon;
import cl.pedidos360.cupones.cupon.CuponRepository;
import cl.pedidos360.cupones.cupon.CuponReservaService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Un solo listener sobre p360.cupones.queue que despacha por routing key:
 *  - orden.registrada: cuenta el canje (historico). Si la orden YA reservo
 *    (reserva ACTIVA con el mismo codigo, despues del bloqueo del cupon),
 *    no cuenta dos veces ni exige cupo: ese uso ya conto al reservar.
 *  - stock.liberado: libera la reserva SOLO con motivo CANCELADA/EXPIRADA.
 *  - stock.rechazado: libera la reserva.
 *  - cualquier otro (ej. pago.rechazado reintentable): ACK sin tocar la
 *    reserva; el pago se reintenta sobre la misma orden.
 * Codigo inexistente/vencido/desactivado/agotado = PERMANENTE (DLQ);
 * falla de BD = TRANSITORIA (reintenta hasta MAX_REINTENTOS). Ver BaseConsumer.
 */
@Component
public class CuponConsumer extends BaseConsumer {

  private static final Logger log = LoggerFactory.getLogger(CuponConsumer.class);
  private static final Set<String> MOTIVOS_LIBERACION = Set.of("CANCELADA", "EXPIRADA");

  private final CuponRepository repo;
  private final CuponReservaService reservas; // null solo en el constructor legado de tests
  private final TransactionOperations transacciones;
  private final ObjectMapper mapper = new ObjectMapper()
      .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

  @Autowired
  public CuponConsumer(CuponRepository repo, CuponReservaService reservas,
      TransactionOperations transacciones) {
    this.repo = repo;
    this.reservas = reservas;
    this.transacciones = transacciones;
  }

  /** Compatibilidad con tests/construccion previa sin servicio de reservas. */
  public CuponConsumer(CuponRepository repo, TransactionOperations transacciones) {
    this(repo, null, transacciones);
  }

  @Override
  protected int maxReintentos() {
    return RabbitMQConfig.MAX_REINTENTOS;
  }

  @RabbitListener(queues = RabbitMQConfig.CUPONES_QUEUE)
  public void onEvento(Message raw, Channel channel,
      @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws IOException {
    consumir(channel, tag, raw, () -> despachar(raw));
  }

  /** Entrada legado (tests directos): mismo camino que orden.registrada, sin pasar por Rabbit. */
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

  private void despachar(Message raw) {
    String routingKey = routingKeyDe(raw);
    if (RabbitMQConfig.STOCK_LIBERADO_ROUTING_KEY.equals(routingKey)) {
      JsonNode cuerpo = leerJson(raw);
      UUID ordenId = ordenIdDe(cuerpo);
      String motivo = textoDe(cuerpo, "motivo", "reason");
      if (motivo != null && MOTIVOS_LIBERACION.contains(motivo.trim().toUpperCase(Locale.ROOT))) {
        liberarUnaVez(ordenId);
      } else {
        log.info("stock.liberado sin motivo de liberacion orden={} motivo={} (reserva se mantiene)",
            ordenId, motivo);
      }
      return;
    }
    if (RabbitMQConfig.STOCK_RECHAZADO_ROUTING_KEY.equals(routingKey)) {
      liberarUnaVez(ordenIdDe(leerJson(raw)));
      return;
    }
    if (routingKey == null || routingKey.isBlank()
        || RabbitMQConfig.ORDEN_REGISTRADA_ROUTING_KEY.equals(routingKey)) {
      OrdenRegistradaEvent event;
      try {
        event = mapper.treeToValue(leerJson(raw), OrdenRegistradaEvent.class);
      } catch (JsonProcessingException e) {
        throw new IllegalArgumentException("payload orden.registrada invalido", e);
      }
      if (event == null || event.codigoCupon() == null || event.codigoCupon().isBlank()) {
        return;
      }
      if (event.ordenId() == null) {
        throw new IllegalArgumentException("Falta el identificador de la orden");
      }
      transacciones.executeWithoutResult(estado -> registrarCanje(event));
      return;
    }
    // pago.rechazado y otros: mantener reserva (pago reintentable), solo ACK.
    log.debug("evento ignorado routingKey={} (reserva se mantiene)", routingKey);
  }

  private void liberarUnaVez(UUID ordenId) {
    if (ordenId == null) {
      throw new IllegalArgumentException("Falta el identificador de la orden");
    }
    if (reservas == null) {
      throw new IllegalArgumentException("Sin servicio de reservas configurado");
    }
    transacciones.executeWithoutResult(estado -> reservas.liberar(ordenId));
  }

  private void registrarCanje(OrdenRegistradaEvent event) {
    if (repo.registrarOrden(event.ordenId()) == 0) return;
    String codigo = event.codigoCupon().toUpperCase(Locale.ROOT);
    Cupon cupon = repo.findParaCanjeByCodigo(codigo)
        .orElseThrow(() -> new IllegalArgumentException("cupon no existe: " + codigo));
    // Bloqueo del cupon ya tomado: si reservo antes, su uso ya conto (aunque
    // ahora figure agotado por esa misma reserva). No contar de nuevo.
    if (reservas != null && reservas.reservaActivaPara(event.ordenId(), codigo)) {
      log.info("canje ya reservado, sin doble conteo codigo={} orden={}", codigo, event.ordenId());
      return;
    }
    String motivo = cupon.motivoNoCanjeable(Instant.now());
    if (motivo != null) {
      throw new IllegalArgumentException("cupon no canjeable (" + motivo + "): " + codigo);
    }
    cupon.registrarCanje();
    repo.save(cupon);
    log.info("canje contado codigo={} orden={} usos={}/{}",
        codigo, event.ordenId(), cupon.getUsosActuales(), cupon.getUsosMaximos());
  }

  private JsonNode leerJson(Message raw) {
    try {
      JsonNode cuerpo = mapper.readTree(raw.getBody());
      if (cuerpo == null || !cuerpo.isObject()) {
        throw new IllegalArgumentException("payload JSON invalido: se esperaba un objeto");
      }
      return cuerpo;
    } catch (IOException e) {
      throw new IllegalArgumentException("payload JSON invalido", e);
    }
  }

  private static UUID ordenIdDe(JsonNode cuerpo) {
    String texto = textoDe(cuerpo, "ordenId", "orderId");
    if (texto == null || texto.isBlank()) {
      throw new IllegalArgumentException("Falta el identificador de la orden");
    }
    try {
      return UUID.fromString(texto.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("ordenId invalido: " + texto, e);
    }
  }

  private static String textoDe(JsonNode cuerpo, String... campos) {
    for (String campo : campos) {
      JsonNode valor = cuerpo.get(campo);
      if (valor != null && valor.isTextual()) return valor.asText();
    }
    return null;
  }

  private static String routingKeyDe(Message raw) {
    String routingKey = raw.getMessageProperties().getReceivedRoutingKey();
    if (routingKey != null && !routingKey.isBlank()) return routingKey;
    Object header = raw.getMessageProperties().getHeaders().get(AmqpHeaders.RECEIVED_ROUTING_KEY);
    return header == null ? null : header.toString();
  }
}
