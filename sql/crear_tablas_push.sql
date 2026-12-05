-- Notificaciones push (Firebase). Ejecutar UNA vez en Neon (SQL Editor) antes de subir la API nueva.

-- Un celular (token de Firebase) por fila, ligado al usuario que inició sesión en él.
CREATE TABLE IF NOT EXISTS dispositivos (
    token       TEXT PRIMARY KEY,
    id_usuario  INT NOT NULL REFERENCES usuarios(id_usuario) ON DELETE CASCADE,
    actualizado TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_dispositivos_usuario ON dispositivos(id_usuario);

-- Qué partidos ya se avisaron (y con qué fecha/hora/lugar) para no repetir avisos.
CREATE TABLE IF NOT EXISTS partido_notificado (
    partido_id INT PRIMARY KEY,
    firma      TEXT NOT NULL,
    notificado TIMESTAMP NOT NULL DEFAULT now()
);

-- Marca los partidos programados que YA existen como avisados, para que al activar
-- esto nadie reciba un montón de notificaciones viejas. (partido_id 0 = "ya inicializado")
INSERT INTO partido_notificado (partido_id, firma)
SELECT p.id, COALESCE(p.fecha::text, '') || '|' || COALESCE(to_char(p.hora, 'HH24:MI'), '') || '|' || COALESCE(p.lugar, '')
  FROM partidos p
 WHERE lower(p.estado) = 'programado'
ON CONFLICT (partido_id) DO NOTHING;
INSERT INTO partido_notificado (partido_id, firma) VALUES (0, 'init') ON CONFLICT (partido_id) DO NOTHING;

-- Avisos del admin: cuáles ya se mandaron por push (aviso_id 0 = "ya inicializado").
CREATE TABLE IF NOT EXISTS aviso_notificado (
    aviso_id   INT PRIMARY KEY,
    notificado TIMESTAMP NOT NULL DEFAULT now()
);
INSERT INTO aviso_notificado (aviso_id) SELECT id_aviso FROM avisos ON CONFLICT (aviso_id) DO NOTHING;
INSERT INTO aviso_notificado (aviso_id) VALUES (0) ON CONFLICT (aviso_id) DO NOTHING;
