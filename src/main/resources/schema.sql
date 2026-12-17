CREATE TABLE IF NOT EXISTS cupon_canjes (
    orden_id uuid PRIMARY KEY
);

CREATE TABLE IF NOT EXISTS cupon_reservas (
    orden_id uuid PRIMARY KEY,
    codigo varchar(255) NOT NULL,
    estado varchar(255) NOT NULL,
    created_at timestamp with time zone NOT NULL,
    liberada_at timestamp with time zone
);
