-- Ejecutar UNA vez en Neon (SQL Editor) antes de subir la API.
CREATE TABLE IF NOT EXISTS recuperacion_contrasena (
    id           SERIAL PRIMARY KEY,
    id_usuario   INTEGER      NOT NULL REFERENCES usuarios(id_usuario) ON DELETE CASCADE,
    codigo_hash  VARCHAR(64)  NOT NULL,
    creado       TIMESTAMP    NOT NULL DEFAULT now(),
    expira       TIMESTAMP    NOT NULL,
    intentos     INTEGER      NOT NULL DEFAULT 0,
    usado        BOOLEAN      NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS idx_recuperacion_usuario ON recuperacion_contrasena(id_usuario);
