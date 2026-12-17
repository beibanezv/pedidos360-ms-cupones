# pedidos360-ms-cupones

Microservicio de cupones de descuento (EP3/EP4). Cuenta canjes vía `orden.registrada` y desactiva campañas vencidas con scheduler.

- Puerto 8088. Sin Spring Security (protege el authorizer del Gateway en AWS).
- `POST /cupones` · `GET /cupones/{codigo}` · `GET /cupones/{codigo}/validar`
- Consume `p360.cupones.queue` (binding `orden.registrada` al topic `p360.eventos`).

## Reserva atómica interna (no publicar en el gateway)

Solo servicio-a-servicio, header `X-P360-Cupon-Internal` contra `CUPONES_INTERNAL_TOKEN`
(comparación en tiempo constante; sin variable configurada todo falla cerrado con 401).
Los roles JWT públicos no habilitan estas rutas:

- `POST /cupones/interno/reservas` body `{ordenId, codigo}` → `{codigo, descuentoPct}`.
  Reserva persistente por orden con bloqueo pesimista del cupón y límite de usos.
  Repetir la misma orden+código es idempotente (misma respuesta, sin doble conteo);
  misma orden con otro código activo → 409. Si la orden ya tenía canje histórico
  (`cupon_canjes`) no vuelve a contar.
- `DELETE /cupones/interno/reservas/{ordenId}` → 204. Rollback idempotente: libera el
  uso una sola vez; sin reserva o ya liberada es no-op.

La misma cola `p360.cupones.queue` también se enlaza a `stock.liberado` (libera solo con
motivo `CANCELADA`/`EXPIRADA`) y a `stock.rechazado` (libera). `pago.rechazado` no libera:
si el pago es reintentable la reserva se mantiene. No hay liberación por antigüedad.

`orden.registrada` no cuenta dos veces las órdenes nuevas que ya reservaron (su uso ya
contó al reservar); las órdenes previas sin reserva se siguen contando como siempre.

Límite de huérfanos: si quien llama cae después de reservar y antes de registrar la orden
(sin `stock.liberado` posterior), la reserva queda ACTIVA consumiendo 1 uso hasta el
`DELETE` de rollback. Es el máximo daño por orden huérfana, recuperable manualmente por
`ordenId`. No se libera por heurística de tiempo para no soltar reservas pagadas/en curso.
