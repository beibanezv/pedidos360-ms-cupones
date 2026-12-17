package cl.pedidos360.cupones.cupon;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ReservarCuponRequest(
        @NotNull(message = "ordenId es obligatorio")
        UUID ordenId,

        @NotBlank(message = "codigo es obligatorio")
        String codigo) {
}
