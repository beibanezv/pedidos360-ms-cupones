package cl.pedidos360.cupones.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;

/** Los eventos de stock se enlazan a la misma cola de cupones existente. */
class RabbitMQConfigBindingsTest {

    private final RabbitMQConfig config = new RabbitMQConfig();
    private final Queue cola = config.cuponesQueue();
    private final TopicExchange eventos = config.eventosExchange();

    @Test
    void stockLiberado_enlazadoALaColaExistente() {
        Binding b = config.cuponesStockLiberadoBinding(cola, eventos);

        assertThat(b.getDestination()).isEqualTo(RabbitMQConfig.CUPONES_QUEUE);
        assertThat(b.getExchange()).isEqualTo(RabbitMQConfig.EVENTOS_EXCHANGE);
        assertThat(b.getRoutingKey()).isEqualTo("stock.liberado");
    }

    @Test
    void stockRechazado_enlazadoALaColaExistente() {
        Binding b = config.cuponesStockRechazadoBinding(cola, eventos);

        assertThat(b.getDestination()).isEqualTo(RabbitMQConfig.CUPONES_QUEUE);
        assertThat(b.getExchange()).isEqualTo(RabbitMQConfig.EVENTOS_EXCHANGE);
        assertThat(b.getRoutingKey()).isEqualTo("stock.rechazado");
    }
}
