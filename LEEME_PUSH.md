# Notificaciones push (Firebase) – API

## 1. Neon
SQL Editor → pega y ejecuta `sql/crear_tablas_push.sql` (una sola vez). Marca como "ya avisados" los partidos que hoy existen para que nadie reciba avisos viejos.

## 2. Render → Environment
| Variable | Valor | Obligatoria |
|---|---|---|
| `FIREBASE_CREDENCIALES` | TODO el contenido del JSON de la cuenta de servicio (Firebase → Configuración → Cuentas de servicio → Generar nueva clave privada) | Sí |
| `NOTIF_INTERVALO_MIN` | minutos entre revisiones (por defecto 10) | No |
| `NOTIF_HORA_INICIO` / `NOTIF_HORA_FIN` | horario de revisión, hora de México (por defecto 7 y 23) | No |
| `ADMIN_NOTIF_CLAVE` | una clave larga inventada por ti; activa los endpoints de admin | No |

El JSON va SOLO en Render. No lo pegues en chats, no lo subas a GitHub (si ya se filtró, bórrala en Firebase y genera otra).

> Si ya ejecutaste `sql/crear_tablas_push.sql` antes, vuelve a ejecutarlo completo: se agregó la tabla de avisos y el script se puede correr varias veces sin problema.

## 3. Cómo funciona
- La app registra su token en `POST /dispositivos`.
- Cada `NOTIF_INTERVALO_MIN` minutos la API revisa partidos `programado`. Si hay uno nuevo o con fecha/hora/lugar distinto, manda push a los jugadores de los dos equipos.
- Los avisos de la tabla `avisos` también se mandan por push a todos los celulares con sesión.
- Un push por partido; si a un jugador le llegan más de 3 a la vez, recibe uno solo de resumen.
- Entrega instantánea opcional: con `ADMIN_NOTIF_CLAVE` puesta, llama `POST /notificaciones/revisar` con el encabezado `X-Admin-Clave: tuclave` justo después de crear partidos en NetBeans (ver `login-test.http`).
- Prueba: `POST /notificaciones/probar?idUsuario=ID` con el mismo encabezado, manda un push de prueba a ese usuario.

## 4. Neon gratis
Revisar cada 10 min solo de 7 a 23 h deja que Neon se duerma de noche. Más frecuente = más horas de cómputo (100 CU-h/mes gratis). Si lo ves justo, sube `NOTIF_INTERVALO_MIN` a 15–20 y usa `/notificaciones/revisar` para avisos inmediatos.
