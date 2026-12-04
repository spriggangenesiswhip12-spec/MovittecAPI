# Recuperar contraseña (ya integrado en esta API)

Rutas nuevas, usadas por la pantalla "Recuperar contraseña" de la app v1.1:
- `POST /auth/recuperar`   `{"correo": "..."}`  → manda un código de 6 dígitos al correo
- `POST /auth/restablecer` `{"correo": "...", "codigo": "123456", "contrasena": "..."}`

## Para ponerlo en marcha
1. En Neon (SQL Editor) ejecuta `sql/crear_tabla_recuperacion.sql` (una sola vez).
2. Crea una cuenta gratis en brevo.com y verifica un correo remitente (puede ser un Gmail de la liga).
   En *SMTP y API → Claves API* crea una clave.
3. En Render → Environment agrega:
   - `BREVO_API_KEY` = la clave
   - `MAIL_REMITENTE` = el correo verificado
   - `MAIL_NOMBRE` = `Ligax7` (opcional)
4. Sube los cambios a Render y prueba con `login-test.http` (al final del archivo).

Sin las variables de Brevo la API arranca igual, pero no se envía el correo (queda un aviso en los logs de Render).

Seguridad: el código se guarda con hash, vence en 15 min, permite 5 intentos y solo se puede pedir uno por minuto por usuario. La respuesta de /auth/recuperar es igual exista o no el correo.
